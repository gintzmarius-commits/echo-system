import { $, api, ecouter, el, icone, synchroniser } from "./base.js";
import { menu } from "./menu.js";
import { DOUX, REBOND, SORTIE, basculer, cadre, venir, partir } from "./mouvement.js";
import { cacher, goutteDuPC, naitre, passerGoutte, poserCasques, rapprocher, rentrer } from "./gouttes.js";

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
  montrerCasques(e.connecte ? e.casques ?? [] : []);
  basculer($("#ajouter"), e.relie && e.connecte, { translate: "0 60vh" }, REBOND);
  basculer($("#notifs"), e.verre === "non" || e.verre === "accord", { translate: "0 60vh" }, REBOND);
  basculer($("#bannieres"), e.verre === "oui", { translate: "0 60vh" }, REBOND);
  const texte = !e.relie ? "" : e.verre === "accord" ? "Windows demande ton accord. Dans la page « Accès aux notifications », active-le pour les applis de bureau et pour Echo-system." : aide ? "Sur ton téléphone, ouvre Echo-system et touche « Relier le PC en Bluetooth ». Accepte le même code sur les deux écrans."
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

// Un casque hors des bulles suit le son. Glissé dans la bulle d'un appareil, il y reste, d'où que sorte le son.
const ICI = { pc: "ce PC", tel: "ton téléphone" };
function montrerCasques(tous) {
  const l = tous.filter((c) => c.ajoute && c.ou), seul = l.length === 1 && l[0], manque = l.find((c) => c.manque && !c.passe && c.fixe !== c.ou);
  const sur = (ou) => l.filter((c) => c.ou === ou && !c.passe).length;
  dire(manque ? `${manque.nom} : appaire-le aussi avec ${ICI[manque.manque]}, dans ses réglages Bluetooth.`
    : seul?.passe ? `${seul.nom} arrive sur ${ICI[seul.ou]}…`
    : seul?.fixe && seul.ou === seul.fixe ? `${seul.nom} reste sur ${ICI[seul.fixe]}. Glisse-le hors de la bulle pour qu'il suive le son.`
    : seul?.fixe && ICI[seul.ou] ? `${seul.nom} n'est pas venu sur ${ICI[seul.fixe]}. Glisse-le encore dans sa bulle pour réessayer.`
    : seul ? `${seul.nom} : ` + { pc: "le son sort de ce PC. Clique dessus pour le passer au téléphone, ou glisse-le dans une bulle pour qu'il y reste.", tel: "le son sort du téléphone. Clique dessus pour l'avoir ici, ou glisse-le dans une bulle pour qu'il y reste.", deux: "connecté aux deux appareils." }[seul.ou]
    : l.some((c) => c.muet) ? `Windows ne sait jouer que dans un casque à la fois sur ce PC : ${l.find((c) => c.muet).nom} reste muet.`
    : sur("pc") > 1 ? `Le son de ce PC sort de ${sur("pc")} casques à la fois.`
    : sur("tel") > 1 ? "Ce PC sait jouer dans plusieurs casques à la fois. Un téléphone, le plus souvent, dans un seul."
    : l.length ? "Autour des bulles, les casques suivent le son. Glisse-en un dans une bulle pour qu'il reste sur cet appareil." : "");
  poserCasques(l, demander, choisir);
  lister(tous);
}
function dire(texte) {
  if ($("#ou-casque").textContent === texte) return;
  $("#ou-casque").textContent = texte;
  if (texte) venir($("#ou-casque"), { translate: "0 60vh" }, DOUX);
}
const demander = (adresse, faire) => api("casque", { adresse, faire }).catch((x) => {
  montrerCasques(precedent.casques); // il reprend sa vraie place
  dire(x.message);
});
// Le clic droit fait la même chose sans avoir à glisser.
const choisir = (ev, c) => menu(ev, c.nom, [
  c.fixe !== "pc" && ["Ordinateur", "Garder sur ce PC", () => demander(c.adresse, "fixer-pc")],
  c.fixe !== "tel" && ["Telephone", "Garder sur le téléphone", () => demander(c.adresse, "fixer-tel")],
  c.fixe && ["Ecouteurs", "Suivre le son", () => demander(c.adresse, "liberer")],
  ["Croix", "Retirer de l'écosystème", () => demander(c.adresse, "retirer"), true],
], c.fixe ? `Reste sur ${ICI[c.fixe]}.` : "Suit le son.");

// La fiche des périphériques : tous les casques que l'un des deux appareils connaît.
function lister(tous) {
  $("#aucun").hidden = tous.length > 0;
  synchroniser($("#connus"), tous.map((c) => ({ ...c, k: c.adresse })), () => {
    const b = el("button", { type: "button", className: "touche connu" }, icone("Ecouteurs"), el("span", {}, el("strong"), el("small", { className: "discret" })), el("i", {}, icone("Plus")));
    b.onclick = () => demander(b.c.adresse, b.c.ajoute ? "retirer" : "ajouter");
    return b;
  }, (b, c) => {
    b.c = c;
    b.ariaPressed = c.ajoute;
    b.querySelector("strong").textContent = c.nom;
    b.querySelector("small").textContent = c.passe ? `Arrive sur ${ICI[c.ou]}…` : c.ou === "deux" ? "Connecté aux deux appareils" : c.ou ? `Connecté à ${ICI[c.ou]}` : c.ajoute ? "Pas connecté, sa bulle viendra avec lui" : "Pas connecté";
    b.querySelector("i use").setAttribute("href", "icones.svg#" + (c.ajoute ? "Valider" : "Plus"));
  });
}
for (const [b, oui] of [["#notifs", true], ["#bannieres", false]]) $(b).onclick = () => api("notifs", oui).catch((x) => dire(x.message));
$("#appairer").onclick = () => api("bluetooth").catch((x) => ($("#aucun").textContent = x.message));
// Windows ne se laisse trouver que quand sa page Bluetooth est ouverte.
let aide = false;
$("#bluetooth").onclick = async () => {
  await api("bluetooth").catch(() => {});
  aide = true;
  afficher(precedent);
};
for (const b of document.querySelectorAll("[data-app]")) b.onclick = () => api("ouvrir", { app: b.dataset.app }).catch((e) => ($("#etat").textContent = e.message));
// Une fiche sort du bouton qu'on touche, et y retourne.
function fiche(e, bouton, suite = () => {}) {
  const enBouton = () => {
    const b = cadre(bouton), f = cadre(e);
    return { translate: `${b.x + b.width / 2 - f.x - f.width / 2}px ${b.y + b.height / 2 - f.y - f.height / 2}px`, scale: `${b.width / f.width} ${b.height / f.height}` };
  };
  bouton.onclick = () => {
    e.showModal();
    venir(e, enBouton(), REBOND);
  };
  e.oncancel = e.querySelector("form").onsubmit = async (ev) => {
    ev.preventDefault();
    await partir(e, enBouton(), SORTIE);
    e.close();
    suite(ev.submitter?.value);
  };
}
fiche($("#fiche"), $("#retirer"), (choix) => choix === "oui" && api("oublier"));
fiche($("#peripheriques"), $("#ajouter"));

ecouter("echo-system", { etat: afficher, recu: passerMessage, mains: (mains) => precedent && afficher({ ...precedent, mains }), casques: (casques) => precedent && afficher({ ...precedent, casques }) });
