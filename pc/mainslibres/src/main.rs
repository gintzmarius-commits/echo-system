//! Echo-system, mains libres : le PC se présente au téléphone comme un kit mains libres Bluetooth, et Windows porte alors la voix
//! entre le téléphone et le micro et les haut-parleurs du PC. Aucun son ne passe par ce programme.
//!
//! Windows ne donne ce rôle qu'à une appli empaquetée (AppxManifest.xml) : c'est pourquoi ce morceau vit à part du reste de la suite.
//! Le noyau le lance et lui parle ligne par ligne.
//!   reçu : « AABBCCDDEEFF pc », l'adresse Bluetooth du téléphone ou « - », puis où doit sortir l'appel en cours : pc, tel, ou « - » pour ne toucher à rien
//!   écrit : « pret 1 pc détail » : l'état, si le téléphone est joignable en mains libres, où sort l'appel en cours, et une précision pour le journal
//! Les lignes qui commencent par « casque » parlent des écouteurs : casque.rs. Celles qui commencent par « notif », des notifications de Windows : notifs.rs.
#![windows_subsystem = "windows"]

mod casque;
mod notifs;
mod partage;

use std::collections::HashMap;
use std::io::{self, BufRead, Write};
use std::sync::mpsc::{self, RecvTimeoutError, Sender};
use std::thread::sleep;
use std::time::{Duration, Instant};
use windows::core::{h, Interface, Result, RuntimeType, GUID, HSTRING};
use windows::ApplicationModel::Calls::*;
use windows::Devices::Enumeration::{DeviceAccessStatus, DeviceInformation};
use windows::Foundation::{EventHandler, IReference, TypedEventHandler};
use windows_future::{AsyncStatus, IAsyncOperation};
use windows::Win32::Foundation::{APPMODEL_ERROR_NO_PACKAGE, ERROR_TIMEOUT};
use windows::Win32::Storage::Packaging::Appx::GetCurrentPackageFullName;
use windows::Win32::System::WinRT::{RoInitialize, RO_INIT_MULTITHREADED};
use windows_collections::IIterable;

enum Avis {
    Ordre(String),
    Ligne(GUID),
    LigneFinie(GUID),
    Change,
    Fin,
}

/// Le rôle de kit mains libres, tenu pour un téléphone.
struct Role {
    tel: PhoneLineTransportDevice,
    guetteur: PhoneLineWatcher,
    lignes: HashMap<GUID, PhoneLine>,
    /// Ce qu'on a déjà demandé pour chaque appel.
    faits: HashMap<HSTRING, Fait>,
}

struct Fait {
    pc: bool,
    etat: PhoneCallStatus,
    essais: u8,
    quand: Instant,
}

/// Le numéro de l'essai à faire, ou 0 s'il ne faut rien demander.
/// Le téléphone reprend souvent le son deux secondes après l'avoir donné au PC : on insiste. S'il le reprend plus tard, c'est que l'utilisateur l'a choisi là-bas.
fn essai(f: Option<&Fait>, pc: bool, etat: PhoneCallStatus) -> u8 {
    match f {
        Some(f) if f.pc == pc && f.etat == etat => {
            if pc && f.essais < 8 && (1..10).contains(&f.quand.elapsed().as_secs()) { f.essais + 1 } else { 0 }
        }
        _ => 1,
    }
}

struct Refus(&'static str, String);
impl From<windows::core::Error> for Refus {
    fn from(e: windows::core::Error) -> Self {
        Refus("erreur", format!("{:#x} {}", e.code().0, e.message()))
    }
}

/// Windows laisse parfois une demande sans réponse : on ne l'attend pas indéfiniment.
fn attendre<T: RuntimeType + 'static>(op: IAsyncOperation<T>, secondes: u64) -> Result<T> {
    let fin = Instant::now() + Duration::from_secs(secondes);
    while op.Status()? == AsyncStatus::Started {
        if Instant::now() > fin {
            let _ = op.Cancel();
            return Err(ERROR_TIMEOUT.into());
        }
        sleep(Duration::from_millis(20));
    }
    op.GetResults()
}

fn dire_ligne(l: &str) {
    let mut s = io::stdout().lock();
    let _ = writeln!(s, "{l}");
    let _ = s.flush();
}

fn hexa(s: &str) -> String {
    s.chars().filter(char::is_ascii_hexdigit).collect::<String>().to_uppercase()
}

const ADRESSE: &HSTRING = h!("System.DeviceInterface.Bluetooth.DeviceAddress");

/// Le service « téléphone » de cet appareil Bluetooth. L'adresse, pas le nom : prendre les appels d'un autre téléphone serait pire que n'en prendre aucun.
fn trouver(adresse: &str) -> std::result::Result<PhoneLineTransportDevice, Refus> {
    let choix = PhoneLineTransportDevice::GetDeviceSelectorForPhoneLineTransport(PhoneLineTransport::Bluetooth)?;
    let plus: IIterable<HSTRING> = vec![ADRESSE.clone()].into();
    let l = attendre(DeviceInformation::FindAllAsyncAqsFilterAndAdditionalProperties(&choix, &plus)?, 30)?;
    let n = l.Size()?;
    for i in 0..n {
        let d = l.GetAt(i)?;
        let sienne = d.Properties().and_then(|p| p.Lookup(ADRESSE)).and_then(|v| v.cast::<IReference<HSTRING>>()?.Value()).map(|s| s.to_string()).unwrap_or_default();
        let id = d.Id()?;
        if hexa(&sienne) == adresse || id.to_string().to_uppercase().contains(adresse) {
            return Ok(PhoneLineTransportDevice::FromId(&id)?);
        }
    }
    Err(Refus("absent", format!("{n} téléphone(s) connu(s) de Windows, pas le nôtre")))
}

fn prendre(adresse: &str, tx: &Sender<Avis>) -> std::result::Result<Role, Refus> {
    let tel = trouver(adresse)?;
    // Sans cette demande, RegisterApp échoue.
    let acces = attendre(tel.RequestAccessAsync()?, 60)?;
    if acces != DeviceAccessStatus::Allowed {
        return Err(Refus("refuse", format!("accès {}", acces.0)));
    }
    if !tel.IsRegistered()? {
        tel.RegisterApp()?;
    }
    if !tel.IsRegistered()? {
        return Err(Refus("occupe", "Windows n'a pas enregistré le rôle : une autre appli le tient peut-être".into()));
    }
    let guetteur = attendre(PhoneCallManager::RequestStoreAsync()?, 30)?.RequestLineWatcher()?;
    let suivre = |f: fn(GUID) -> Avis| {
        let tx = tx.clone();
        TypedEventHandler::<PhoneLineWatcher, PhoneLineWatcherEventArgs>::new(move |_, a| {
            if let Some(a) = a.as_ref() {
                let _ = tx.send(f(a.LineId()?));
            }
            Ok(())
        })
    };
    guetteur.LineAdded(&suivre(Avis::Ligne))?;
    guetteur.LineUpdated(&suivre(Avis::Ligne))?;
    guetteur.LineRemoved(&suivre(Avis::LigneFinie))?;
    guetteur.Start()?;
    let t = tx.clone();
    let _ = tel.AudioRoutingStatusChanged(&TypedEventHandler::new(move |_, _| { let _ = t.send(Avis::Change); Ok(()) }));
    let r = Role { tel, guetteur, lignes: HashMap::new(), faits: HashMap::new() };
    r.joindre();
    Ok(r)
}

impl Role {
    /// Ouvre la liaison mains libres. Si le téléphone est loin, il la rouvrira en revenant.
    fn joindre(&self) {
        let _ = self.tel.ConnectAsync().and_then(|op| attendre(op, 30));
    }

    fn ligne(&mut self, id: GUID) -> Result<()> {
        let l = attendre(PhoneLine::FromIdAsync(id)?, 30)?;
        if l.Transport()? == PhoneLineTransport::Bluetooth && l.TransportDeviceId()? == self.tel.DeviceId()? {
            self.lignes.insert(id, l);
        }
        Ok(())
    }

    /// Fait sortir l'appel en cours du bon côté. Renvoie où il sort, ou None s'il n'y en a pas. note : ce que Windows a répondu.
    fn regler(&mut self, pc: Option<bool>, note: &mut String) -> Result<Option<bool>> {
        let (mut son, mut vus) = (None, Vec::new());
        for l in self.lignes.values() {
            for a in attendre(l.GetAllActivePhoneCallsAsync()?, 10)?.AllActivePhoneCalls()? {
                let (id, etat) = (a.CallId()?, a.Status()?);
                if !matches!(etat, PhoneCallStatus::Talking | PhoneCallStatus::Dialing | PhoneCallStatus::Held) {
                    continue;
                }
                vus.push(id.clone());
                let mut ici = a.AudioDevice()? == PhoneCallAudioDevice::LocalDevice;
                let essais = pc.filter(|v| *v != ici).map_or(0, |v| essai(self.faits.get(&id), v, etat));
                if let Some(v) = pc.filter(|_| essais > 0) {
                    let vers = if v { PhoneCallAudioDevice::LocalDevice } else { PhoneCallAudioDevice::RemoteDevice };
                    let r = a.ChangeAudioDeviceAsync(vers).and_then(|op| attendre(op, 10));
                    self.faits.insert(id, Fait { pc: v, etat, essais, quand: Instant::now() });
                    *note = format!("appel vers {}, essai {essais}, état {} : {:?}", if v { "le PC" } else { "le téléphone" }, etat.0, r);
                    if r == Ok(PhoneCallOperationStatus::Succeeded) {
                        ici = v;
                    }
                }
                son = Some(ici);
            }
        }
        self.faits.retain(|id, _| vus.contains(id));
        Ok(son)
    }
}

impl Drop for Role {
    fn drop(&mut self) {
        let _ = self.guetteur.Stop();
        let _ = self.tel.UnregisterApp();
    }
}

fn main() {
    unsafe { let _ = RoInitialize(RO_INIT_MULTITHREADED); }
    let (tx, rx) = mpsc::channel();
    let t = tx.clone();
    let (tc, rc) = mpsc::channel();
    let reveil = tc.clone();
    std::thread::spawn(move || casque::conduire(rc, reveil)); // à part : connecter le téléphone prend parfois trente secondes
    let (tn, rn) = mpsc::channel();
    let prevenir = tn.clone();
    std::thread::spawn(move || notifs::conduire(rn, prevenir));
    std::thread::spawn(move || {
        for l in io::stdin().lock().lines() {
            match l {
                Ok(l) => {
                    if let Some(o) = l.strip_prefix("casque ") { let _ = tc.send(o.to_string()); }
                    else if let Some(o) = l.strip_prefix("notifs ") { let _ = tn.send(o.to_string()); }
                    else { let _ = t.send(Avis::Ordre(l)); }
                }
                Err(_) => break,
            }
        }
        // Le noyau s'est arrêté, ou Windows nous a lancés lui-même parce qu'un appel arrive : le noyau a déjà son programme.
        let _ = t.send(Avis::Fin);
    });
    let mut dit = String::new();
    let mut dire = move |etat: &str, relie: bool, son: Option<bool>, detail: &str| {
        let l = format!("{etat} {} {} {detail}", relie as u8, match son { Some(true) => "pc", Some(false) => "tel", None => "-" });
        if l != dit {
            dire_ligne(&l);
            dit = l;
        }
    };
    let mut taille = 0;
    if unsafe { GetCurrentPackageFullName(&mut taille, None) } == APPMODEL_ERROR_NO_PACKAGE {
        dire("paquet", false, None, "lancé sans identité Windows");
    }
    let t = tx.clone();
    let _ = PhoneCallManager::CallStateChanged(&EventHandler::new(move |_, _| { let _ = t.send(Avis::Change); Ok(()) }));

    let (mut adresse, mut pc, mut role) = (String::new(), None, None::<Role>);
    let mut attente = Duration::from_secs(30);
    loop {
        match rx.recv_timeout(attente) {
            Ok(Avis::Fin) | Err(RecvTimeoutError::Disconnected) => return,
            Ok(Avis::Ordre(l)) => {
                let mut m = l.split_whitespace();
                let a = hexa(m.next().unwrap_or("-"));
                pc = match m.next() { Some("pc") => Some(true), Some("tel") => Some(false), _ => None };
                if a != adresse {
                    role = None;
                    adresse = a;
                } else if let Some(r) = role.as_ref().filter(|r| r.lignes.is_empty()) {
                    r.joindre();
                }
            }
            Ok(Avis::Ligne(id)) => { if let Some(r) = role.as_mut() { let _ = r.ligne(id); } }
            Ok(Avis::LigneFinie(id)) => { if let Some(r) = role.as_mut() { r.lignes.remove(&id); } }
            Ok(Avis::Change) | Err(RecvTimeoutError::Timeout) => {}
        }
        if adresse.is_empty() {
            dire("libre", false, None, "");
            attente = Duration::from_secs(3600);
            continue;
        }
        if role.is_none() {
            match prendre(&adresse, &tx) {
                Ok(r) => role = Some(r),
                Err(Refus(etat, detail)) => {
                    dire(etat, false, None, &detail);
                    attente = Duration::from_secs(20);
                    continue;
                }
            }
        }
        let r = role.as_mut().unwrap();
        let mut note = String::new();
        let son = r.regler(pc, &mut note).unwrap_or_else(|e| { note = format!("appels illisibles : {e}"); None });
        dire("pret", !r.lignes.is_empty(), son, &note);
        attente = Duration::from_secs(if son.is_some() { 1 } else { 30 }); // pendant un appel, Windows ne prévient pas de tout
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn insister_juste_apres() {
        let f = |essais, age| Fait { pc: true, etat: PhoneCallStatus::Talking, essais, quand: Instant::now().checked_sub(Duration::from_secs(age)).unwrap() };
        let e = |f: Fait, pc, etat| essai(Some(&f), pc, etat);
        assert_eq!(essai(None, true, PhoneCallStatus::Dialing), 1);
        assert_eq!(e(f(1, 2), true, PhoneCallStatus::Talking), 2); // repris par le téléphone deux secondes après
        assert_eq!(e(f(1, 0), true, PhoneCallStatus::Talking), 0); // on lui laisse le temps
        assert_eq!(e(f(1, 40), true, PhoneCallStatus::Talking), 0); // choisi sur le téléphone
        assert_eq!(e(f(8, 2), true, PhoneCallStatus::Talking), 0);
        assert_eq!(e(f(8, 40), false, PhoneCallStatus::Talking), 1); // mené maintenant sur le téléphone
        assert_eq!(e(f(8, 40), true, PhoneCallStatus::Held), 1);
    }
}
