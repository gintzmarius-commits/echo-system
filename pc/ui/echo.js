import { $, api, ecouter } from "./base.js";
import { DOUX, REBOND, SORTIE, venir, partir } from "./mouvement.js";

let codes = null;
let minuteur = 0;
let precedent = null;

async function nouveauQR() {
  clearTimeout(minuteur);
  try {
    codes = await api("associer");
    $("#qr-lien").src = codes.qr;
    $("#qr-apk").src = codes.apk;
    tourner(false);
    minuteur = setTimeout(nouveauQR, codes.secondes * 900); // avant qu'il expire
  } catch (e) {
    $("#qr-aide").textContent = e.message;
  }
}
function tourner(apk) {
  $("#qr").classList.toggle("dos", apk);
  $("#qr-titre").textContent = apk ? "Installe l'appli" : "Relie ton téléphone";
  $("#qr-aide").textContent = apk ? "Scanne ce code avec l'appareil photo du téléphone." : "Ouvre Echo-system sur ton téléphone et scanne ce code.";
  $("#retourner").textContent = apk ? "C'est fait, relier le téléphone" : "Je n'ai pas encore l'appli";
}
$("#retourner").onclick = () => tourner(!$("#qr").classList.contains("dos"));

// L'une des deux cartes s'en va d'un côté, l'autre arrive par l'autre.
async function montrer(carte, autre, premiere) {
  if (!autre.hidden) { await partir(autre, { translate: "-120vw 0" }, SORTIE); autre.hidden = true; }
  if (!carte.hidden) return;
  carte.hidden = false;
  venir(carte, premiere ? { scale: ".8" } : { translate: "110vw 0" }, premiere ? REBOND : DOUX);
}
async function afficher(e) {
  const avant = precedent;
  precedent = e;
  document.body.classList.toggle("connecte", e.relie && e.connecte);
  if (e.relie) {
    $("#tel-nom").textContent = e.nom;
    $("#fiche-nom").textContent = `Retirer ${e.nom} ?`;
    $("#etat").textContent = e.connecte ? "Relié. Tes messages arrivent ici en direct." : "Téléphone introuvable. Est-il sur le même Wi-Fi ?";
    clearTimeout(minuteur);
    codes = null;
    montrer($("#relie"), $("#associer"), !avant);
  } else {
    if (!codes) nouveauQR();
    montrer($("#associer"), $("#relie"), !avant);
  }
}
// Un message arrive : le téléphone et l'icône tressautent.
function passerMessage() {
  venir($("#disque"), { rotate: "-10deg" }, REBOND);
  venir($("#ouvrir-messages img"), { translate: "0 -12px" }, REBOND, { delay: 160, fill: "none" });
}

$("#ouvrir-messages").onclick = () => api("ouvrir").catch((e) => ($("#etat").textContent = e.message));
$("#retirer").onclick = () => {
  const d = $("#fiche");
  d.returnValue = "non";
  d.showModal();
  venir(d, { scale: ".6" }, REBOND);
  d.onclose = () => d.returnValue === "oui" && api("oublier");
};

ecouter("echo-system", { etat: afficher, recu: passerMessage });
