import { $, api, ecouter } from "./base.js";
import { DOUX, REBOND, SORTIE, basculer, cadre, venir, partir } from "./mouvement.js";
import { cacher, goutteDuPC, naitre, passerGoutte, poserCasque, quandCasque, rapprocher, rentrer } from "./gouttes.js";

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
  const carte = $("#associer"), cachee = carte.hidden, { x, y, r } = goutteDuPC();
  carte.hidden = false;
  const c = carte.getBoundingClientRect();
  carte.hidden = cachee;
  const [h, l] = [c.height / 2 - r, c.width / 2 - r];
  return { translate: `${x - c.x - c.width / 2}px ${y - c.y - c.height / 2}px`, clipPath: `inset(${h}px ${l}px ${h}px ${l}px round ${r}px)` };
}
// La carte se resserre en goutte, qui devient le PC, puis le téléphone s'en détache.
async function relier() {
  const carte = $("#associer"), ouverte = !carte.hidden;
  if (ouverte) {
    await partir(carte, enGoutte(), { duration: 340, easing: "cubic-bezier(.6,0,.8,.6)" });
    carte.hidden = true;
  }
  $("#relie").classList.remove("absent");
  naitre(ouverte);
  venir($("#retirer"), { translate: "0 60vh" }, DOUX, { delay: 500 });
}
// Le téléphone est réabsorbé, puis la goutte du PC s'ouvre et redevient la carte.
async function separer() {
  const carte = $("#associer"), relie = !$("#relie").matches(".absent");
  if (relie) {
    $("#etat").textContent = "";
    await rentrer();
    cacher();
    $("#relie").classList.add("absent");
  }
  carte.hidden = false;
  venir(carte, relie ? enGoutte() : { translate: "0 100vh" }, DOUX);
}
async function afficher(e) {
  const avant = precedent;
  precedent = e;
  $("#pc").textContent = e.pc;
  if (e.relie) {
    $("#tel-nom").textContent = e.nom;
    $("#fiche-nom").textContent = `Retirer ${e.nom} ?`;
    clearTimeout(minuteur);
    codes = null;
    if (!avant?.relie) await relier();
  } else {
    if (!codes) nouveauQR();
    if (avant?.relie !== false) await separer();
  }
  if (precedent !== e) return; // l'état a encore changé pendant l'animation
  document.body.classList.toggle("connecte", e.relie && e.connecte);
  rapprocher(e.relie && e.connecte);
  const sansBT = e.relie && e.connecte && e.radio && e.voie !== "bt";
  if (!sansBT) aide = false;
  basculer($("#bluetooth"), sansBT && !aide, { translate: "0 60vh" }, REBOND);
  montrerCasque(e.connecte ? e.casque : {});
  const texte = !e.relie ? "" : aide ? "Sur ton téléphone, ouvre Echo-system et touche « Relier le PC en Bluetooth ». Accepte le même code sur les deux écrans."
    : e.connecte ? (e.voie === "bt" ? "Relié en Bluetooth. " : "Relié par le Wi-Fi. ") + (e.mains.relie ? "Quand tu appelles d'ici, le son sort de ce PC." : e.voie === "bt" ? `Le son des appels reste sur le téléphone (${e.mains.etat || "non installé"}).` : "Tes messages et tes appels arrivent ici en direct.")
    : "Téléphone introuvable. " + (e.bt ? "Est-il à côté, avec le Bluetooth allumé ?" : "Est-il sur le même Wi-Fi ?");
  if ($("#etat").textContent === texte) return;
  $("#etat").textContent = texte;
  venir($("#etat"), { translate: "0 60vh" }, DOUX, { delay: avant?.relie ? 0 : 400 });
}
// Un message arrive : une goutte passe du téléphone au PC, puis l'icône sursaute.
function passerMessage() {
  passerGoutte();
  venir($("#applis img"), { translate: "0 -13px", rotate: "-9deg" }, REBOND, { delay: 560, fill: "none" });
}

// Les écouteurs que les deux appareils connaissent suivent la musique tout seuls. Toucher leur goutte, ou la tirer vers l'autre appareil, les fait passer aussi.
function montrerCasque(c) {
  const b = $("#d-casque");
  if (c.ou) b.querySelector("strong").textContent = c.nom;
  b.classList.toggle("loin", c.ou === "loin");
  const texte = !c.ou ? "" : `${c.nom} : ` + (c.manque && c.ou !== "entre" ? `appaire-les aussi avec ${c.manque === "pc" ? "ce PC" : "ton téléphone"}, dans ses réglages Bluetooth.`
    : { pc: "le son sort de ce PC. Clique sur leur bulle pour les passer au téléphone.", tel: "le son sort du téléphone. Clique sur leur bulle pour les avoir ici.", entre: "ils changent d'appareil…",
      deux: "connectés aux deux appareils.", loin: "pas connectés. Mets-les, puis clique sur leur bulle pour les avoir ici." }[c.ou]);
  if ($("#ou-casque").textContent !== texte) {
    $("#ou-casque").textContent = texte;
    if (texte) venir($("#ou-casque"), { translate: "0 60vh" }, DOUX);
  }
  poserCasque(c.ou);
}
quandCasque(() => {
  const { ou } = precedent.casque;
  if (["pc", "tel", "loin"].includes(ou)) api("casque", ou === "pc" ? "tel" : "pc").catch((x) => ($("#etat").textContent = x.message));
});
// Windows ne se laisse trouver que quand sa page Bluetooth est ouverte.
let aide = false;
$("#bluetooth").onclick = async () => {
  await api("bluetooth").catch(() => {});
  aide = true;
  afficher(precedent);
};
for (const b of document.querySelectorAll("[data-app]")) b.onclick = () => api("ouvrir", { app: b.dataset.app }).catch((e) => ($("#etat").textContent = e.message));
// La fiche sort du bouton qu'on touche, et y retourne.
const fiche = $("#fiche");
function enBouton() {
  const b = cadre($("#retirer")), f = cadre(fiche);
  return { translate: `${b.x + b.width / 2 - f.x - f.width / 2}px ${b.y + b.height / 2 - f.y - f.height / 2}px`, scale: `${b.width / f.width} ${b.height / f.height}` };
}
$("#retirer").onclick = () => {
  fiche.showModal();
  venir(fiche, enBouton(), REBOND);
};
async function refermer(e) {
  e.preventDefault();
  await partir(fiche, enBouton(), SORTIE);
  fiche.close();
  if (e.submitter?.value === "oui") api("oublier");
}
fiche.oncancel = refermer;
fiche.querySelector("form").onsubmit = refermer;

ecouter("echo-system", { etat: afficher, recu: passerMessage, mains: (mains) => precedent && afficher({ ...precedent, mains }), casque: (casque) => precedent && afficher({ ...precedent, casque }) });
