//! Les notifications de toutes les applis de Windows, lues pour que le noyau les montre en goutte de verre (pc/notifs.go).
//! Windows ne les laisse lire qu'avec l'accord de l'utilisateur, dans Confidentialité et sécurité.
//!   reçu : « demander » l'accord, « suivre », « arreter »
//!   écrit : « notifs 1 » : l'accord, 0 pas encore demandé, 1 donné, 2 refusé
//!           « notif », puis l'identifiant de l'appli, son nom, le titre, le texte et l'image de l'appli en hexadécimal, séparés par des tabulations

use super::{attendre, dire_ligne};
use std::collections::HashSet;
use std::sync::mpsc::{Receiver, RecvTimeoutError, Sender};
use std::time::Duration;
use windows::core::Result;
use windows::Foundation::{Size, TypedEventHandler};
use windows::Storage::Streams::DataReader;
use windows::UI::Notifications::Management::UserNotificationListener;
use windows::UI::Notifications::{KnownNotificationBindings, NotificationKinds, UserNotification};

fn propre(s: String) -> String {
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn logo(n: &UserNotification) -> Result<String> {
    let flux = attendre(n.AppInfo()?.DisplayInfo()?.GetLogo(Size { Width: 64.0, Height: 64.0 })?.OpenReadAsync()?, 5)?;
    let taille = (flux.Size()? as u32).min(1 << 20);
    let l = DataReader::CreateDataReader(&flux)?;
    attendre(l.LoadAsync(taille)?.into(), 5)?;
    let mut b = vec![0; taille as usize];
    l.ReadBytes(&mut b)?;
    Ok(b.iter().map(|o| format!("{o:02x}")).collect())
}

fn ligne(n: &UserNotification) -> Result<String> {
    let appli = n.AppInfo()?;
    let mut textes = Vec::new();
    for t in n.Notification()?.Visual()?.GetBinding(&KnownNotificationBindings::ToastGeneric()?)?.GetTextElements()? {
        textes.push(propre(t.Text()?.to_string()));
    }
    let titre = if textes.is_empty() { String::new() } else { textes.remove(0) };
    let nom = appli.DisplayInfo()?.DisplayName().unwrap_or_default().to_string();
    Ok(format!("notif\t{}\t{}\t{titre}\t{}\t{}", propre(appli.AppUserModelId()?.to_string()), propre(nom), textes.join(" "), logo(n).unwrap_or_default()))
}

pub fn conduire(rx: Receiver<String>, tx: Sender<String>) {
    let Ok(guichet) = UserNotificationListener::Current() else { return };
    // Windows ne prévient pas toujours : on relit aussi de temps en temps.
    let prevenu = guichet.NotificationChanged(&TypedEventHandler::new(move |_, _| { let _ = tx.send(String::new()); Ok(()) })).is_ok();
    let (mut suivre, mut accord) = (false, -1);
    let mut vues: Option<HashSet<u32>> = None;
    loop {
        match rx.recv_timeout(Duration::from_millis(if suivre && !prevenu { 700 } else { 3000 })) {
            Ok(o) => match o.as_str() {
                "suivre" => suivre = true,
                "arreter" => (suivre, vues) = (false, None),
                "demander" => {
                    let r = guichet.RequestAccessAsync().and_then(|op| attendre(op, 120));
                    dire_ligne(&format!("notifs-note demande : {r:?}"));
                    accord = -1; // à redire
                }
                _ => {}
            },
            Err(RecvTimeoutError::Disconnected) => return,
            Err(RecvTimeoutError::Timeout) => {}
        }
        let a = guichet.GetAccessStatus().map_or(0, |a| a.0);
        if a != accord {
            accord = a;
            dire_ligne(&format!("notifs {a}"));
        }
        if !suivre || a != 1 {
            continue;
        }
        let Ok(toutes) = guichet.GetNotificationsAsync(NotificationKinds::Toast).and_then(|op| attendre(op, 10)) else { continue };
        let mut ici = HashSet::new();
        for n in &toutes {
            let Ok(id) = n.Id() else { continue };
            ici.insert(id);
            // celles qui étaient là avant nous ne sont pas nouvelles
            if vues.as_ref().is_some_and(|v| !v.contains(&id)) {
                match ligne(&n) {
                    Ok(l) => dire_ligne(&l),
                    Err(e) => dire_ligne(&format!("notifs-note illisible : {e}")),
                }
            }
        }
        vues = Some(ici);
    }
}
