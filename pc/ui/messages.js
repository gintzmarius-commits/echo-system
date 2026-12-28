import { $, el, api, ecouter, icone, image, pastille, synchroniser } from "./base.js";
import { VIF, DOUX, NET, REBOND, SORTIE, venir, partir, glisser, cadre, cascade, basculer, etirer } from "./mouvement.js";
import { DE_GAUCHE, SUR_PLACE, appeler, bandeau, chiffres, correspond, dateCourte, deplacerChoix, direEtat, estNumero, etroit, heure, joliNumero, memeNumero, minuit, moment, sansAccent, tel } from "./commun.js";
import { fermerContact, hote, ouvrirContact, ouvrirGroupe } from "./contact.js";
import { choixAllure, habiller } from "./allure.js";
import { film, ouvrirDocument, silence, son } from "./lecteur.js";
import { menu } from "./menu.js";
import { ouvrirPhoto } from "./photo.js";

let fils = [];
let contacts = null;
let actif = null; // { id, nums, nom } ; id = null pour une conversation pas encore créée
let msgs = new Map(); // clé -> message du téléphone
let locaux = []; // envois en cours ou ratés
let suite = false;
let charge = false;
let connecte = false;
const vus = new Map(); // les messages des conversations déjà lues, pour les rouvrir aussitôt
const brouillons = new Map(); // texte et pièces jointes pas encore envoyés, par conversation

// Mêmes natures que sur Android (Modeles.kt).
const nature = ({ type: t, nom = "" }) => (t.startsWith("image/") ? "Photo" : t.startsWith("video/") ? "Vidéo" : t.startsWith("audio/") || t === "application/ogg" ? "Message vocal" : t.includes("vcard") ? "Contact" : t.includes("pdf") ? "Document PDF"
  : (t.startsWith("text/") && !t.includes("calendar")) || /(json|xml)$/.test(t) || /\.(txt|csv|log|md|json|xml|ini)$/i.test(nom) ? "Texte" : "Fichier");

/* ---- La liste */

function ligne() {
  return el("li", {}, el("button", { className: "touche" },
    el("span", { className: "pastille", ariaHidden: "true" }),
    el("span", { className: "corps" }, el("span", { className: "nom" }), el("span", { className: "extrait" })),
    el("time"), el("i")));
}
let survol = 0;
function remplir(li, f, extrait, date, nonlu, clic) {
  const b = li.firstChild;
  b.className = "touche" + (nonlu ? " nonlu" : "");
  b.onclick = clic;
  b.oncontextmenu = (e) => options(f, e);
  b.onpointerenter = () => (survol = setTimeout(precharger, 50, f));
  b.onpointerleave = () => clearTimeout(survol);
  pastille(b.querySelector(".pastille"), f.nom, f.photo, f.nums.length > 1);
  b.querySelector(".nom").textContent = f.nom;
  b.querySelector(".extrait").textContent = f.app ? `${f.app} : ${extrait}` : extrait;
  b.querySelector("time").textContent = dateCourte(date);
  b.querySelector("i").ariaLabel = nonlu ? "non lu" : "";
}
function dessinerFils() {
  const q = $("#chercher").value.trim(), voulu = correspond(q);
  const liste = fils.filter(voulu);
  const ul = $("#fils");
  const premiere = !ul.children.length;
  const avant = premiere ? [] : [...ul.children].slice(0, 30).map((e) => [e, cadre(e)]);
  const neufs = synchroniser(ul, liste.map((f) => ({ k: f.id, f })), ligne, (li, { f }) => {
    remplir(li, f, f.extrait, f.date, f.nonlus > 0 && !(f.id === actif?.id && document.hasFocus()), () => ouvrir(f));
    li.firstChild.ariaCurrent = String(f.id === actif?.id);
  });
  if (premiere) cascade(neufs.slice(0, 12), DE_GAUCHE, 32);
  else {
    for (const [e, b] of avant) if (e.isConnected) glisser(e, b); // la conversation qui remonte pousse les autres
    if (!q) for (const e of neufs) venir(e, DE_GAUCHE);
  }
  if (!q) trouver([]);
  $("#rien").hidden = !q || liste.length > 0 || $("#trouves").children.length > 0;
  deplacerChoix();
}
/** Le clic droit sur une discussion. */
function options(f, e) {
  const seul = f.nums.length === 1 && !f.app && estNumero(f.nums[0]);
  menu(e, f.nom, [
    ["Bulle", "Ouvrir", () => void ouvrir(f)],
    seul && ["Appeler", "Appeler", () => void appeler(f.nums[0])],
    ["Personne", seul ? "Voir le contact" : "Voir les détails", () => { if (f.id !== actif?.id) ouvrir(f); voirContact(f); }],
    f.nonlus > 0 && ["Valider", "Marquer comme lu", () => { f.nonlus = 0; tel("lu", { fil: f.id }).catch(() => {}); dessinerFils(); }],
    ["Poubelle", "Supprimer", () => ({
      titre: "Supprimer cette discussion ?",
      texte: `Celle avec ${f.nom} revient si un nouveau message arrive.${f.app ? "" : " Les messages restent dans Google Messages."}`,
      lignes: [["Ordinateur", "Supprimer de ce PC", () => void supprimer(f, false), true], ["Telephone", "Supprimer aussi du téléphone", () => void supprimer(f, true), true], ["Croix", "Garder", () => {}]],
    }), true],
  ]);
}
async function supprimer(f, partout) {
  const li = $("#fils").connus?.get(f.id);
  const depart = partir(li, DE_GAUCHE, SORTIE, { fill: "forwards" });
  try {
    await Promise.all([depart, tel("effacer", { fil: f.id, partout })]);
  } catch (e) {
    li?.getAnimations().forEach((a) => a.cancel());
    return bandeau(e.message, 6000);
  }
  fils = fils.filter((x) => x.id !== f.id);
  vus.delete(f.id);
  brouillons.delete(f.id);
  if (actif?.id === f.id) { changer(null); brouillons.delete(f.id); }
  dessinerFils();
}
// Le téléphone cherche aussi dans le texte des messages.
let recherche = 0;
function trouver(l, q) {
  $("#dans").hidden = !l.length;
  synchroniser($("#trouves"), l.map((m) => ({ k: m.cle, m })), ligne, (li, { m }) => {
    const f = fils.find((f) => f.id === m.fil);
    const i = sansAccent(m.texte).indexOf(q);
    remplir(li, f, i > 26 ? "…" + m.texte.slice(m.texte.lastIndexOf(" ", i - 12) + 1) : m.texte, m.date, false, () => ouvrir(f));
  });
}
$("#chercher").oninput = () => {
  dessinerFils();
  const q = $("#chercher").value.trim(), n = ++recherche;
  if (q.length < 2) return;
  setTimeout(async () => {
    if (n !== recherche) return;
    const l = await tel("chercher", { q }).catch(() => []);
    if (n !== recherche) return;
    trouver(l.filter((m) => fils.some((f) => f.id === m.fil)), sansAccent(q));
    $("#rien").hidden = $("#fils").children.length > 0 || l.length > 0;
  }, 150);
};
$("#chercher").onkeydown = (e) => { if (e.key === "Escape") { e.target.value = ""; e.target.oninput(); } };

async function chargerFils() {
  fils = await tel("fils");
  if (actif?.id === null && actif.nums.length) {
    // le premier message vient de créer la conversation
    const f = fils.find((f) => f.nums.length === 1 && !f.app && memeNumero(f.nums[0], actif.nums[0]));
    if (f) actif = { ...f };
  }
  const f = fils.find((f) => f.id === actif?.id);
  if (f && (f.nom !== actif.nom || f.couleur !== actif.couleur || f.fond !== actif.fond)) { Object.assign(actif, f); montrerPanneau(); }
  marquerVu();
  dessinerFils();
}
// Lire ici vaut lecture sur le téléphone : sa notification disparaît.
function marquerVu() {
  const f = fils.find((f) => f.id === actif?.id);
  if (!f?.nonlus || !document.hasFocus()) return;
  f.nonlus = 0;
  tel("lu", { fil: f.id }).catch(() => {});
}

/* ---- La conversation */

const EN_BAS = { translate: "0 130px" }, EN_HAUT = { translate: "0 -90px" };
// sens : 1 si la conversation qu'on ouvre est plus bas dans la liste, -1 si elle est plus haut, 0 dans une fenêtre étroite, où la page arrive toute prête.
function montrerPanneau(sens) {
  const nouveau = actif?.id === null && !actif.nums.length, nomme = !!actif && !nouveau;
  const prete = etroit.matches && !document.body.classList.contains("ouvert");
  const montrer = (e, la, ...reste) => (prete ? Object.assign(e, { hidden: !la, voulu: la }) : basculer(e, la, ...reste));
  document.body.classList.toggle("ouvert", !!actif);
  montrer($("#destinataire"), nouveau, EN_HAUT, REBOND);
  if (!nouveau) synchroniser($("#propositions"), []);
  if (nomme) nommer(sens);
  montrer($("#entete"), nomme, EN_HAUT, REBOND);
  montrer($("#appeler"), nomme && actif.nums.length === 1 && !actif.app && estNumero(actif.nums[0]), { translate: "80px 0" }, REBOND);
  $("#joindre").hidden = !!actif?.app;
  habiller(actif, sens);
  if (!actif) return void [$("#ecrire"), $("#lecture-seule")].forEach((e) => montrer(e, false, EN_BAS));
  const muet = !nouveau && !actif.rep && !actif.nums.some(estNumero);
  montrer($("#ecrire"), !muet, EN_BAS);
  if (muet) $("#lecture-seule").textContent = "Cet expéditeur n'accepte pas de réponse.";
  montrer($("#lecture-seule"), muet, EN_BAS);
  $("#texte").placeholder = actif.app ? `Répondre sur ${actif.app}` : actif.nums.length > 1 ? "Message au groupe" : "Message";
}
// Le verre du haut reste en place : son contenu roule vers le nouveau nom, et il s'ajuste à sa longueur.
function nommer(sens) {
  const h = $("#entete"), place = [$("#entete-pastille"), $("#titre")], roule = sens && !h.hidden, avant = h.offsetWidth;
  const ancien = roule && el("span", { className: "partant" }, ...place.map((e) => e.cloneNode(true)));
  h.querySelector(".partant")?.remove();
  $("#titre").textContent = actif.nom;
  pastille($("#entete-pastille"), actif.nom, actif.photo, actif.nums.length > 1);
  if (!roule) return;
  h.append(ancien);
  partir(ancien, { translate: `0 ${-48 * sens}px` }, NET, { fill: "forwards" }).then(() => ancien.remove());
  for (const e of place) venir(e, { translate: `0 ${48 * sens}px` }, NET);
  venir(h, { width: avant + "px" }, NET);
}
// Changer de conversation : la sélection, le nom et les messages glissent ensemble, d'un seul mouvement, dans l'ordre de la liste.
let arrivee = 1;
const rang = (c) => fils.findIndex((f) => f.id === c?.id);
function changer(cible) {
  garderBrouillon();
  fermerContact();
  silence();
  arrivee = etroit.matches ? 0 : rang(cible) < rang(actif) ? -1 : 1;
  actif = cible;
  const connue = vus.get(cible?.id);
  msgs = new Map(connue?.msgs);
  locaux = [];
  suite = connue?.suite ?? false;
  vueDe.clear();
  const zone = $("main"), vieux = $("#fil"), m = cadre(zone), b = cadre(vieux);
  const neuf = el("div", { id: "fil", className: "fil" });
  vieux.replaceWith(neuf);
  if (vieux.children.length && !etroit.matches) {
    vieux.id = "";
    vieux.style.cssText = `left:${b.x - m.x}px;top:${b.y - m.y}px;width:${b.width}px`;
    // elle s'en va avec ses propres couleurs
    const st = getComputedStyle(zone), sortie = el("div", { className: "sortie " + zone.className }, vieux);
    for (const v of ["--accent", "--lien", "--carte"]) sortie.style.setProperty(v, st.getPropertyValue(v));
    sortie.style.colorScheme = st.colorScheme;
    $("#conversation").before(sortie);
    partir(vieux, { translate: `0 ${-arrivee * m.height}px` }, NET, { fill: "forwards" }).then(() => sortie.remove());
  }
  const d = brouillons.get(cible?.id ?? "nouveau");
  $("#texte").value = d?.texte ?? "";
  joints = d?.joints ?? [];
  dessinerJoints();
  montrerPanneau(arrivee);
  ajusterTexte(); // après l'affichage, sinon sa hauteur vaut zéro
  if (msgs.size) dessiner(true);
}
function garderBrouillon() {
  if (actif) brouillons.set(actif.id ?? "nouveau", { texte: $("#texte").value, joints });
}
async function ouvrir(f) {
  if (f.id === actif?.id) return $("#texte").focus(SUR_PLACE);
  changer({ ...f });
  marquerVu();
  dessinerFils();
  $("#texte").focus(SUR_PLACE);
  await charger(true);
}
// La conversation se lit dès que la souris s'arrête sur sa ligne : elle est prête au clic.
async function precharger(f) {
  if (vus.has(f.id) || !connecte) return;
  const r = await tel("messages", { fil: f.id, avant: 0 }).catch(() => null);
  if (r && !vus.has(f.id)) retenir(f.id, new Map(r.liste.map((m) => [m.cle, m])), r.suite);
}
function retenir(id, msgs, suite) {
  vus.delete(id);
  vus.set(id, { msgs, suite });
  if (vus.size > 20) vus.delete(vus.keys().next().value);
}
$("#retour").onclick = () => {
  garderBrouillon();
  fermerContact();
  silence();
  actif = null;
  document.body.classList.remove("ouvert"); // la page s'en va telle quelle, puis se vide
  dessinerFils();
  setTimeout(() => actif || montrerPanneau(), NET.duration);
};

// Recharge les derniers messages, ou la page d'avant si plusAncien.
async function charger(auBout, plusAncien = false) {
  const cible = actif;
  if (!cible?.id) return;
  const avant = plusAncien ? Math.min(...[...msgs.values()].map((m) => m.date)) : 0;
  try {
    const r = await tel("messages", { fil: cible.id, avant });
    if (cible.id !== actif?.id) return;
    if (!plusAncien && msgs.size && r.suite && !r.liste.some((m) => msgs.has(m.cle))) msgs = new Map(); // trop de nouveautés : on repart du présent
    const taille = msgs.size;
    for (const m of r.liste) msgs.set(m.cle, m);
    if (plusAncien || taille === 0) suite = r.suite && msgs.size > taille;
    if (!plusAncien) {
      // un message supprimé sur le téléphone disparaît aussi ici
      const debut = r.liste.length ? Math.min(...r.liste.map((m) => m.date)) : 0;
      const cles = new Set(r.liste.map((m) => m.cle));
      for (const [k, m] of msgs) if (m.date > debut && !cles.has(k)) msgs.delete(k);
    }
    // un envoi local s'efface quand le téléphone l'a rangé
    locaux = locaux.filter((l) => {
      const m = l.etat !== "attente" && r.liste.find((m) => m.sens !== "recu" && m.texte === l.texte && m.pieces.length === l.pieces.length && !l.avant.has(m.cle));
      if (m) {
        vueDe.set(m.cle, "l" + l.no); // même bulle à l'écran, elle ne réapparaît pas
        for (const x of locaux) x.avant.add(m.cle);
      }
      return !m;
    });
    if (!plusAncien) retenir(cible.id, new Map(msgs), suite);
    dessiner(auBout);
  } catch (e) {
    if (cible.id === actif?.id && !msgs.size) $("#fil").replaceChildren(el("p", { className: "heure", textContent: e.message }));
  }
}

const vueDe = new Map();
let enBas = true;
// Fenêtre redimensionnée, zone de texte qui grandit : le dernier message reste visible.
new ResizeObserver(() => enBas && ($("#conversation").scrollTop = $("#conversation").scrollHeight)).observe($("#conversation"));
new ResizeObserver(() => { $("#conversation").style.paddingBottom = Math.max(50, $("#ecrire").offsetHeight) + 28 + "px"; if (enBas) $("#conversation").scrollTop = $("#conversation").scrollHeight; }).observe($("#ecrire"));

function dessiner(auBout) {
  const c = $("#conversation");
  const fil = $("#fil");
  const colle = auBout || c.scrollHeight - c.scrollTop - c.clientHeight < 80;
  const distance = c.scrollHeight - c.scrollTop;
  if (!fil.connus) fil.replaceChildren(); // efface un message d'erreur
  const premiere = !fil.children.length;
  const ancre = [...fil.querySelectorAll(".message")].at(-1);
  const avant = cadre(ancre)?.y;

  const tout = [...msgs.values()].sort((a, b) => a.date - b.date || (a.cle < b.cle ? -1 : 1)).map((m) => ({ ...m, k: vueDe.get(m.cle) ?? m.cle }));
  for (const l of locaux) tout.push({ ...l, k: "l" + l.no, sens: l.etat === "rate" ? "echec" : "encours" });
  const n = [];
  tout.forEach((m, i) => {
    const pause = (a, b) => !a || b.date - a.date > 27e5 || minuit(a.date) !== minuit(b.date);
    const proche = (a, b) => a && b && (a.sens === "recu") === (b.sens === "recu") && a.de === b.de && Math.abs(a.date - b.date) < 18e4 && !pause(a, b);
    const debut = !proche(tout[i - 1], m);
    if (pause(tout[i - 1], m)) n.push({ k: "h" + m.k, classe: "heure", texte: moment(m.date) });
    if (debut && m.de) n.push({ k: "d" + m.k, classe: "de", texte: m.de });
    n.push({ k: m.k, m, classe: ["message", m.sens === "recu" ? "recu" : "moi", debut && "debut", !proche(m, tout[i + 1]) && "fin", !m.pieces.length && /^(\p{Extended_Pictographic}|\p{Emoji_Component}|\s){1,12}$/u.test(m.texte) && !/\d/.test(m.texte) && "gros"].filter(Boolean).join(" ") });
    if (m.sens === "echec") n.push({ k: "e" + m.k, classe: "etat echec", rate: m });
    else if (i === tout.length - 1 && m.sens !== "recu") n.push({ k: "etat", classe: "etat", texte: m.sens === "encours" ? "Envoi…" : "Envoyé" });
  });

  const neufs = synchroniser(fil, n, ({ m }) => (m ? message(m) : el("div")), (e, o) => {
    e.className = o.classe;
    if (o.rate) {
      e.replaceChildren((o.rate.erreur ?? "Non envoyé.") + " ", el("button", { textContent: "Renvoyer", onclick: () => renvoyer(o.rate) }));
    } else if (!o.m && e.textContent !== o.texte) {
      if (e.textContent) venir(e, { scale: "0" }, VIF);
      e.textContent = o.texte;
    }
  });
  c.scrollTop = colle ? c.scrollHeight : c.scrollHeight - distance;
  enBas = colle;

  if (premiere) return void (arrivee && venir(fil, { translate: `0 ${arrivee * c.clientHeight}px` }, NET));
  if (!colle || !ancre) return;
  // Le fil monte d'un bloc, la nouvelle bulle le rejoint avec son propre élan.
  const monte = avant - cadre(ancre).y;
  if (monte > 0) venir(fil, { translate: `0 ${monte}px` }, DOUX, { delay: neufs.some((e) => e.matches(".moi")) ? ELAN : 0 });
  for (const e of neufs) {
    if (e.matches(".moi")) decoller(e);
    else if (e.matches(".recu")) venir(e, { scale: "0" }, REBOND, { delay: 30 });
    else venir(e, { scale: "0" }, REBOND, { delay: 200 });
  }
}
const ELAN = 70; // elle file d'abord sur le côté, puis monte
// La bulle envoyée sort du champ de texte, passe sous le verre et file à sa place en courbe.
function decoller(e) {
  const b = cadre(e), champ = cadre($("#champ"));
  venir(e, { transform: `translateY(${champ.y + (champ.height - b.height) / 2 - b.y}px)` }, DOUX, { delay: ELAN });
  venir(e, { translate: `${champ.x + 6 - b.x}px 0` }, VIF);
  etirer($("#champ"), "1.014 .86"); // le champ se tasse sous l'élan
}

const LIENS = /https?:\/\/[^\s<>"]+|www\.[^\s<>"]+\.[^\s<>"]+|[\w.+-]+@[\w-]+\.[\w.-]+/g;
function avecLiens(t) {
  const n = [];
  let i = 0;
  for (const x of t.matchAll(LIENS)) {
    const v = x[0].replace(/[.,)!?;:]+$/, "");
    n.push(t.slice(i, x.index), el("a", { href: v.startsWith("http") ? v : v.includes("@") ? "mailto:" + v : "https://" + v, target: "_blank", rel: "noreferrer", textContent: v }));
    i = x.index + v.length;
  }
  return [...n, t.slice(i)];
}
function message(m) {
  const e = el("div", { title: heure.format(m.date) });
  for (const p of m.pieces) {
    const n = nature(p);
    e.append(n === "Photo" ? photo(p) : n === "Vidéo" ? film(p, taille(p), () => fichier(p)) : n === "Message vocal" ? son(p, () => fichier(p)) : fichier(p));
  }
  if (m.texte) e.append(el("div", { className: "bulle" }, ...avecLiens(m.texte)));
  return e;
}
// La place d'une photo ou d'une vidéo est réservée d'avance : rien ne saute quand elle arrive.
function taille(p) {
  const [l, h] = p.l && p.h ? [p.l, p.h] : [240, 240], k = Math.min(300 / l, 360 / h);
  return `width:${Math.max(120, l * k)}px;height:${Math.max(90, h * k)}px`;
}
function photo(p) {
  const img = el("img", { src: p.url ?? image(p.id), alt: "Photo", loading: "lazy", draggable: false });
  const b = el("button", { className: "image touche", style: taille(p), onclick: () => img.naturalWidth && ouvrirPhoto(img, p.nom || "photo.jpg") }, img);
  img.onerror = () => b.replaceWith(fichier(p));
  return b;
}
function fichier(p) {
  const n = nature(p), nom = p.nom || n, lisible = !p.url && (n === "Document PDF" || n === "Texte");
  const e = el("a", { className: "fichier touche", href: p.url ?? `/api/piece/${encodeURIComponent(p.id)}?nom=${encodeURIComponent(nom)}`, download: nom, title: lisible ? "Ouvrir" : "Enregistrer" },
    icone({ Vidéo: "Reprendre", "Message vocal": "Micro", Contact: "Personne", Texte: "Texte" }[n] ?? "Fichier"), el("span", {}, el("strong", { textContent: n }), p.nom && el("span", { className: "discret", textContent: p.nom })));
  if (lisible) e.onclick = (ev) => { ev.preventDefault(); ouvrirDocument(p, e, e); };
  return e;
}

/* ---- Écrire */

let joints = [];
function dessinerJoints() {
  const neufs = synchroniser($("#joints"), joints.map((j) => ({ k: j.no, j })), ({ j }) =>
    el("li", {}, j.type.startsWith("image/") ? el("img", { src: j.url, alt: j.nom }) : icone("Fichier"), el("span", { textContent: j.nom }),
      el("button", { type: "button", ariaLabel: "Retirer " + j.nom, onclick: () => { joints = joints.filter((x) => x !== j); dessinerJoints(); } }, icone("Croix"))), () => {});
  for (const e of neufs) venir(e, { translate: "0 110%" }, REBOND); // elles montent de derrière le champ
  ajusterTexte();
}
const LIMITE = 20e6;
async function joindre(liste) {
  if (!actif || actif.app) return;
  for (const f of liste) {
    if (joints.reduce((n, j) => n + j.taille, f.size) > LIMITE) { bandeau("Trop lourd : 20 Mo au plus par message.", 5000); break; }
    const j = { no: ++numero, nom: f.name || "photo.png", type: f.type || "application/octet-stream", taille: f.size, url: URL.createObjectURL(f), l: 0, h: 0 };
    j.b = await new Promise((oui) => { const r = new FileReader(); r.onload = () => oui(r.result.slice(r.result.indexOf(",") + 1)); r.readAsDataURL(f); });
    if (j.type.startsWith("image/")) await createImageBitmap(f).then((i) => { j.l = i.width; j.h = i.height; i.close(); }).catch(() => {});
    joints.push(j);
  }
  dessinerJoints();
  $("#texte").focus(SUR_PLACE);
}
$("#joindre").onclick = () => $("#fichiers").click();
$("#fichiers").onchange = (e) => { joindre([...e.target.files]); e.target.value = ""; };
$("#texte").onpaste = (e) => { const l = [...e.clipboardData.files]; if (l.length) { e.preventDefault(); joindre(l); } };
let survols = 0;
const depot = (n) => { survols = n; $("main").classList.toggle("depot", n > 0 && !!actif && !actif.app); };
addEventListener("dragenter", (e) => e.dataTransfer.types.includes("Files") && depot(survols + 1));
addEventListener("dragleave", (e) => e.dataTransfer.types.includes("Files") && depot(survols - 1));
addEventListener("dragover", (e) => e.preventDefault());
addEventListener("drop", (e) => { e.preventDefault(); depot(0); joindre([...e.dataTransfer.files]); });

let numero = 0;
async function envoyer(texte, pieces) {
  const cible = actif;
  const l = { no: ++numero, texte, pieces, de: "", date: Date.now(), etat: "attente", avant: new Set(msgs.keys()) };
  locaux.push(l);
  dessiner(true);
  try {
    await tel("envoyer", { a: cible.nums, texte, fil: cible.id ?? 0, pieces: pieces.map(({ nom, type, b }) => ({ nom, type, b })) });
    l.etat = "envoye";
  } catch (e) {
    l.etat = "rate";
    l.erreur = e.message;
  }
  await chargerFils().catch(() => {});
  if (actif?.id === cible.id || actif === cible || (cible.id === null && memeNumero(actif?.nums[0] ?? "", cible.nums[0]))) {
    if (actif.id) await charger(true);
    dessiner(true);
  }
}
function renvoyer(m) {
  locaux = locaux.filter((l) => !m.no || l.no !== m.no);
  // les pièces d'un message déjà rangé dans le téléphone y sont restées
  if (m.pieces.some((p) => !p.b)) return bandeau("Renvoie-le depuis le téléphone, sa pièce jointe est là-bas.", 5000);
  envoyer(m.texte, m.pieces);
}
$("#ecrire").onsubmit = (e) => {
  e.preventDefault();
  const texte = $("#texte").value.trim();
  if (!texte && !joints.length) return;
  if (!actif.nums.length) {
    const v = $("#a").value.trim();
    if (!estNumero(v)) return $("#a").focus(SUR_PLACE);
    choisir({ nom: joliNumero(v), num: v });
  }
  const pieces = joints;
  joints = [];
  $("#texte").value = "";
  brouillons.delete(actif.id ?? "nouveau");
  dessinerJoints();
  envoyer(texte, pieces);
};
function ajusterTexte() {
  const t = $("#texte");
  t.style.height = "auto";
  t.style.height = t.scrollHeight + "px";
  $("#ecrire").classList.toggle("pret", !!t.value.trim() || joints.length > 0);
}
$("#texte").oninput = ajusterTexte;
$("#texte").onkeydown = (e) => {
  if (e.key === "Enter" && !e.shiftKey && !e.isComposing) { e.preventDefault(); $("#ecrire").requestSubmit(); }
};

/* ---- Contact et appel */

$("#appeler").onclick = () => appeler(actif.nums[0]);
const voirContact = (f) => void (f.nums.length === 1 && !f.app ? ouvrirContact({ num: f.nums[0], nom: f.nom, photo: f.photo }) : ouvrirGroupe(f));
$("#entete").onclick = () => voirContact(actif);
hote.ecrire = (num, nom) => { fermerContact(); ecrireA(num, nom); };
hote.allure = () => actif?.id && choixAllure(actif);

/* ---- Nouveau message */

async function nouveau() {
  if (actif?.id === null && !actif.nums.length) return $("#a").focus(SUR_PLACE);
  changer({ id: null, nums: [], nom: "" });
  dessinerFils();
  $("#a").value = "";
  choix = 0;
  proposer();
  $("#a").focus(SUR_PLACE);
  contacts ??= await tel("contacts").catch(() => null);
  proposer();
}
$("#nouveau").onclick = nouveau;
/** Écrire à ce numéro : la conversation existante, ou une nouvelle. */
function ecrireA(num, nom) {
  const p = contacts?.find((p) => p.nums.some((n) => memeNumero(n, num)));
  choisir({ nom: nom ?? p?.nom ?? joliNumero(num), photo: p?.photo, num });
}

let choix = 0;
function propositions() {
  const v = $("#a").value.trim();
  const l = (contacts ?? []).flatMap((p) => p.nums.map((num) => ({ nom: p.nom, photo: p.photo, num, nums: [num] }))).filter(correspond(v)).slice(0, 40);
  if (estNumero(v) && !l.some((p) => memeNumero(p.num, v))) l.unshift({ nom: joliNumero(v), num: v });
  return l;
}
function proposer() {
  if (actif?.nums.length) return;
  const l = propositions();
  choix = Math.min(choix, Math.max(0, l.length - 1));
  $("#a").ariaExpanded = String(l.length > 0);
  const neufs = synchroniser($("#propositions"), l.map((c, i) => ({ k: c.nom + c.num, c, i })),
    ({ c }) => el("li", { role: "option", onpointerdown: (e) => e.preventDefault(), onclick: () => choisir(c) },
      pastille(el("span", { className: "pastille" }), c.nom, c.photo), el("span", { textContent: c.nom }), el("span", { className: "discret", textContent: joliNumero(c.num) === c.nom ? "" : joliNumero(c.num) })),
    (li, { i }) => (li.ariaSelected = String(i === choix)));
  cascade(neufs.slice(0, 12), DE_GAUCHE, 26);
  $("#propositions [aria-selected=true]")?.scrollIntoView({ block: "nearest" });
}
function choisir(c) {
  const texte = $("#texte").value, pieces = joints; // ce qui est déjà écrit suit le destinataire
  const deja = actif?.id === null && !actif.nums.length;
  const f = fils.find((f) => f.nums.length === 1 && !f.app && memeNumero(f.nums[0], c.num));
  if (deja) { $("#texte").value = ""; joints = []; }
  if (f) ouvrir(f);
  else { changer({ id: null, nums: [c.num], nom: c.nom, photo: c.photo }); dessinerFils(); }
  if (deja && (texte || pieces.length)) { $("#texte").value = texte; joints = pieces; dessinerJoints(); }
  $("#texte").focus(SUR_PLACE);
}
$("#a").oninput = () => { choix = 0; proposer(); };
$("#a").onkeydown = (e) => {
  const l = propositions();
  if (e.key === "ArrowDown" || e.key === "ArrowUp") {
    e.preventDefault();
    choix = (choix + (e.key === "ArrowDown" ? 1 : -1) + l.length) % (l.length || 1);
    proposer();
  } else if (e.key === "Enter" && l[choix]) {
    e.preventDefault();
    choisir(l[choix]);
  }
};
document.addEventListener("keydown", (e) => {
  if (e.ctrlKey && e.key === "n") { e.preventDefault(); nouveau(); }
  if (e.ctrlKey && e.key === "f") { e.preventDefault(); $("#chercher").select(); }
});
$("#conversation").onscroll = async () => {
  const c = $("#conversation");
  enBas = c.scrollHeight - c.scrollTop - c.clientHeight < 80;
  if (c.scrollTop < 400 && suite && !charge) {
    charge = true;
    await charger(false, true);
    charge = false;
  }
};

// Un lien s'ouvre dans le navigateur habituel, pas dans cette fenêtre.
addEventListener("click", (e) => {
  const a = e.target.closest?.("a[target=_blank], a[href^='mailto:']");
  if (a) { e.preventDefault(); api("naviguer", a.href).catch((x) => bandeau(x.message, 5000)); }
});

const lecture = () => {
  api("lecture", document.hasFocus()).catch(() => {});
  marquerVu(); // ne pas redessiner la liste ici : le clic qui a donné le focus serait perdu
};
addEventListener("focus", lecture);
addEventListener("blur", lecture);

/* ---- Arrivée des événements */

const demande = new URLSearchParams(location.search);
let aOuvrir = Number(demande.get("fil")) || null, aEcrire = demande.get("num");
async function ouvrirDemande() {
  const f = fils.find((f) => f.id === aOuvrir);
  if (f) { aOuvrir = null; ouvrir(f); }
  if (!aEcrire || !connecte) return;
  const num = aEcrire;
  aEcrire = null;
  contacts ??= await tel("contacts").catch(() => null);
  ecrireA(num);
}
async function toutCharger() {
  try {
    await chargerFils();
    ouvrirDemande();
    await charger(false);
    if (!fils.length) $("#vide").textContent = "Aucun message sur ce téléphone pour l'instant.";
  } catch (e) {
    bandeau(e.message, 6000);
  }
}
ecouter("messages", {
  etat(e) {
    connecte = e.connecte;
    $("#envoyer").disabled = !connecte;
    direEtat(e);
    if (!e.relie) { fils = []; contacts = null; vus.clear(); changer(null); dessinerFils(); }
    if (connecte) { contacts = null; toutCharger(); }
    lecture();
  },
  change: toutCharger,
  ouvrir(id) { aOuvrir = id; ouvrirDemande(); },
  ecrire(num) { aEcrire = num; ouvrirDemande(); },
});
