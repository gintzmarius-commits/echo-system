import { $, el, api, ecouter, icone, image, pastille, synchroniser } from "./base.js";
import { VIF, DOUX, REBOND, SORTIE, venir, partir, glisser, cadre, cascade, basculer, etirer } from "./mouvement.js";
import { ouvrirContact, fermerContact } from "./contact.js";
import { ouvrirPhoto } from "./photo.js";
import { detacher } from "./liquide.js";
import { actif as verreVrai } from "./verre.js";

let fils = [];
let contacts = null;
let actif = null; // { id, nums, nom } ; id = null pour une conversation pas encore créée
let msgs = new Map(); // clé -> message du téléphone
let locaux = []; // envois en cours ou ratés
let suite = false;
let charge = false;
let connecte = false;
const brouillons = new Map(); // texte et pièces jointes pas encore envoyés, par conversation

export const tel = (m, p) => api("tel/" + m, p);
const heure = new Intl.DateTimeFormat("fr", { hour: "2-digit", minute: "2-digit" });
const jourSemaine = new Intl.DateTimeFormat("fr", { weekday: "long" });
const jourMois = new Intl.DateTimeFormat("fr", { day: "numeric", month: "short" });
const jourAn = new Intl.DateTimeFormat("fr", { day: "numeric", month: "short", year: "numeric" });
const etroit = matchMedia("(max-width: 720px)");
const minuit = (d) => new Date(d).setHours(0, 0, 0, 0);
const sansAccent = (s) => s.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
const chiffres = (s) => s.replace(/\D/g, "");
const SUR_PLACE = { preventScroll: true }; // ce qui arrive en glissant est encore hors de l'écran : ne pas faire défiler la page vers lui
const estNumero = (s) => /^\+?[\d\s().-]{3,}$/.test(s);
export const joliNumero = (n) => {
  const d = n.replace(/[^\d+]/g, "").replace(/^\+33/, "0");
  return /^0\d{9}$/.test(d) ? d.match(/../g).join(" ") : n;
};
// +33 6 12… et 06 12… sont le même numéro
const memeNumero = (a, b) => {
  const [x, y] = [chiffres(a), chiffres(b)];
  return x === y ? x !== "" || a === b : x.length >= 9 && y.length >= 9 && x.slice(-9) === y.slice(-9);
};
const nature = (t) => (t.startsWith("image/") ? "Photo" : t.startsWith("video/") ? "Vidéo" : t.startsWith("audio/") ? "Message vocal" : t.includes("vcard") ? "Contact" : t.includes("pdf") ? "Document PDF" : "Fichier");

function jour(d) {
  const n = Math.round((minuit(Date.now()) - minuit(d)) / 864e5);
  if (n <= 0) return "";
  if (n === 1) return "Hier";
  if (n < 7) return jourSemaine.format(d);
  return (new Date(d).getFullYear() === new Date().getFullYear() ? jourMois : jourAn).format(d);
}
const dateCourte = (d) => { const j = jour(d); return !j ? heure.format(d) : /^\p{L}+$/u.test(j) && j !== "Hier" ? j.slice(0, 3) + "." : j; };
const moment = (d) => { const j = jour(d) || "Aujourd'hui"; return `${j[0].toUpperCase()}${j.slice(1)} ${heure.format(d)}`; };

/* ---- La liste */

function ligne() {
  return el("li", {}, el("button", { className: "touche" },
    el("span", { className: "pastille", ariaHidden: "true" }),
    el("span", { className: "corps" }, el("span", { className: "nom" }), el("span", { className: "extrait" })),
    el("time"), el("i")));
}
function remplir(li, f, extrait, date, nonlu, clic) {
  const b = li.firstChild;
  b.className = "touche" + (nonlu ? " nonlu" : "");
  b.onclick = clic;
  pastille(b.querySelector(".pastille"), f.nom, f.photo, f.nums.length > 1);
  b.querySelector(".nom").textContent = f.nom;
  b.querySelector(".extrait").textContent = f.app ? `${f.app} : ${extrait}` : extrait;
  b.querySelector("time").textContent = dateCourte(date);
  b.querySelector("i").ariaLabel = nonlu ? "non lu" : "";
}
const DE_GAUCHE = { translate: "-115% 0" };
function dessinerFils() {
  const q = sansAccent($("#chercher").value.trim());
  const c = chiffres(q).replace(/^0+/, "");
  const liste = fils.filter((f) => !q || (" " + sansAccent(f.nom)).includes(" " + q) || (c.length > 2 && f.nums.some((n) => chiffres(n).includes(c))));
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
// Une seule bulle suit la conversation choisie. Elle vient du bord de la liste, et y retourne quand rien n'est choisi.
const choisie = () => $("#fils [aria-current=true]")?.parentElement;
function deplacerChoix() {
  const c = $("#choisi"), li = choisie();
  if (enVol === "liste") return; // elle suit déjà sa ligne
  if (!li) return void (c.hidden || partir(c, DE_GAUCHE, SORTIE).then(() => (c.hidden = !choisie())));
  const nouvelle = c.hidden;
  c.hidden = false;
  const avant = cadre(c);
  c.style.height = li.offsetHeight + "px";
  c.style.transform = `translateY(${$("#fils").offsetTop + li.offsetTop}px)`;
  if (nouvelle) return void venir(c, DE_GAUCHE);
  if (Math.abs(avant.y - cadre(c).y) < 1) return;
  glisser(c, avant, DOUX);
  c.animate([{ scale: "1 1" }, { scale: ".97 1.14", offset: 0.22 }, { scale: "1 1" }], { duration: DOUX.duration * 0.7, easing: "ease-out" });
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
  if (f && f.nom !== actif.nom) { actif = { ...f }; montrerPanneau(); }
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

const EN_BAS = { translate: "0 130px" };
function montrerPanneau() {
  const nouveau = actif?.id === null && !actif.nums.length;
  document.body.classList.toggle("ouvert", !!actif);
  $("#destinataire").hidden = !nouveau;
  if (!nouveau) synchroniser($("#propositions"), []);
  $("#entete").hidden = !actif || nouveau;
  const direct = !!actif && !nouveau && actif.nums.length === 1 && !actif.app && estNumero(actif.nums[0]);
  basculer($("#appeler"), direct, { translate: "80px 0" }, REBOND);
  $("#joindre").hidden = !!actif?.app;
  if (!actif) return void [$("#ecrire"), $("#lecture-seule")].forEach((e) => basculer(e, false, EN_BAS));
  const muet = !nouveau && !actif.rep && !actif.nums.some(estNumero);
  basculer($("#ecrire"), !muet, EN_BAS);
  if (muet) $("#lecture-seule").textContent = "Cet expéditeur n'accepte pas de réponse.";
  basculer($("#lecture-seule"), muet, EN_BAS);
  $("#titre").textContent = actif.nom;
  $("#texte").placeholder = actif.app ? `Répondre sur ${actif.app}` : actif.nums.length > 1 ? "Message au groupe" : "Message";
  pastille($("#entete-pastille"), actif.nom, actif.photo, actif.nums.length > 1);
  teinter(nouveau ? "" : $("#entete-pastille").style.cssText);
}
// Les courbes du fond sortent par leur coin et reviennent à la couleur du contact.
let teinte = "";
function teinter(couleurs) {
  if (couleurs === teinte) return;
  teinte = couleurs;
  for (const c of document.querySelectorAll(".courbe")) {
    const dehors = { translate: getComputedStyle(c).getPropertyValue("--dehors") };
    partir(c, dehors, SORTIE).then(() => {
      if (couleurs !== teinte) return;
      c.style.cssText = couleurs;
      venir(c, dehors);
    });
  }
}

// Les bulles partent et arrivent chacune par son bord.
const versBord = (e) => ({ translate: `${e.matches(".moi, .etat") ? "" : "-"}104vw 0` });
const visibles = (fil) => { const m = cadre($("main")); return [...fil.children].filter((e) => { const r = cadre(e); return r.bottom > m.y && r.y < m.bottom; }); };
function changer(cible) {
  garderBrouillon();
  fermerContact();
  actif = cible;
  msgs = new Map();
  locaux = [];
  suite = false;
  vueDe.clear();
  const vieux = $("#fil"), m = cadre($("main")), b = cadre(vieux);
  const neuf = el("div", { id: "fil", className: "fil" });
  vieux.replaceWith(neuf);
  if (vieux.children.length && !etroit.matches) {
    vieux.id = "";
    vieux.style.cssText = `left:${b.x - m.x}px;top:${b.y - m.y}px;width:${b.width}px`;
    const sortie = el("div", { className: "sortie" }, vieux);
    $("#conversation").before(sortie);
    Promise.all(visibles(vieux).map((e) => partir(e, versBord(e), SORTIE, { fill: "forwards" }))).then(() => sortie.remove());
  }
  const d = brouillons.get(cible?.id ?? "nouveau");
  $("#texte").value = d?.texte ?? "";
  joints = d?.joints ?? [];
  dessinerJoints();
  montrerPanneau();
  ajusterTexte(); // après l'affichage, sinon sa hauteur vaut zéro
}
function garderBrouillon() {
  if (actif) brouillons.set(actif.id ?? "nouveau", { texte: $("#texte").value, joints });
}
async function ouvrir(f) {
  if (f.id === actif?.id) return $("#texte").focus(SUR_PLACE);
  const photo = $("#fils").connus?.get(f.id)?.querySelector(".pastille");
  const depart = photo && cadre(photo), avant = liquide() && regarder();
  changer({ ...f });
  marquerVu();
  if (avant) enVol = "liste"; // la bulle attend le départ
  dessinerFils();
  if (avant) verser(avant);
  else envol(photo, depart, 1);
  $("#texte").focus(SUR_PLACE);
  await charger(true);
}
const liquide = () => verreVrai && !etroit.matches && !matchMedia("(prefers-reduced-motion: reduce)").matches;
let enVol = ""; // d'où part la goutte en ce moment : "liste" ou "crayon"
// Ce qu'on voit avant de changer de conversation : la bulle de la liste, et le verre du haut avec une copie de son contenu.
function regarder() {
  const c = $("#choisi"), m = cadre($("main")), haut = [$("#entete"), $("#destinataire")].find((e) => !e.hidden), t = cadre(haut);
  const avant = { choix: c.hidden ? null : cadre(c), haut: t };
  if (haut && !enVol) {
    const a = (avant.ancien = haut.cloneNode(true));
    a.className = "vol partant";
    a.inert = true;
    a.style.cssText = `left:${t.x - m.x}px;top:${t.y - m.y}px;width:${t.width}px;margin:0`;
    if (haut.control) a.control.value = haut.control.value;
  }
  return avant;
}
// Une goutte de verre se détache d'une pièce et devient `vers`, en haut, où elle rejoint celle qui y était.
// porter(o, x, y) place ce qu'elle transporte : x et y, son écart à sa place finale.
async function couler(nom, { haut, ancien }, vers, depart, porter) {
  enVol = nom;
  const but = cadre(vers), hauts = [$("#entete"), $("#destinataire")];
  for (const e of hauts) e.classList.toggle("vol", e === vers);
  if (ancien) $("main").append(ancien);
  let parti = false;
  const seul = await detacher({
    ...depart, nom, but, vieille: haut,
    suivre(o) {
      vers.style.visibility = o.libre ? "" : "hidden";
      porter(o, o.goutte.x - o.goutte.l / 2 - but.x, o.goutte.y - but.y - but.height / 2);
      if (!o.rompu || !ancien || parti) return;
      parti = true;
      Promise.all([...ancien.children].map((e) => partir(e, { translate: "0 -52px" }, { ...SORTIE, duration: 150 }, { fill: "forwards" }))).then(() => ancien.remove());
    },
  });
  if (!seul) return void ancien?.remove();
  enVol = "";
  vers.classList.remove("vol");
  vers.style.cssText = "";
  deplacerChoix();
}
// La bulle de la liste glisse sur la conversation choisie, s'étire et se coupe en deux : une moitié reste, l'autre file en en-tête.
async function verser(avant) {
  const c = $("#choisi"), photo = $("#entete-pastille"), titre = $("#titre");
  const li = choisie(), liste = $("#liste"), v = cadre(liste), r = li && cadre(li);
  const vue = r && r.bottom > v.y + 30 && r.y < v.bottom - 80, haut = li?.offsetHeight, large = li?.offsetWidth, bord = titre.offsetLeft + titre.offsetWidth;
  if (vue) { c.hidden = false; c.style.height = haut + "px"; }
  await couler(vue ? "liste" : "haut", avant, $("#entete"), {
    base: vue && (() => cadre(li)),
    de: avant.choix ?? (r && new DOMRect(r.x - r.width - 40, r.y, r.width, r.height)),
    rayon: 22,
    bout: (b) => ({ x: b.x - b.l / 2 + 36, y: b.y, l: 58, h: 58 }), // autour de la photo
  }, ({ base: b, plate, goutte: g }, x, y) => {
    if (b) {
      c.classList.toggle("vol", !plate);
      c.style.transform = `translate(${b.x - b.l / 2 - v.x - 10}px, ${b.y - b.h / 2 - v.y + liste.scrollTop}px) scale(${b.l / large}, ${b.h / haut})`;
    }
    photo.style.transform = `translate(${x + g.h / 2 - 24}px, ${y}px) scale(${1 + (g.h - 48) / 30})`;
    titre.style.transform = `translate(${x}px, ${y}px)`;
    titre.style.clipPath = `inset(-9px ${Math.max(0, bord - g.l + 12)}px -9px -9px)`;
  });
  if (!enVol) photo.style.transform = titre.style.cssText = "";
}
// La photo quitte sa ligne et s'ouvre en pastille de verre dans l'en-tête (sens 1), ou l'inverse (sens -1).
async function envol(ligne, place, sens) {
  const h = $("#entete"), e = cadre(h), p = cadre($("#entete-pastille"));
  if (!place?.width) return void venir(h, { translate: "0 -90px" }, REBOND);
  const zoom = place.width / p.width;
  const axe = (o, t) => place[o] + place[t] / 2 - (e[o] + e[t] / 2) - (p[o] + p[t] / 2 - e[o] - e[t] / 2) * zoom;
  const photo = {
    transform: `translate(${axe("x", "width")}px, ${axe("y", "height")}px) scale(${zoom})`,
    clipPath: `inset(${p.y - e.y}px ${e.right - p.right}px ${e.bottom - p.bottom}px ${p.x - e.x}px round 60px)`,
  };
  ligne.style.visibility = "hidden"; // une seule photo à l'écran
  if (sens > 0) {
    etirer(h, ".94 1.1");
    await venir(h, photo)?.finished.catch(() => {});
  } else await partir(h, photo, DOUX);
  ligne.style.visibility = "";
}
$("#retour").onclick = async () => {
  const photo = $("#fils").connus.get(actif.id)?.querySelector(".pastille"), h = $("#entete");
  garderBrouillon();
  fermerContact();
  actif = null;
  montrerPanneau();
  dessinerFils();
  if (!photo) return;
  h.hidden = false;
  await envol(photo, cadre(photo), -1);
  h.hidden = !actif;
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

  if (premiere) {
    // la plus récente d'abord, puis chacune un peu après sa voisine
    const vues = etroit.matches ? [] : visibles(fil).reverse();
    vues.forEach((e, i) => venir(e, e.matches(".heure") ? { scale: "0" } : versBord(e), DOUX, { delay: i * 22 }));
    return;
  }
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
  for (const p of m.pieces) e.append(p.type.startsWith("image/") ? photo(p) : fichier(p));
  if (m.texte) e.append(el("div", { className: "bulle" }, ...avecLiens(m.texte)));
  return e;
}
function photo(p) {
  // la place est réservée d'avance : rien ne saute quand la photo arrive
  const [l, h] = p.l && p.h ? [p.l, p.h] : [240, 240];
  const k = Math.min(300 / l, 360 / h);
  const src = p.url ?? image(p.id);
  const img = el("img", { src, alt: "Photo", loading: "lazy", draggable: false });
  const b = el("button", { className: "image touche", style: `width:${Math.max(120, l * k)}px;height:${Math.max(90, h * k)}px`, onclick: () => img.naturalWidth && ouvrirPhoto(img, p.nom || "photo.jpg") }, img);
  img.onerror = () => b.replaceWith(fichier(p));
  return b;
}
function fichier(p) {
  const ic = p.type.startsWith("video/") ? "Reprendre" : p.type.startsWith("audio/") ? "Micro" : p.type.includes("vcard") ? "Personne" : "Fichier";
  const nom = p.nom || nature(p.type);
  return el("a", { className: "fichier touche", href: p.url ?? `/api/piece/${encodeURIComponent(p.id)}?nom=${encodeURIComponent(nom)}`, download: nom, title: "Enregistrer" },
    icone(ic), el("span", {}, el("strong", { textContent: nature(p.type) }), p.nom && el("span", { className: "discret", textContent: p.nom })));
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

export async function appeler(num) {
  bandeau("Appel en cours de lancement…");
  await tel("appeler", { num }).then(() => bandeau(`Le téléphone appelle ${joliNumero(num)}`, 5000), (e) => bandeau(e.message, 6000));
}
$("#appeler").onclick = () => appeler(actif.nums[0]);
$("#entete").onclick = () => actif.nums.length === 1 && !actif.app && ouvrirContact(actif.nums[0], actif.nom, actif.photo);

/* ---- Nouveau message */

async function nouveau() {
  if (actif?.id === null && !actif.nums.length) return $("#a").focus(SUR_PLACE);
  const crayon = cadre($("#nouveau")), avant = liquide() && regarder();
  changer({ id: null, nums: [], nom: "" });
  if (avant) enVol = "crayon";
  dessinerFils();
  // une goutte se détache du crayon et devient le champ « À »
  const d = $("#destinataire"), b = cadre(d);
  if (avant) {
    couler("crayon", avant, d, { base: () => crayon, de: crayon, rayon: 25, bout: (g) => ({ x: g.x, y: g.y, l: g.l, h: g.h }), encre: "var(--accent)" }, ({ goutte: g }, x, y) => {
      d.style.transform = `translate(${x}px, ${y}px)`;
      d.style.clipPath = `inset(0 ${g.l < 70 ? b.width : Math.max(0, b.width - g.l)}px 0 0 round 25px)`; // elle s'écrit quand la goutte s'ouvre
    });
  } else venir(d, { translate: `${crayon.x - b.x}px ${crayon.y - b.y}px`, clipPath: `inset(0 ${b.width - crayon.width}px 0 0 round 25px)` });
  $("#a").value = "";
  choix = 0;
  proposer();
  $("#a").focus(SUR_PLACE);
  contacts ??= await tel("contacts").catch(() => null);
  proposer();
}
$("#nouveau").onclick = nouveau;
/** Écrire à ce numéro : la conversation existante, ou une nouvelle. */
export function ecrireA(num, nom) { choisir({ nom, num }); }

let choix = 0;
function propositions() {
  const v = $("#a").value.trim(), q = sansAccent(v), c = chiffres(v).replace(/^0+/, "");
  const l = (contacts ?? []).flatMap((p) => p.nums.map((num) => ({ nom: p.nom, photo: p.photo, num })))
    .filter((p) => !v || (" " + sansAccent(p.nom)).includes(" " + q) || (c.length > 2 && chiffres(p.num).includes(c))).slice(0, 40);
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
  else {
    const avant = liquide() && regarder();
    changer({ id: null, nums: [c.num], nom: c.nom, photo: c.photo });
    if (avant) verser(avant);
    else envol();
  }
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

let aOuvrir = Number(new URLSearchParams(location.search).get("fil")) || null;
function ouvrirDemande() {
  const f = fils.find((f) => f.id === aOuvrir);
  if (f) { aOuvrir = null; ouvrir(f); }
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
let minuterie = 0;
/** Une phrase au-dessus du champ de texte. duree : en ms, sinon elle reste. */
export function bandeau(t, duree = 0) {
  clearTimeout(minuterie);
  if (t) $("#bandeau").textContent = t;
  basculer($("#bandeau"), !!t, { translate: "0 180px" });
  if (t && duree) minuterie = setTimeout(() => bandeau(horsLigne), duree);
}
let horsLigne = "";
ecouter("messages", {
  etat(e) {
    connecte = e.connecte;
    $("#envoyer").disabled = !connecte;
    horsLigne = connecte ? "" : e.relie ? `${e.nom} n'est pas joignable. Même Wi-Fi que le PC ?` : "Relie un téléphone dans Echo-system.";
    bandeau(horsLigne);
    if (!e.relie) { fils = []; contacts = null; changer(null); dessinerFils(); }
    if (connecte) { contacts = null; toutCharger(); }
    lecture();
  },
  change: toutCharger,
  ouvrir(id) { aOuvrir = id; ouvrirDemande(); },
});
