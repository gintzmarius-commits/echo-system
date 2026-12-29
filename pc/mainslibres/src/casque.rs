//! Les écouteurs Bluetooth, côté PC : qui joue de la musique, et de quoi les lâcher ou les reprendre.
//! C'est le noyau qui décide (pc/casque.go) : ce fil lui dit ce qu'il voit et exécute ses ordres.
//!   reçu : « pause », « reprendre », « lacher AABBCCDDEEFF », « ecarter AABBCCDDEEFF » (pareil, sans toucher à la musique), « prendre AABBCCDDEEFF »,
//!          « partager AABB…,CCDD… » : ces casques sont tous là, le son doit sortir de chacun ; « partager - » : comme d'habitude
//!   écrit : « casque AABB…,CCDD… 1 AABB…,CCDD… » : les écouteurs connectés ici ou « - », d'abord ceux d'où sort le son, si de la musique joue, et tous ceux que Windows connaît
//!           « casque-fait 1 » : l'ordre est exécuté, 0 s'il n'a pas marché
//!           « casque-nom A4C6F0112233 Galaxy Buds3 Pro » : son nom dans Windows
//!           « casque-muets AABB… » : ceux où le son devrait sortir aussi, mais Windows refuse ; « casque-muets - » : aucun
//!           « casque-note … » : pour le journal

use super::partage::Partage;
use super::{attendre, dire_ligne};
use std::collections::{HashMap, HashSet};
use std::ptr::null_mut;
use std::sync::mpsc::{Receiver, RecvTimeoutError, Sender};
use std::thread::{sleep, spawn};
use std::time::{Duration, Instant};
use windows::core::{Interface, Result, GUID};
use windows::Foundation::TypedEventHandler;
use windows::Media::Control::{
    GlobalSystemMediaTransportControlsSession as Session, GlobalSystemMediaTransportControlsSessionManager as Sessions, GlobalSystemMediaTransportControlsSessionPlaybackStatus as Lecture,
};
use windows::Win32::Media::Audio::{eConsole, eRender, IAudioClient, IDeviceTopology, IMMDevice, IMMDeviceEnumerator, IPart, MMDeviceEnumerator, DEVICE_STATE, DEVICE_STATE_ACTIVE, DEVICE_STATE_UNPLUGGED};
use windows::Win32::Media::KernelStreaming::{
    IKsControl, KSPROPSETID_BtAudio, KSIDENTIFIER, KSIDENTIFIER_0, KSIDENTIFIER_0_0, KSPROPERTY_ONESHOT_DISCONNECT, KSPROPERTY_ONESHOT_RECONNECT, KSPROPERTY_TYPE_GET,
};
use windows::Win32::System::Com::{CoCreateInstance, CoTaskMemFree, CLSCTX_ALL};
use windows::core::PWSTR;

/// Une sortie audio Bluetooth. Un même casque en a parfois deux : la musique et les appels.
#[derive(Clone)]
struct Sortie {
    id: String,
    adresse: String,
    boitier: GUID,
    commande: IKsControl,
}

/// Un casque ou une enceinte appairé avec ce PC, d'après la liste Bluetooth de Windows.
#[derive(PartialEq)]
struct Appaire {
    adresse: String,
    nom: String,
    connecte: bool,
}

/// Cette liste ne dépend pas des sorties audio, que Windows ne décrit pas toujours. Elle ne lance aucune recherche.
fn appaires() -> Vec<Appaire> {
    use windows::Win32::Devices::Bluetooth::{BluetoothFindDeviceClose, BluetoothFindFirstDevice, BluetoothFindNextDevice, BLUETOOTH_DEVICE_INFO, BLUETOOTH_DEVICE_SEARCH_PARAMS};
    let mut l = Vec::new();
    unsafe {
        let quoi = BLUETOOTH_DEVICE_SEARCH_PARAMS { dwSize: size_of::<BLUETOOTH_DEVICE_SEARCH_PARAMS>() as u32, fReturnAuthenticated: true.into(), fReturnRemembered: true.into(), ..Default::default() };
        let mut d = BLUETOOTH_DEVICE_INFO { dwSize: size_of::<BLUETOOTH_DEVICE_INFO>() as u32, ..Default::default() };
        let Ok(h) = BluetoothFindFirstDevice(&quoi, &mut d) else { return l };
        loop {
            if d.fAuthenticated.as_bool() && (d.ulClassofDevice >> 8) & 0x1f == 4 { // la classe « audio et vidéo »
                let nom = &d.szName;
                l.push(Appaire {
                    adresse: format!("{:012X}", d.Address.Anonymous.ullLong & 0xffff_ffff_ffff),
                    nom: String::from_utf16_lossy(&nom[..nom.iter().position(|c| *c == 0).unwrap_or(nom.len())]),
                    connecte: d.fConnected.as_bool(),
                });
            }
            if BluetoothFindNextDevice(h, &mut d).is_err() {
                break;
            }
        }
        let _ = BluetoothFindDeviceClose(h);
    }
    l
}

pub struct Casque {
    audio: IMMDeviceEnumerator,
    sessions: Option<Sessions>,
    /// Ce qu'on a déjà appris de chaque sortie de Windows : None si elle n'est pas Bluetooth.
    connues: HashMap<String, Option<Sortie>>,
    /// Celles que Windows n'a pas su décrire, déjà notées dans le journal.
    illisibles: HashSet<String>,
    appaires: Vec<Appaire>,
}

fn texte(p: PWSTR) -> String {
    unsafe {
        let s = p.to_string().unwrap_or_default();
        CoTaskMemFree(Some(p.0 as _));
        s
    }
}

/// L'adresse Bluetooth se cache dans le chemin de l'appareil : …#7&1a2b3c4d&0&aabbccddeeff_c00000000#…
pub fn adresse(chemin: &str) -> Option<String> {
    chemin.split(['&', '#', '_', '\\']).find(|m| m.len() == 12 && m.bytes().all(|c| c.is_ascii_hexdigit())).map(str::to_uppercase)
}

impl Casque {
    pub fn new() -> Result<Self> {
        let sessions = Sessions::RequestAsync().and_then(|op| attendre(op, 10)).ok();
        Ok(Casque { audio: unsafe { CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)? }, sessions, connues: HashMap::new(), illisibles: HashSet::new(), appaires: vec![] })
    }

    fn sortie(&self, d: &IMMDevice) -> Result<Option<Sortie>> {
        unsafe {
            let topo: IDeviceTopology = d.Activate(CLSCTX_ALL, None)?;
            let prise = topo.GetConnector(0)?;
            // Selon le pilote, une seule des deux questions a une réponse.
            let chemin = texte(prise.GetDeviceIdConnectedTo().or_else(|_| prise.GetConnectedTo()?.cast::<IPart>()?.GetTopologyObject()?.GetDeviceId())?);
            let nom = nom(d)?;
            // Le nom sert quand le chemin ne dit rien : « Casque (ACCENTUM) ».
            let bluetooth = chemin.to_lowercase().contains(r"\\?\bth");
            let adresse = if bluetooth { adresse(&chemin) } else { None }.or_else(|| self.appaires.iter().find(|a| !a.nom.is_empty() && nom.contains(&a.nom)).map(|a| a.adresse.clone())).unwrap_or_default();
            if !bluetooth && adresse.is_empty() {
                return Ok(None);
            }
            let large: Vec<u16> = chemin.encode_utf16().chain([0]).collect();
            let commande = self.audio.GetDevice(windows::core::PCWSTR(large.as_ptr()))?.Activate(CLSCTX_ALL, None)?;
            dire_ligne(&format!("casque-note sortie {nom}, {adresse}, état {} : {chemin}", d.GetState()?.0));
            Ok(Some(Sortie { id: texte(d.GetId()?), adresse, boitier: boitier(d)?, commande }))
        }
    }

    /// Les sorties Bluetooth, et si chacune est connectée. Celle des appels n'a pas d'adresse : elle prend celle du même boîtier.
    fn sorties(&mut self) -> Result<Vec<(Sortie, bool)>> {
        let a = appaires();
        if a != self.appaires {
            dire_ligne(&format!("casque-note appairés : {}", a.iter().map(|a| format!("{} {}{}", a.nom, a.adresse, if a.connecte { " connecté" } else { "" })).collect::<Vec<_>>().join(", ")));
            for a in a.iter().filter(|a| !a.nom.is_empty()) {
                dire_ligne(&format!("casque-nom {} {}", a.adresse, a.nom));
            }
            self.appaires = a;
        }
        let mut l = Vec::new();
        unsafe {
            let c = self.audio.EnumAudioEndpoints(eRender, DEVICE_STATE(DEVICE_STATE_ACTIVE.0 | DEVICE_STATE_UNPLUGGED.0))?;
            for i in 0..c.GetCount()? {
                let d = c.Item(i)?;
                let id = texte(d.GetId()?);
                if !self.connues.contains_key(&id) {
                    match self.sortie(&d) {
                        Ok(s) => { self.connues.insert(id.clone(), s); }
                        Err(e) => if self.illisibles.insert(id.clone()) { // on redemandera : un casque déconnecté se laisse parfois lire plus tard
                            dire_ligne(&format!("casque-note sortie {id} illisible, état {} : {e}", d.GetState()?.0));
                        }
                    }
                }
                if let Some(Some(s)) = self.connues.get(&id) {
                    l.push((s.clone(), d.GetState()? == DEVICE_STATE_ACTIVE));
                }
            }
        }
        let adresses: HashMap<GUID, String> = l.iter().filter(|(s, _)| !s.adresse.is_empty()).map(|(s, _)| (s.boitier, s.adresse.clone())).collect();
        for (s, _) in &mut l {
            if s.adresse.is_empty() {
                s.adresse = adresses.get(&s.boitier).cloned().unwrap_or_default();
            }
        }
        Ok(l.into_iter().filter(|(s, _)| !s.adresse.is_empty()).collect())
    }

    fn lectures(&self) -> Vec<Session> {
        let Some(l) = self.sessions.as_ref().and_then(|s| s.GetSessions().ok()) else { return vec![] };
        l.into_iter().filter(|s| s.GetPlaybackInfo().and_then(|i| i.PlaybackStatus()) == Ok(Lecture::Playing)).collect()
    }

    /// Les écouteurs connectés ici, d'abord ceux d'où sort le son, puis tous ceux que Windows connaît.
    fn presents(&mut self) -> (Vec<String>, Vec<String>) {
        let mut l = self.sorties().unwrap_or_default();
        let voulue = unsafe { self.audio.GetDefaultAudioEndpoint(eRender, eConsole).and_then(|d| Ok(texte(d.GetId()?))) }.unwrap_or_default();
        l.sort_by_key(|(s, _)| s.id != voulue);
        let mut ici = Vec::new();
        // Un casque connecté dont on ne trouve aucune sortie compte quand même.
        let muets = self.appaires.iter().filter(|a| a.connecte && l.iter().all(|(s, _)| s.adresse != a.adresse)).map(|a| &a.adresse);
        for a in l.iter().filter(|(_, active)| *active).map(|(s, _)| &s.adresse).chain(muets) {
            if !ici.contains(a) {
                ici.push(a.clone());
            }
        }
        let mut tous: Vec<String> = l.into_iter().map(|(s, _)| s.adresse).chain(self.appaires.iter().map(|a| a.adresse.clone())).collect();
        tous.sort();
        tous.dedup();
        (ici, tous)
    }

    /// Recopie le son vers les autres casques voulus, si Windows joue dans l'un d'eux. S'il joue ailleurs, l'utilisateur l'a choisi : on le laisse.
    /// Renvoie ceux qui restent muets, parce que Windows refuse.
    fn partager(&mut self, voulus: &[String], partage: &mut Option<Partage>) -> String {
        let l: Vec<Sortie> = if voulus.is_empty() { vec![] } else { self.sorties().unwrap_or_default().into_iter().filter(|(s, active)| *active && voulus.contains(&s.adresse)).map(|(s, _)| s).collect() };
        let source = unsafe { self.audio.GetDefaultAudioEndpoint(eRender, eConsole).and_then(|d| Ok(texte(d.GetId()?))) }.unwrap_or_default();
        let premier = l.iter().find(|s| s.id == source).map(|s| s.adresse.clone());
        let (autres, cibles): (Vec<String>, Vec<String>) = voulus.iter().filter(|a| premier.is_some() && premier.as_ref() != Some(*a))
            .filter_map(|a| l.iter().filter(|s| s.adresse == *a).max_by_key(|s| self.qualite(&s.id)).map(|s| (a.clone(), s.id.clone()))).unzip();
        if cibles.is_empty() {
            *partage = None;
        } else if !partage.as_ref().is_some_and(|p| p.fait(&source, &cibles)) {
            *partage = None; // l'ancien s'arrête d'abord
            *partage = Some(Partage::new(source, cibles));
        }
        if partage.as_ref().is_some_and(|p| !p.joue()) { autres.join(",") } else { "-".into() }
    }

    /// Un casque a parfois deux sorties : celle des appels, en mono, n'est pas pour la musique.
    fn qualite(&self, id: &str) -> u32 {
        unsafe {
            let Ok(c) = self.audio.GetDevice(&windows::core::HSTRING::from(id)).and_then(|d| d.Activate::<IAudioClient>(CLSCTX_ALL, None)) else { return 0 };
            let Ok(f) = c.GetMixFormat() else { return 0 };
            let q = (*f).nSamplesPerSec * (*f).nChannels as u32;
            CoTaskMemFree(Some(f as _));
            q
        }
    }

    fn etat(&mut self) -> String {
        let (ici, tous) = self.presents();
        format!("casque {} {} {}", if ici.is_empty() { "-".into() } else { ici.join(",") }, !self.lectures().is_empty() as u8, tous.join(","))
    }

    /// Met la musique en pause et dit laquelle.
    fn pause(&self) -> Vec<Session> {
        self.lectures().into_iter().filter(|s| s.TryPauseAsync().and_then(|op| attendre(op, 3)) == Ok(true)).collect()
    }

    /// Connecte ou déconnecte ces écouteurs. Windows répond tout de suite et agit ensuite : on regarde s'ils ont suivi.
    /// Pour les connecter, on les appelle sans arrêt : tant que l'autre appareil les tient, et quelques secondes après, ils ne répondent pas.
    fn basculer(&mut self, adresse: &str, connecter: bool) -> bool {
        let ordre = if connecter { KSPROPERTY_ONESHOT_RECONNECT } else { KSPROPERTY_ONESHOT_DISCONNECT };
        let ordre = KSIDENTIFIER { Anonymous: KSIDENTIFIER_0 { Anonymous: KSIDENTIFIER_0_0 { Set: KSPROPSETID_BtAudio, Id: ordre.0 as u32, Flags: KSPROPERTY_TYPE_GET } } };
        let debut = Instant::now();
        let note = |quoi: String| dire_ligne(&format!("casque-note {:.1} s : {quoi}", debut.elapsed().as_secs_f32()));
        let duree = Duration::from_secs(if connecter { 25 } else { 5 });
        let cible = u64::from_str_radix(adresse, 16).unwrap_or(0);
        let mut appel = connecter.then(|| spawn(move || appeler(cible)));
        let mut encore = debut;
        loop {
            let l: Vec<_> = self.sorties().unwrap_or_default().into_iter().filter(|(s, _)| s.adresse == adresse).collect();
            if l.iter().any(|(_, active)| *active) == connecter {
                note(format!("{} sorties, {}", l.len(), if connecter { "connectés" } else { "déconnectés" }));
                return !l.is_empty();
            }
            if debut.elapsed() > duree {
                note(format!("{} sorties, abandon", l.len()));
                return false;
            }
            if appel.as_ref().is_some_and(|a| a.is_finished()) {
                let code = appel.take().unwrap().join().unwrap_or(-1);
                note(format!("appel {code}"));
                if repond(code) {
                    encore = Instant::now(); // la liaison radio est ouverte, c'est le moment
                }
                appel = Some(spawn(move || { sleep(Duration::from_millis(700)); appeler(cible) }));
            }
            if Instant::now() >= encore {
                for (s, _) in &l {
                    let mut n = 0;
                    let r = unsafe { s.commande.KsProperty(&ordre, size_of::<KSIDENTIFIER>() as u32, null_mut(), 0, &mut n) };
                    note(format!("demande {}", r.map_or_else(|e| format!("{:#x}", e.code().0), |_| "acceptée".into())));
                }
                encore = Instant::now() + Duration::from_secs(4);
            }
            sleep(Duration::from_millis(120));
        }
    }
}

/// Ouvre la liaison radio avec cette adresse, et renvoie l'erreur de Windows : il y en a toujours une, car le service demandé n'existe pas.
/// Bloque jusqu'à la réponse, ou environ cinq secondes s'il n'y en a pas.
fn appeler(adresse: u64) -> i32 {
    use windows::Win32::Devices::Bluetooth::{AF_BTH, BTHPROTO_RFCOMM, SOCKADDR_BTH};
    use windows::Win32::Networking::WinSock::{closesocket, connect, socket, WSAGetLastError, WSAStartup, SOCK_STREAM, WSADATA};
    unsafe {
        WSAStartup(0x202, &mut WSADATA::default());
        let Ok(s) = socket(AF_BTH as i32, SOCK_STREAM, BTHPROTO_RFCOMM as i32) else { return WSAGetLastError().0 };
        let a = SOCKADDR_BTH { addressFamily: AF_BTH, btAddr: adresse, serviceClassId: GUID::from_u128(0x5b7d1e0c_93a4_4f0e_8c55_2f6e1f0a7b31), port: 0 };
        let r = connect(s, &a as *const _ as _, size_of::<SOCKADDR_BTH>() as i32);
        let code = if r == 0 { 0 } else { WSAGetLastError().0 };
        closesocket(s);
        code
    }
}

/// Les écouteurs ont-ils répondu ? Non si la radio est coupée ou l'attente dépassée.
fn repond(code: i32) -> bool {
    !matches!(code, -1 | 10050 | 10051 | 10060 | 10064 | 10065)
}

/// Le boîtier auquel appartient cette sortie : le même pour toutes celles d'un casque.
fn boitier(d: &IMMDevice) -> Result<GUID> {
    use windows::Win32::Devices::FunctionDiscovery::PKEY_Device_ContainerId;
    use windows::Win32::System::Com::STGM_READ;
    unsafe {
        let v = d.OpenPropertyStore(STGM_READ)?.GetValue(&PKEY_Device_ContainerId)?;
        let p = v.Anonymous.Anonymous.Anonymous.puuid as *const GUID; // VT_CLSID
        Ok(if p.is_null() { GUID::zeroed() } else { *p })
    }
}

/// Son nom dans les réglages de Windows : « Casque (ACCENTUM) ».
fn nom(d: &IMMDevice) -> Result<String> {
    use windows::Win32::Devices::FunctionDiscovery::PKEY_Device_FriendlyName;
    use windows::Win32::System::Com::STGM_READ;
    Ok(unsafe { d.OpenPropertyStore(STGM_READ)?.GetValue(&PKEY_Device_FriendlyName)? }.to_string())
}

/// Prévenu dès qu'une lecture commence ou s'arrête, dans n'importe quelle appli.
fn suivre(sessions: &Sessions, tx: &Sender<String>) {
    let Ok(l) = sessions.GetSessions() else { return };
    for s in l {
        let tx = tx.clone();
        let _ = s.PlaybackInfoChanged(&TypedEventHandler::new(move |_, _| { let _ = tx.send(String::new()); Ok(()) }));
    }
}

pub fn conduire(rx: Receiver<String>, tx: Sender<String>) {
    let mut c = match Casque::new() {
        Ok(c) => c,
        Err(e) => return dire_ligne(&format!("casque-erreur {e}")),
    };
    if let Some(s) = c.sessions.clone() {
        suivre(&s, &tx);
        let t = tx.clone();
        // shortcut : une session gardée est écoutée plusieurs fois, un réveil de trop ne coûte qu'une lecture de l'état.
        let _ = s.SessionsChanged(&TypedEventHandler::new(move |s: windows::core::Ref<Sessions>, _| { if let Some(s) = s.as_ref() { suivre(s, &t); } let _ = t.send(String::new()); Ok(()) }));
    }
    let (mut dit, mut en_pause, mut suivant) = (String::new(), Vec::new(), None);
    let (mut voulus, mut partage, mut muets) = (Vec::<String>::new(), None, String::from("-"));
    loop {
        let m = c.partager(&voulus, &mut partage);
        if m != muets {
            dire_ligne(&format!("casque-muets {m}"));
            muets = m;
        }
        match suivant.take().map_or_else(|| rx.recv_timeout(Duration::from_secs(3)), Ok) {
            Ok(l) => {
                let mut m = l.split_whitespace();
                let fait = match (m.next(), m.next()) {
                    (Some("pause"), _) => { // si plus rien ne joue, on garde ce qui attend déjà de reprendre
                        let l = c.pause();
                        if !l.is_empty() { en_pause = l; }
                        true
                    }
                    (Some("partager"), a) => {
                        voulus = a.filter(|a| *a != "-").map_or(vec![], |a| a.split(',').map(String::from).collect());
                        continue;
                    }
                    (Some("reprendre"), _) => { reprendre(&mut en_pause); true }
                    (Some("lacher"), Some(a)) => {
                        if c.presents().0.first().is_some_and(|b| b == a) { c.pause(); } // sinon la musique sort ailleurs, elle peut continuer
                        c.basculer(a, false)
                    }
                    (Some("ecarter"), Some(a)) => c.basculer(a, false),
                    (Some("prendre"), Some(a)) => {
                        let la = c.basculer(a, true);
                        if la { reprendre(&mut en_pause); }
                        la
                    }
                    _ => { // un simple réveil
                        sleep(Duration::from_millis(250)); // un morceau qui s'enchaîne s'arrête un instant
                        suivant = ordre(&rx);
                        parler(&mut c, &mut dit);
                        continue;
                    }
                };
                parler(&mut c, &mut dit);
                dire_ligne(&format!("casque-fait {}", fait as u8));
            }
            Err(RecvTimeoutError::Timeout) => parler(&mut c, &mut dit),
            Err(RecvTimeoutError::Disconnected) => return,
        }
    }
}

/// Passe les réveils en attente, et renvoie l'ordre qui se trouvait derrière.
fn ordre(rx: &Receiver<String>) -> Option<String> {
    rx.try_iter().find(|l| !l.is_empty())
}

fn reprendre(l: &mut Vec<Session>) {
    for s in l.drain(..) {
        let _ = s.TryPlayAsync();
    }
}

fn parler(c: &mut Casque, dit: &mut String) {
    let e = c.etat();
    if e != *dit {
        dire_ligne(&e);
        *dit = e;
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn aucun_ordre_perdu() {
        let (tx, rx) = std::sync::mpsc::channel();
        for l in ["", "", "lacher A", "", "prendre A"] {
            tx.send(l.to_string()).unwrap();
        }
        assert_eq!((super::ordre(&rx), super::ordre(&rx), super::ordre(&rx)), (Some("lacher A".into()), Some("prendre A".into()), None));
    }

    #[test]
    fn repond() {
        assert!(super::repond(10049) && !super::repond(10060));
    }

    #[test]
    fn adresse_dans_le_chemin() {
        let a = |s| super::adresse(s);
        assert_eq!(a(r"{2}.\\?\bthenum#{0000110b-0000-1000-8000-00805f9b34fb}_vid&00010075_pid&a013#7&2f5d1e3a&0&a4c6f0112233_c00000000#{6994ad04-93ef-11d0-a3cc-00a0c9223196}\src"), Some("A4C6F0112233".into()));
        assert_eq!(a(r"{2}.\\?\bthhfenum#bthhfpaudio#8&26ab4f3&0&97#{6994ad04-93ef-11d0-a3cc-00a0c9223196}\wave"), None);
    }
}
