import { $, api, ecouter } from "./base.js";
import { VIF, DOUX, REBOND, GOUTTE, venir, partir } from "./mouvement.js";

const ECART = 295; // du centre du PC au centre du téléphone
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
$("#retourner").onclick = () => {
  tourner(!$("#qr").classList.contains("dos"));
  for (const e of [$("#qr-titre"), $("#qr-aide")]) venir(e, { opacity: 0, translate: "0 6px" }, VIF);
};

// La carte se resserre en goutte, le PC prend sa place, puis le téléphone s'en détache.
async function relier() {
  const carte = $("#associer");
  if (!carte.hidden) {
    await partir(carte, { scale: ".3", opacity: 0, borderRadius: "50%", translate: "-115px -30px" }, { duration: 260, easing: "cubic-bezier(.5,0,.8,.4)" });
    carte.hidden = true;
  }
  $("#scene").hidden = $("#ouvrir-messages").hidden = false;
  venir($("#g-pc"), { transform: "scale(.35)" }, REBOND);
  venir($("#e-pc"), { opacity: 0, scale: ".6" }, REBOND, { delay: 90 });
  venir($("#g-tel"), { transform: `translateX(${-ECART}px) scale(.55)` }, GOUTTE, { delay: 180 });
  venir($("#e-tel"), { opacity: 0, transform: `translateX(${-ECART}px) scale(.4)` }, GOUTTE, { delay: 180 });
  venir($("#ouvrir-messages"), { opacity: 0, translate: "0 80px", scale: ".8" }, REBOND, { delay: 420 });
  venir($("#fil-lien"), { strokeDashoffset: 1, opacity: 0 }, DOUX, { delay: 800 });
}
// Le téléphone est réabsorbé, puis la carte ressort.
async function separer() {
  if (!$("#scene").hidden) {
    partir($("#ouvrir-messages"), { opacity: 0, translate: "0 60px" });
    partir($("#e-tel"), { opacity: 0, transform: `translateX(${-ECART}px) scale(.4)` }, { duration: 380, easing: "cubic-bezier(.6,0,.9,.5)" });
    await partir($("#g-tel"), { transform: `translateX(${-ECART}px) scale(.55)` }, { duration: 380, easing: "cubic-bezier(.6,0,.9,.5)" });
    $("#scene").hidden = $("#ouvrir-messages").hidden = true;
  }
  $("#associer").hidden = false;
  venir($("#associer"), { opacity: 0, scale: ".4", borderRadius: "50%" }, REBOND);
}

async function afficher(e) {
  const avant = precedent;
  precedent = e;
  $("#pc").textContent = e.pc;
  if (e.relie) {
    $("#tel-nom").textContent = $("#fiche-nom").textContent = e.nom;
    clearTimeout(minuteur);
    codes = null;
    if (!avant?.relie) await relier();
  } else {
    if (!codes) nouveauQR();
    if (avant?.relie !== false) separer();
  }
  if (precedent !== e) return; // l'état a encore changé pendant l'animation
  document.body.classList.toggle("connecte", e.relie && e.connecte);
  const texte = !e.relie ? "" : e.connecte ? "Tes messages arrivent ici en direct." : "Téléphone introuvable. Est-il sur le même Wi-Fi ?";
  if ($("#etat").textContent !== texte) {
    $("#etat").textContent = texte;
    venir($("#etat"), { opacity: 0, translate: "0 8px" }, DOUX, { delay: avant?.relie ? 0 : 500 });
  }
}

// Une goutte quitte le téléphone, le PC l'avale et tremble, l'icône Messages rebondit.
function passerMessage() {
  if ($("#scene").hidden) return;
  $("#g-message").animate([
    { transform: "translateX(0) scale(.8)", opacity: 1, easing: "cubic-bezier(.5,0,.3,1)" },
    { transform: `translateX(${-ECART}px) scale(1)`, opacity: 1 },
  ], { duration: 780 });
  $("#g-tel").animate([{ transform: "none" }, { transform: "scale(.9, 1.06)", offset: 0.3 }, { transform: "none" }], { duration: 520, easing: "ease-in-out" });
  venir($("#g-pc"), { transform: "translateX(-7px) scale(1.1, .95)" }, REBOND, { delay: 620, fill: "none" });
  venir($("#e-pc"), { scale: "1.07" }, REBOND, { delay: 640, fill: "none" });
  venir($("#ouvrir-messages img"), { translate: "0 -13px", rotate: "-9deg" }, REBOND, { delay: 760, fill: "none" });
}

$("#ouvrir-messages").onclick = () => api("ouvrir").catch((e) => ($("#etat").textContent = e.message));
$("#e-tel").onclick = () => {
  const d = $("#fiche");
  d.returnValue = "non";
  d.showModal();
  venir(d, { opacity: 0, scale: ".5", translate: "160px -40px" }, REBOND);
  d.onclose = () => d.returnValue === "oui" && api("oublier");
};

ecouter("echo-system", { etat: afficher, recu: passerMessage });
