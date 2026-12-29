//! Plusieurs casques sur le même PC : Windows ne joue que dans un seul, sa sortie par défaut. Ce fil recopie ce qui en sort vers les autres.
//! Le son ne quitte pas le PC et n'est jamais enregistré.

use super::dire_ligne;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::Arc;
use std::thread::{sleep, spawn, JoinHandle};
use std::time::{Duration, Instant};
use windows::core::{Result, HSTRING};
use windows::Win32::Media::Audio::*;
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CoTaskMemFree, CLSCTX_ALL, COINIT_MULTITHREADED};

/// D'avance dans chaque casque, en millisecondes : c'est aussi le retard qu'ils ont sur le premier.
const AVANCE: u32 = 50;

pub struct Partage {
    source: String,
    cibles: Vec<String>,
    arret: Arc<AtomicBool>,
    fil: JoinHandle<()>,
    debut: Instant,
}

impl Partage {
    /// Joue dans les sorties `cibles` tout ce qui sort de `source` : les identifiants de Windows.
    pub fn new(source: String, cibles: Vec<String>) -> Self {
        let arret = Arc::new(AtomicBool::new(false));
        let (s, c, a) = (source.clone(), cibles.clone(), arret.clone());
        let fil = spawn(move || {
            unsafe { let _ = CoInitializeEx(None, COINIT_MULTITHREADED); }
            if let Err(e) = recopier(&s, &c, &a) {
                dire_ligne(&format!("casque-note partage arrêté : {:#x} {}", e.code().0, e.message()));
            }
        });
        Partage { source, cibles, arret, fil, debut: Instant::now() }
    }

    /// Est-ce déjà ce travail ? Si Windows l'a refusé, on ne le redemande qu'une fois par minute.
    pub fn fait(&self, source: &str, cibles: &[String]) -> bool {
        self.source == source && self.cibles == cibles && (self.joue() || self.debut.elapsed() < Duration::from_secs(60))
    }

    /// Certains pilotes ne jouent que dans un casque à la fois : le fil s'arrête alors aussitôt.
    pub fn joue(&self) -> bool {
        !self.fil.is_finished()
    }
}

impl Drop for Partage {
    fn drop(&mut self) {
        self.arret.store(true, Relaxed);
    }
}

struct Sortie {
    client: IAudioClient,
    tampon: IAudioRenderClient,
    taille: u32,
    joue: bool,
}

impl Sortie {
    fn new(audio: &IMMDeviceEnumerator, id: &str, format: *const WAVEFORMATEX) -> Result<Self> {
        unsafe {
            let client: IAudioClient = audio.GetDevice(&HSTRING::from(id))?.Activate(CLSCTX_ALL, None)?;
            // Windows convertit vers ce que joue ce casque.
            client.Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY, 4_000_000, 0, format, None)?;
            Ok(Sortie { tampon: client.GetService()?, taille: client.GetBufferSize()?, client, joue: false })
        }
    }

    fn ecrire(&mut self, son: Option<*const u8>, trames: u32, octets: u32, avance: u32) -> Result<()> {
        unsafe {
            let plein = self.client.GetCurrentPadding()?;
            if plein == 0 { // au début, ou s'il a manqué de son : un peu de silence d'avance
                self.tampon.GetBuffer(avance)?;
                self.tampon.ReleaseBuffer(avance, AUDCLNT_BUFFERFLAGS_SILENT.0 as u32)?;
            }
            // Les horloges des deux casques ne vont pas exactement au même pas : quand celui-ci prend du retard, on saute un paquet.
            if plein > avance * 3 || plein.max(avance) + trames > self.taille {
                return Ok(());
            }
            let vers = self.tampon.GetBuffer(trames)?;
            if let Some(son) = son {
                std::ptr::copy_nonoverlapping(son, vers, (trames * octets) as usize);
            }
            self.tampon.ReleaseBuffer(trames, if son.is_none() { AUDCLNT_BUFFERFLAGS_SILENT.0 as u32 } else { 0 })?;
            if !self.joue {
                self.client.Start()?;
                self.joue = true;
            }
        }
        Ok(())
    }

    /// Plus rien ne joue : il se repose, sinon le casque resterait allumé pour rien.
    fn taire(&mut self) -> Result<()> {
        if self.joue {
            unsafe { self.client.Stop()?; self.client.Reset()?; }
            self.joue = false;
        }
        Ok(())
    }
}

fn recopier(source: &str, cibles: &[String], arret: &AtomicBool) -> Result<()> {
    unsafe {
        let audio: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?;
        let entree: IAudioClient = audio.GetDevice(&HSTRING::from(source))?.Activate(CLSCTX_ALL, None)?;
        let format = entree.GetMixFormat()?;
        let (octets, avance) = ((*format).nBlockAlign as u32, (*format).nSamplesPerSec * AVANCE / 1000);
        let prets = entree.Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK, 2_000_000, 0, format, None)
            .and_then(|_| cibles.iter().map(|id| Sortie::new(&audio, id, format)).collect::<Result<Vec<_>>>());
        CoTaskMemFree(Some(format as _));
        let mut sorties = prets?;
        let capture: IAudioCaptureClient = entree.GetService()?;
        entree.Start()?;
        dire_ligne(&format!("casque-note partage : le son va aussi dans {} autre(s) casque(s)", sorties.len()));
        let mut dernier = Instant::now();
        while !arret.load(Relaxed) {
            while capture.GetNextPacketSize()? > 0 {
                let (mut son, mut trames, mut etat) = (std::ptr::null_mut(), 0, 0);
                capture.GetBuffer(&mut son, &mut trames, &mut etat, None, None)?;
                let muet = etat & AUDCLNT_BUFFERFLAGS_SILENT.0 as u32 != 0;
                let fait = sorties.iter_mut().try_for_each(|s| s.ecrire((!muet).then_some(son as *const u8), trames, octets, avance));
                capture.ReleaseBuffer(trames)?;
                fait?;
                if !muet {
                    dernier = Instant::now();
                }
            }
            if dernier.elapsed() > Duration::from_secs(10) {
                sorties.iter_mut().try_for_each(Sortie::taire)?;
            }
            sleep(Duration::from_millis(5));
        }
        let _ = entree.Stop();
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use windows::Win32::Media::Audio::Endpoints::IAudioMeterInformation;

    /// Un la sort de la sortie par défaut : l'autre doit le jouer aussi, puis se taire quand le partage s'arrête.
    #[test]
    #[ignore = "demande deux sorties audio"]
    fn le_son_va_dans_les_deux() -> Result<()> {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
            let audio: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?;
            let id = |d: IMMDevice| d.GetId().map(|p| p.to_string().unwrap());
            let source = id(audio.GetDefaultAudioEndpoint(eRender, eConsole)?)?;
            let toutes = audio.EnumAudioEndpoints(eRender, DEVICE_STATE_ACTIVE)?;
            let autre = (0..toutes.GetCount()?).map(|i| id(toutes.Item(i).unwrap()).unwrap()).find(|i| *i != source).expect("une seule sortie audio");
            println!("de {source} vers {autre}");
            let niveau: IAudioMeterInformation = audio.GetDevice(&HSTRING::from(&autre))?.Activate(CLSCTX_ALL, None)?;
            let client: IAudioClient = audio.GetDevice(&HSTRING::from(&source))?.Activate(CLSCTX_ALL, None)?;
            let format = client.GetMixFormat()?;
            let (voies, rythme) = ((*format).nChannels as usize, (*format).nSamplesPerSec);
            assert_eq!({ (*format).wBitsPerSample }, 32);
            let mut jouer = Sortie::new(&audio, &source, format)?;
            let mut n = 0;
            let mut ecouter = |secondes| -> Result<f32> {
                let (debut, mut fort) = (Instant::now(), 0f32);
                while debut.elapsed() < Duration::from_secs(secondes) {
                    let son: Vec<f32> = (0..480).flat_map(|i| vec![((n + i) as f32 * 440.0 * std::f32::consts::TAU / rythme as f32).sin() * 0.5; voies]).collect();
                    n += 480;
                    jouer.ecrire(Some(son.as_ptr() as _), 480, voies as u32 * 4, rythme / 10)?;
                    sleep(Duration::from_millis(9));
                    fort = fort.max(niveau.GetPeakValue()?);
                }
                Ok(fort)
            };
            let avant = ecouter(1)?;
            let p = Partage::new(source.clone(), vec![autre.clone()]);
            let pendant = ecouter(3)?;
            assert!(p.joue() && p.fait(&source, &[autre]), "le partage s'est arrêté");
            drop(p);
            ecouter(1)?;
            let apres = ecouter(1)?;
            println!("avant {avant}, pendant {pendant}, après {apres}");
            assert!(avant < 0.01 && pendant > 0.2 && apres < 0.01);
        }
        Ok(())
    }
}
