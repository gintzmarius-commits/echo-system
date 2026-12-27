import { $, api, ecouter } from "./base.js";
import { DOUX, REBOND, GOUTTE, venir, partir } from "./mouvement.js";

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
  for (const e of [$("#qr-titre"), $("#qr-aide")]) venir(e, { scale: ".7" }, REBOND);
};

// La carte rétrécie, exactement de la taille et à la place de la goutte du PC.
function enGoutte() {
  const scene = $("#scene"), carte = $("#associer");
  const caches = [scene.hidden, carte.hidden];
  scene.hidden = carte.hidden = false;
  const g = $("#g-pc").getBoundingClientRect(), c = carte.getBoundingClientRect();
  [scene.hidden, carte.hidden] = caches;
  const [h, l] = [(c.height - g.height) / 2, (c.width - g.width) / 2];
  return {
    translate: `${g.x + g.width / 2 - c.x - c.width / 2}px ${g.y + g.height / 2 - c.y - c.height / 2}px`,
    clipPath: `inset(${h}px ${l}px ${h}px ${l}px round ${g.width / 2}px)`,
  };
}
const RENTRE = { duration: 340, easing: "cubic-bezier(.6,0,.8,.6)" };
// La carte se resserre en goutte, qui devient le PC, puis le téléphone s'en détache.
async function relier() {
  const carte = $("#associer");
  const depuisCarte = !carte.hidden;
  if (depuisCarte) {
    await partir(carte, enGoutte(), RENTRE);
    carte.hidden = true;
  }
  $("#scene").hidden = $("#ouvrir-messages").hidden = false;
  venir($("#g-pc"), { transform: depuisCarte ? "scale(1.1, .9)" : "scale(0)" }, REBOND);
  venir($("#e-pc"), { scale: "0" }, REBOND, { delay: 60 });
  venir($("#g-tel"), { transform: `translateX(${-ECART}px) scale(.55)` }, GOUTTE, { delay: 180 });
  venir($("#e-tel"), { transform: `translateX(${-ECART}px) scale(0)` }, GOUTTE, { delay: 180 });
  venir($("#ouvrir-messages"), { translate: "0 130px" }, DOUX, { delay: 420 });
  venir($("#fil-lien"), { strokeDashoffset: 1 }, DOUX, { delay: 800 });
}
// Le téléphone est réabsorbé, puis la goutte du PC s'ouvre et redevient la carte.
async function separer() {
  const scene = $("#scene"), carte = $("#associer");
  if (!scene.hidden) {
    document.body.classList.remove("connecte");
    partir($("#ouvrir-messages"), { translate: "0 130px" }, RENTRE);
    partir($("#e-tel"), { transform: `translateX(${-ECART}px) scale(0)` }, RENTRE);
    partir($("#e-pc"), { scale: "0" }, RENTRE);
    await partir($("#g-tel"), { transform: `translateX(${-ECART}px) scale(.55)` }, RENTRE);
    const depart = enGoutte();
    scene.hidden = $("#ouvrir-messages").hidden = true;
    carte.hidden = false;
    venir(carte, depart);
  } else {
    carte.hidden = false;
    venir(carte, { scale: "0" }, REBOND);
  }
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
    venir($("#etat"), { scale: "0" }, REBOND, { delay: avant?.relie ? 0 : 500 });
  }
}

// Une goutte quitte le téléphone, le PC l'avale et tremble, l'icône Messages rebondit.
function passerMessage() {
  if ($("#scene").hidden) return;
  $("#g-message").animate([
    { transform: "translateX(0) scale(.8)", easing: "cubic-bezier(.5,0,.3,1)" },
    { transform: `translateX(${-ECART}px) scale(1)` },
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
  venir(d, { scale: "0", translate: "150px -60px" }, REBOND);
  d.onclose = () => d.returnValue === "oui" && api("oublier");
};

ecouter("echo-system", { etat: afficher, recu: passerMessage });
