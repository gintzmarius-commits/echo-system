import { $, TEINTES, api, ecouter, el, icone, synchroniser, teinteDe } from "./base.js";
import { bandeau, dateCourte, sansAccent } from "./commun.js";
import { DOUX, NET, REBOND, cadre, cascade, etirer, venir } from "./mouvement.js";

// La page du web est une autre fenêtre de Windows, posée sous la rangée des onglets (navigateur_windows.go). Rien de cette interface ne peut passer devant elle.
// Pour chercher ou choisir, la page descend donc comme un store, et découvre ce qui est déjà en place dessous : #store.
const moteur = window.chrome?.webview;
const ordre = (m, p = {}) => moteur?.postMessage({ m, ...p });
const nav = (m, p) => api("nav/" + m, p);
const dire = (e) => bandeau(e.message ?? e, 5000);

let onglets = []; // les vrais, tels que le moteur les décrit, et ceux de la dernière fois qui dorment encore (dort)
let ici = null, etat = { favoris: [], session: [], lointain: [], moteur: "" }, tel = { nom: "Téléphone", connecte: false };
const fermes = [], icones = new Map(); // pour Ctrl+Maj+T ; l'icône de chaque onglet
let aReveiller = null, prets = false;

const MOTEURS = { google: ["Google", "https://www.google.com/search?q="], qwant: ["Qwant", "https://www.qwant.com/?q="], duckduckgo: ["DuckDuckGo", "https://duckduckgo.com/?q="], bing: ["Bing", "https://www.bing.com/search?q="] };
const cherche = () => MOTEURS[etat.moteur] ?? MOTEURS.google;
const hote = (u) => { try { return new URL(u).host.replace(/^www\./, ""); } catch { return ""; } };
/** Les mots cherchés, sur une page de résultats de Google : on les montre et on les change ici, sa barre à elle a disparu. */
const motsDe = (u) => { try { const a = new URL(u); return /(^|\.)google\.[a-z.]{2,6}$/.test(a.hostname) && a.pathname === "/search" ? a.searchParams.get("q")?.trim() ?? "" : ""; } catch { return ""; } };
const nomDe = (o) => motsDe(o.url) || o.titre || hote(o.url) || "Nouvel onglet";
const actuel = () => onglets.find((o) => o.id === ici);
const favori = (u) => etat.favoris.find((f) => f.url === u);

/** Ce qu'on a tapé devient une adresse, ou une recherche. */
function versAdresse(s) {
  s = s.trim();
  if (/^https?:\/\/\S+$/i.test(s)) return s;
  if (/^(localhost|\d{1,3}(\.\d{1,3}){3})(:\d+)?(\/\S*)?$/i.test(s)) return "http://" + s;
  if (/^[^\s/?#@]+\.[a-z\u00a1-\uffff]{2,}(:\d+)?([/?#]\S*)?$/i.test(s)) return "https://" + s;
  return null;
}
const pourChercher = (s) => cherche()[1] + encodeURIComponent(s.trim());

/** L'icône d'un site, sinon sa première lettre dans sa couleur. */
function icon(p) {
  const e = el("span", { className: "site" }), image = icones.get(p.id) || p.icone;
  if (image) e.append(el("img", { src: image, alt: "" }));
  else if (motsDe(p.url)) e.append(icone("Chercher"));
  else {
    const h = hote(p.url), [pale, vif] = TEINTES[teinteDe(h || "x")];
    e.style.setProperty("--pale", pale);
    e.style.setProperty("--vif", vif);
    e.classList.add("lettre-site");
    e.append(h ? h[0].toUpperCase() : icone("Site"));
  }
  return e;
}

/* ---- Le store */

const store = $("#store"), page = $("main"), champ = $("#chercher input"), propositions = $("#chercher ul"), actions = $("#actions"), panneau = $("#panneau");
let ouvert = null, bas = 0, tour = 0; // ce qu'il montre : "chercher", "actions", "panneau", ou rien ; où il en est ; combien de fois il a changé
let quitter = null; // ce qu'il faut faire si on le ferme sans répondre
function descendre(h) {
  if (h === bas) return;
  bas = h;
  ordre("store", { h });
  page.style.translate = `0 ${h}px`; // l'accueil descend comme une page
}
const suivreHauteur = new ResizeObserver(() => ouvert && descendre($("#" + ouvert).offsetHeight));
for (const e of store.children) suivreHauteur.observe(e);
function ouvrirStore(quoi) {
  const q = quitter;
  quitter = null;
  q?.();
  store.classList.add("la");
  for (const e of store.children) e.hidden = e.id !== quoi;
  $("#grande").style.visibility = quoi === "chercher" ? "hidden" : ""; // c'est elle qui monte
  ouvert = quoi;
  tour++;
}
function fermerStore() {
  if (!ouvert) return;
  ouvert = null;
  tour++;
  const q = quitter;
  quitter = null;
  q?.();
  document.activeElement?.blur();
  descendre(0);
  setTimeout(() => { if (!ouvert) { store.classList.remove("la"); for (const e of store.children) e.hidden = true; $("#grande").style.visibility = ""; } }, 420);
}
/** Des boutons ronds sous la rangée. lignes : [icône, texte, action, rouge]. Une action qui ouvre autre chose le montre à la place ; sinon le store remonte. */
function montrerActions(titre, lignes) {
  ouvrirStore("actions");
  actions.replaceChildren(titre ? el("b", { textContent: titre }) : "", el("div", {}, ...lignes.filter(Boolean).map(([ic, texte, action, rouge]) => el("button", { className: "touche" + (rouge ? " danger" : ""), onclick() { const avant = tour; action(); if (tour === avant) fermerStore(); } }, el("span", { className: "rond" }, icone(ic)), texte))));
  cascade([...actions.lastChild.children], { translate: "0 -26px", scale: ".8" }, 14, REBOND);
  descendre(actions.offsetHeight);
  actions.querySelector("button").focus({ focusVisible: false });
}
/** Un titre, ce qui va à sa droite, et ce qu'on veut dessous. */
function montrerPanneau(titre, bout, ...contenu) {
  ouvrirStore("panneau");
  panneau.quoi = null;
  panneau.replaceChildren(titre ? el("header", {}, el("h2", { textContent: titre }), ...[bout ?? ""].flat()) : "", ...contenu);
  descendre(panneau.offsetHeight);
}
const lien = (texte, onclick) => el("button", { className: "lien touche", textContent: texte, onclick });
const petit = (ic, titre, onclick, classe = "") => el("button", { className: "petit touche " + classe, title: titre, ariaLabel: titre, onclick }, icone(ic));
const rien = (ic, texte) => el("p", { className: "rien" }, icone(ic), texte);
addEventListener("pointerdown", (e) => { if (ouvert && !store.contains(e.target)) { fermerStore(); if (e.target.closest("#plus, #nouveau, #fichiers, [aria-current=true]")) e.target.closest("button").addEventListener("click", (c) => c.stopImmediatePropagation(), { capture: true, once: true }); } }, true);
addEventListener("blur", () => setTimeout(() => document.hasFocus() || fermerStore(), 120)); // on a cliqué dans la page
addEventListener("keydown", (e) => { if (e.key === "Escape" && ouvert) { e.preventDefault(); fermerStore(); } }, true);

/** Le menu d'un clic droit : une petite fenêtre du moteur, à la place de la souris. lignes : comme montrerActions. */
let lignesMenu = [], tourMenu = 0;
function menuIci(e, lignes) {
  e.preventDefault();
  lignesMenu = lignes.filter(Boolean);
  ordre("menu", { n: ++tourMenu, l: lignesMenu.map(([ic, texte, , rouge]) => ({ ic, texte, rouge: !!rouge })) });
}

/* ---- Ce que demandent les pages */

function demander({ icone: ic, titre, texte, champs = [], oui = "D'accord", non = "Annuler", danger }, repondre) {
  montrerPanneau("");
  const l = champs.map((c) => el("input", { type: "text", spellcheck: false, autocomplete: "off", ...c, ariaLabel: c.placeholder }));
  let fait = false;
  const fin = (v) => { if (fait) return; fait = true; quitter = null; repondre(v, ...l.map((i) => i.value)); };
  panneau.replaceChildren(el("form", { className: "question", onsubmit(e) { e.preventDefault(); fin(true); fermerStore(); } }, el("span", { className: "rond" }, icone(ic)),
    el("div", {}, el("h2", { textContent: titre }), texte ? el("p", { textContent: texte }) : "", ...l,
      el("div", { className: "deux" }, non ? el("button", { type: "button", className: "bouton second touche", textContent: non, onclick() { fin(false); fermerStore(); } }) : "", el("button", { className: "bouton touche" + (danger ? " danger" : ""), textContent: oui })))));
  quitter = () => fin(null);
  descendre(panneau.offsetHeight);
  (l[0] ?? panneau.querySelector("button:last-child")).focus({ focusVisible: false });
  l[0]?.select();
}
let question = 0;
function demande(p) {
  question = p.n;
  const hote = p.hote || "Cette page";
  demander({
    dire: { icone: "Info", titre: hote, texte: p.texte, non: "" },
    choix: { icone: "Info", titre: hote, texte: p.texte },
    saisie: { icone: "Crayon", titre: hote, texte: p.texte, champs: [{ value: p.champ ?? "", placeholder: "Ta réponse" }] },
    quitter: { icone: "Info", titre: "Quitter cette page ?", texte: "Ce que tu y as écrit sera perdu.", oui: "Quitter", non: "Rester" },
    droit: { icone: DROITS[p.quoi] ?? "Bouclier", titre: `Autoriser ${hote} ?`, texte: `Ce site veut utiliser ${p.quoi}.`, oui: "Autoriser", non: "Refuser" },
    compte: { icone: "Cle", titre: `${hote} demande un compte`, texte: "Ce que tu écris ici part seulement à ce site.", champs: [{ placeholder: "Nom" }, { placeholder: "Mot de passe", type: "password" }], oui: "Entrer" },
    fermer: { icone: "Enregistrer", titre: "Un téléchargement est en route", texte: "Il s'arrêtera si tu fermes Navigateur.", oui: "Fermer quand même", non: "Rester", danger: true },
    appli: { icone: "Ailleurs", titre: `Ouvrir ${p.quoi} ?`, texte: `${hote} veut ouvrir ${p.quoi}.`, oui: "Ouvrir" },
  }[p.sorte], (oui, texte = "", secret = "") => { question = 0; ordre("repondre", { n: p.n, oui: !!oui, texte, secret, quoi: oui === null ? "ecartee" : "" }); });
}
const DROITS = { "ton micro": "Micro", "ta caméra": "Photo", "ta position": "Position", "les notifications": "Cloche", "ce que tu as copié": "Copier", "des fichiers de ce PC": "Dossier" };

/* ---- Les téléchargements */

let fichiers = [], vus = new Map();
const poids = (n) => (n < 1e6 ? `${Math.max(1, Math.round(n / 1e3))} ko` : n < 1e9 ? `${(n / 1e6).toLocaleString("fr", { maximumFractionDigits: 1 })} Mo` : `${(n / 1e9).toLocaleString("fr", { maximumFractionDigits: 2 })} Go`);
const GENRE = [[/\.(png|jpe?g|webp|gif|svg|avif|heic)$/i, "Image"], [/\.(mp4|mkv|webm|mov|avi)$/i, "Film"], [/\.(mp3|flac|wav|m4a|ogg)$/i, "Musique"], [/\.(zip|rar|7z|gz|tar)$/i, "Archive"], [/\.(pdf|docx?|txt|odt)$/i, "Texte"]];
const detailDe = (t) => t.etat === "rate" ? t.raison : t.etat === "fini" ? `${poids(t.recu)} · ${t.hote}` : `${poids(t.recu)}${t.total > 0 ? ` sur ${poids(t.total)}` : ""}${t.etat === "pause" ? " · en pause" : ""} · ${t.hote}`;
function recevoirFichiers(l) {
  for (const t of l) {
    const a = vus.get(t.id);
    if (!a) bandeau(`${t.nom} arrive.`, 3500);
    else if (a !== t.etat && t.etat === "fini") { bandeau(`${t.nom} est là.`, 5000); etirer($("#fichiers"), "1.3 .75"); }
    else if (a !== t.etat && t.etat === "rate" && t.raison !== "Annulé") bandeau(`${t.nom} : ${t.raison.toLowerCase()}.`, 6000);
    vus.set(t.id, t.etat);
  }
  fichiers = l;
  const b = $("#fichiers"), cours = l.filter((t) => t.etat === "cours" || t.etat === "pause"), total = cours.reduce((s, t) => s + Math.max(0, t.total), 0);
  if (b.hidden && l.length) { b.hidden = false; venir(b, { scale: "0" }, REBOND); }
  b.style.setProperty("--part", cours.length ? (total ? cours.reduce((s, t) => s + t.recu, 0) / total : 0.3) : 0);
  b.classList.toggle("cours", !!cours.length);
  if (panneau.quoi === "fichiers" && ouvert === "panneau") listerFichiers();
}
const actes = (t) => ({
  cours: [["PausePleine", "Mettre en pause", "pause"], ["Croix", "Annuler", "annuler"]], pause: [["LirePlein", "Reprendre", "reprendre"], ["Croix", "Annuler", "annuler"]],
  fini: [["Dossier", "Voir dans Fichiers", null], ["Croix", "Retirer de la liste", "retirer"]], rate: [["Croix", "Retirer de la liste", "retirer"]],
})[t.etat];
function listerFichiers() {
  const ul = panneau.querySelector("ul");
  synchroniser(ul, fichiers.map((t) => ({ k: t.id, t })), () => el("li", {}, el("button", { className: "touche" }, el("span", { className: "site" }), el("span", { className: "corps" }, el("b"), el("small"), el("i"))), el("span", { className: "actes" })), (li, { t }) => {
    const b = li.firstChild;
    b.disabled = t.etat !== "fini";
    b.onclick = () => { ordre("telechargement", { n: t.id, quoi: "ouvrir" }); fermerStore(); };
    li.querySelector("b").textContent = t.nom;
    li.querySelector("small").textContent = detailDe(t);
    li.classList.toggle("rate", t.etat === "rate");
    li.querySelector("i").style.setProperty("--part", t.total > 0 ? t.recu / t.total : 0);
    li.classList.toggle("cours", t.etat === "cours" || t.etat === "pause");
    if (li.etat === t.etat) return;
    li.etat = t.etat;
    b.firstChild.replaceChildren(icone(t.etat === "rate" ? "Info" : GENRE.find(([r]) => r.test(t.nom))?.[1] ?? "Fichier"));
    li.lastChild.replaceChildren(...actes(t).map(([ic, titre, quoi]) => petit(ic, titre, () => (quoi ? ordre("telechargement", { n: t.id, quoi }) : (api("ouvrir", { app: "fichiers", chemin: t.lieu }).catch(dire), fermerStore())))));
  });
  panneau.querySelector(".rien").hidden = !!fichiers.length;
}
function montrerFichiers() {
  montrerPanneau("Téléchargements", lien("Ouvrir le dossier", () => { api("ouvrir", { app: "fichiers" }).catch(dire); fermerStore(); }), rien("Enregistrer", "Ce que tu télécharges se range ici, et dans Fichiers."), el("ul", { className: "rangees" }));
  panneau.quoi = "fichiers";
  listerFichiers();
}

/* ---- Les extensions : celles du magasin d'Edge et de celui de Chrome */

let extensions = [], actives = new Map();
const MAGASINS = [["chrome", /^https:\/\/chromewebstore\.google\.com\/detail\/(?:[^/?#]+\/)?([a-p]{32})(?![a-z])/], ["edge", /^https:\/\/microsoftedge\.microsoft\.com\/addons\/detail\/(?:[^/?#]+\/)?([a-p]{32})(?![a-z])/]];
/** Le magasin et le nom de l'extension que montre cette page. */
const magasinDe = (u) => { for (const [nom, r] of MAGASINS) { const m = r.exec(u ?? ""); if (m) return [nom, m[1]]; } };
const relireExtensions = async () => { extensions = await nav("extensions", {}).catch(() => extensions); montrer(); if (panneau.quoi === "extensions" && ouvert === "panneau") listerExtensions(); };
async function ajouterExtension([magasin, id]) {
  bandeau("On prépare cette extension…", 60000);
  try {
    const e = await nav("extension", { id, magasin, v: /Chrome\/([\d.]+)/.exec(navigator.userAgent)?.[1] ?? "140.0.0.0" });
    bandeau("");
    const peut = [e.partout && "lire et changer toutes les pages que tu ouvres", ...e.pouvoirs].filter(Boolean);
    demander({ icone: "Extension", titre: `Ajouter ${e.nom} ?`, texte: peut.length ? `Elle pourra ${peut.join(", ").replace(/, ([^,]*)$/, " et $1")}.` : "Elle ne demande rien de particulier.", oui: "Ajouter" }, async (oui) => {
      if (!oui) return;
      try { await nav("extension-oui", { id }); ordre("extension", { ext: id, quoi: "installer" }); bandeau(`${e.nom} est ajoutée.`, 4000); } catch (x) { dire(x); }
      relireExtensions();
    });
  } catch (x) { dire(x); }
}
function listerExtensions() {
  synchroniser(panneau.querySelector("ul"), extensions.map((e) => ({ ...e, k: e.id })), (e) => {
    const s = el("button", { className: "bascule", role: "switch", ariaLabel: `Activer ${e.nom}`, onclick() { const oui = s.ariaChecked !== "true"; s.ariaChecked = String(oui); ordre("extension", { ext: e.id, quoi: oui ? "active" : "coupee" }); } }, el("i"));
    return el("li", {}, el("div", {}, e.icone ? el("img", { src: e.icone, alt: "" }) : el("span", { className: "site" }, icone("Extension")), el("span", { className: "corps" }, el("b", { textContent: e.nom }), el("small", { textContent: e.detail }))),
      el("span", { className: "actes" }, e.page ? petit("Ailleurs", "Ouvrir sa page", () => { ordre("extension", { ext: e.id, quoi: "page" }); fermerStore(); }) : "",
        petit("Poubelle", "Retirer", async () => { ordre("extension", { ext: e.id, quoi: "retirer" }); await nav("extension-ote", { id: e.id }).catch(dire); relireExtensions(); }), s));
  }, (li, e) => (li.querySelector(".bascule").ariaChecked = String(actives.get(e.id) ?? true)));
  panneau.querySelector(".rien").hidden = !!extensions.length;
}
function montrerExtensions() {
  const aller2 = (u) => () => { nouveau(u); fermerStore(); };
  montrerPanneau("Extensions", [lien("Magasin d'Edge", aller2("https://microsoftedge.microsoft.com/addons/Microsoft-Edge-Extensions-Home?hl=fr")), lien("Magasin de Chrome", aller2("https://chromewebstore.google.com/?hl=fr"))],
    rien("Extension", "Ouvre un magasin, choisis une extension, puis touche « Ajouter » à côté de l'adresse."), el("ul", { className: "rangees" }));
  panneau.quoi = "extensions";
  listerExtensions();
}

/* ---- Les favoris, l'historique, la recherche dans la page, le zoom */

function montrerFavoris() {
  montrerPanneau("Favoris", null, etat.favoris.length ? el("div", { className: "tuiles" }) : rien("Etoile", "Touche l'étoile à côté d'une adresse : la page se range ici, et sur ton téléphone."));
  panneau.quoi = "favoris";
  if (etat.favoris.length) rangerTuiles(panneau.querySelector(".tuiles"), (u, neuf) => { neuf ? nouveau(u, false) : aller(u); fermerStore(); });
}
async function montrerHistorique() {
  const q = el("input", { type: "text", placeholder: "Chercher dans l'historique", spellcheck: false, ariaLabel: "Chercher dans l'historique", oninput: () => lister() }), ul = el("ul", { className: "rangees" }), vide = rien("Horloge", "Rien pour l'instant.");
  const lister = async () => {
    const mots = q.value, l = await nav("proposer", { q: mots, n: 80 }).catch(() => []);
    if (mots !== q.value) return;
    vide.hidden = !!l.length;
    synchroniser(ul, l.sort((a, b) => b.date - a.date).map((v) => ({ ...v, k: v.url })), (v) => el("li", {}, el("button", { className: "touche", onclick() { aller(v.url); fermerStore(); } }, icon({ ...v, icone: iconeConnue(v.url) }), el("span", { className: "corps" }, el("b", { textContent: v.titre || hote(v.url) }), el("small", { textContent: v.url.replace(/^https?:\/\/(www\.)?/, "") })), el("time", { textContent: dateCourte(v.date) })), el("span", { className: "actes" }, petit("Croix", "Oublier cette page", () => nav("oublier", { url: v.url }).then(lister)))), () => {});
  };
  montrerPanneau("Historique", [q, lien("Tout effacer", effacer)], vide, ul);
  panneau.quoi = "historique";
  vide.hidden = true;
  await lister();
  q.focus();
}
let trouves = null;
function trouver() {
  if (accueilVisible()) return;
  if (panneau.quoi === "trouver" && ouvert === "panneau") return panneau.querySelector("input").select();
  const q = el("input", { type: "text", placeholder: "Chercher dans la page", spellcheck: false, ariaLabel: "Chercher dans la page" }), n = el("small"), va = (sens = "") => ordre("trouver", { texte: q.value, quoi: sens });
  q.oninput = () => { n.textContent = ""; va(); };
  q.onkeydown = (e) => { if (e.key === "Enter") { e.preventDefault(); va(e.shiftKey ? "avant" : "apres"); } };
  montrerPanneau("");
  panneau.replaceChildren(el("label", { className: "trouver" }, icone("Chercher"), q, n, petit("Bas", "Précédent (Maj+Entrée)", () => va("avant"), "haut"), petit("Bas", "Suivant (Entrée)", () => va("apres")), petit("Croix", "Fermer", fermerStore)));
  panneau.quoi = "trouver";
  trouves = n;
  quitter = () => { trouves = null; ordre("trouver", { texte: "" }); };
  descendre(panneau.offsetHeight);
  q.focus();
}
const CRANS = [.25, .33, .5, .67, .75, .8, .9, 1, 1.1, 1.25, 1.5, 1.75, 2, 2.5, 3, 4, 5];
const zoomDe = () => actuel()?.zoom || 1;
function montrerZoom() {
  const v = el("button", { className: "touche", title: "Remettre à 100 %", onclick: () => ordre("zoom", { v: 1 }) }), va = (s) => ordre("zoom", { v: (s > 0 ? CRANS.find((c) => c > zoomDe() + .01) : CRANS.findLast((c) => c < zoomDe() - .01)) ?? zoomDe() });
  montrerPanneau("");
  panneau.replaceChildren(el("div", { className: "zoom" }, petit("Moins", "Réduire (Ctrl+-)", () => va(-1)), v, petit("Plus", "Agrandir (Ctrl++)", () => va(1))));
  panneau.quoi = "zoom";
  v.textContent = Math.round(zoomDe() * 100) + " %";
  descendre(panneau.offsetHeight);
}

/* ---- Les onglets : une rangée. Celui qu'on regarde est large et porte l'adresse. */

const accueilVisible = () => { const o = actuel(); return !o || !o.url && !o.charge; };
const rail = $("nav"), liste = $("#onglets"), choisi = $("#choisi");

function ranger(l) {
  const connus = new Map(onglets.map((o) => [o.id, o]));
  const suite = onglets.filter((o) => o.dort || l.some((x) => x.id === o.id)).map((o) => (o.dort ? o : { ...o, ...l.find((x) => x.id === o.id) }));
  l.forEach((x, i) => {
    if (connus.has(x.id)) return;
    const o = { ...x };
    const r = aReveiller ? suite.findIndex((y) => y.id === aReveiller) : -1;
    if (r >= 0) { if (suite[r].icone) icones.set(o.id, suite[r].icone); o.titre ||= suite[r].titre; o.k = suite[r].k; suite.splice(r, 1, o); aReveiller = null; }
    else { const apres = l[i - 1] && l[i + 1] ? suite.findIndex((y) => y.id === l[i - 1].id) : -1; apres >= 0 ? suite.splice(apres + 1, 0, o) : suite.push(o); }
  });
  onglets = suite;
}

/** Donne à chacun sa place et sa largeur. Tout glisse avec le même ressort, donc rien ne se chevauche en route. */
function aligner() {
  const n = onglets.length, L = rail.clientWidth, ecart = 6;
  if (!n || !L) return;
  const large = n === 1 ? Math.min(L, 560) : Math.max(240, Math.min(460, L * .44)), reste = (L - large - ecart * (n - 1)) / Math.max(1, n - 1), w = Math.max(44, Math.min(210, reste));
  let x = 0;
  onglets.forEach((o, i) => {
    const li = liste.children[i], l = o.id === ici ? large : w;
    if (!li) return;
    li.style.translate = `${x}px 0`;
    li.style.width = l + "px";
    if (o.id === ici) { choisi.hidden = false; choisi.style.translate = `${x}px 0`; choisi.style.width = l + "px"; o.x = x; }
    x += l + ecart;
  });
  liste.style.width = x - ecart + "px";
  const o = actuel();
  if (o && x - ecart > L) rail.scrollTo({ left: o.x - (L - large) / 2, behavior: "smooth" });
}
new ResizeObserver(() => { rail.classList.add("net"); aligner(); requestAnimationFrame(() => rail.classList.remove("net")); }).observe(rail); // la fenêtre change de taille : ils suivent sans ressort

function creerOnglet(o) {
  const li = el("li", {},
    el("button", { className: "onglet touche", onclick: () => (li.o.id === ici ? chercher() : choisir(li.o)) }, el("span"), el("span", { className: "nom" })),
    el("button", { className: "ajouter touche", textContent: "Ajouter", title: "Ajouter cette extension", onclick: () => ajouterExtension(magasinDe(li.o.url)) }),
    el("button", { className: "etoile touche", title: "Ajouter aux favoris (Ctrl+D)", ariaLabel: "Favori", onclick: aimer }),
    el("button", { className: "fermer touche", title: "Fermer (Ctrl+W)", ariaLabel: "Fermer l'onglet", onclick: () => fermer(li.o) }, icone("Croix")),
    el("i"));
  li.onauxclick = (e) => { if (e.button === 1) fermer(li.o); };
  li.oncontextmenu = (e) => menuOnglet(e, li.o);
  // il sort du bouton +
  li.style.translate = `${Math.max(0, cadre($("#nouveau")).x - cadre(rail).x - 60)}px 0`;
  li.style.width = "44px";
  return li;
}
function habiller(li, x) {
  li.o = x;
  const b = li.firstChild, moi = x.id === ici, clef = [x.charge, icones.get(x.id) ?? x.icone, x.son, hote(x.url), !!motsDe(x.url)].join();
  b.ariaCurrent = String(moi);
  li.classList.toggle("moi", moi);
  li.classList.toggle("charge", !!x.charge && moi);
  li.classList.toggle("claire", moi && x.url.startsWith("http:"));
  const nom = x.url.startsWith("chrome-extension:") ? x.titre || "Extension" : moi ? motsDe(x.url) || hote(x.url) || "Nouvel onglet" : nomDe(x), n = li.querySelector(".nom");
  if (n.textContent !== nom) n.textContent = nom;
  b.title = x.titre ? `${x.titre}\n${x.url}` : "";
  if (li.clef !== clef) { li.clef = clef; b.firstChild.replaceWith(x.charge && !moi ? el("span", { className: "site tourne" }) : x.son ? el("span", { className: "site son" }, icone("HautParleur")) : icon(x)); }
  const e = li.querySelector(".etoile"), f = !!favori(x.url);
  e.hidden = !moi || !/^https?:/.test(x.url);
  const m = moi && magasinDe(x.url);
  li.querySelector(".ajouter").hidden = !m || extensions.some((y) => y.id === m[1]);
  if (e.mis !== f) { e.mis = f; e.replaceChildren(icone("Etoile", f)); e.classList.toggle("mis", f); }
}

function montrer() {
  const o = actuel(), u = o?.url ?? "";
  const avant = [...liste.children];
  for (const x of onglets) x.k ??= x.id;
  const neufs = synchroniser(liste, onglets, creerOnglet, habiller);
  // celui qu'on ferme se replie, exactement à la vitesse où son voisin vient prendre sa place
  for (const li of avant) if (!li.isConnected && onglets.length) {
    li.classList.add("part");
    rail.append(li);
    li.offsetWidth;
    li.style.width = "0px";
    setTimeout(() => li.remove(), NET.duration);
  }
  if (neufs.length) liste.offsetWidth; // leur départ est posé avant leur arrivée
  aligner();
  $("#reculer").disabled = !o?.recule;
  $("#avancer").disabled = !o?.avance;
  $("#recharger").disabled = !u;
  const rc = o?.charge ? "Croix" : "RondPoint", r = $("#recharger");
  if (r.dataset.sens !== rc) { r.dataset.sens = rc; r.replaceChildren(icone(rc)); }
  $("#envoyer").disabled = !u || !tel.connecte;
  if (panneau.quoi === "zoom" && ouvert === "panneau") panneau.querySelector(".zoom > :nth-child(2)").textContent = Math.round(zoomDe() * 100) + " %";
  const maison = accueilVisible(), faute = !maison && o && !o.charge && FAUTES[o.erreur];
  if ($("#accueil").hidden === maison) { $("#accueil").hidden = !maison; if (maison) { montrerAccueil(); cascade([$("#grande"), ...$("#tuiles").children], { translate: "0 60vh" }, 18, DOUX); } }
  if ($("#erreur").hidden !== !faute) $("#erreur").hidden = !faute;
  if (faute) $("#erreur div").replaceChildren(icone(o.erreur > 0 && o.erreur < 6 ? "Bouclier" : o.erreur === 11 || o.erreur === 13 ? "Site" : "Info"), el("h2", { textContent: faute[0] }), el("p", { className: "discret", textContent: faute[1].replace("$", hote(u)) }), el("button", { className: "bouton touche", textContent: "Réessayer", onclick: () => ordre("recharger", { id: ici }) }));
}
const PERDU = ["Pas de réponse", "$ ne répond pas. Vérifie ta connexion, ou réessaie dans un moment."];
// ces numéros-là cachent aussi la page (aVoir, dans navigateur_windows.go)
const FAUX = ["Ce site n'est pas sûr", "Son certificat n'est pas bon : quelqu'un se fait peut-être passer pour $. La page n'a pas été ouverte."];
const FAUTES = { 1: FAUX, 2: FAUX, 3: FAUX, 4: FAUX, 5: FAUX, 6: PERDU, 7: PERDU, 8: PERDU, 9: PERDU, 10: PERDU, 12: PERDU, 11: ["Pas de connexion", "Ce PC n'est plus relié à Internet."], 13: ["Adresse introuvable", "Aucun site ne s'appelle $. Vérifie l'orthographe."], "-1": ["Cette page s'est arrêtée", "Elle demandait peut-être trop de mémoire."] };

function choisir(o) {
  if (o.dort) { aReveiller = o.id; ici = o.id; montrer(); return ordre("nouveau", { url: o.url, oui: true }); }
  if (o.id === ici) return;
  ici = o.id; // la rangée répond tout de suite ; le moteur suit
  etirer(choisi, "1.03 .88");
  montrer();
  ordre("choisir", { id: o.id });
}
function fermer(o) {
  if (o.url) fermes.push({ url: o.url, titre: o.titre });
  icones.delete(o.id);
  if (o.dort) { onglets = onglets.filter((x) => x !== o); garder(); return montrer(); }
  // le voisin prend la place : s'il dormait, on le réveille
  const i = onglets.findIndex((x) => x.id === o.id), voisin = onglets[i + 1] ?? onglets[i - 1];
  if (o.id === ici && voisin) choisir(voisin);
  if (onglets.length === 1) ordre("nouveau", { oui: true });
  ordre("fermer", { id: o.id });
}
const nouveau = (url = "", devant = true) => ordre("nouveau", { url, oui: devant });
function aller(url, ailleurs = false) {
  const o = actuel();
  if (o && !o.dort && (!ailleurs || !o.url)) ordre("aller", { id: o.id, url });
  else nouveau(url);
}
function menuOnglet(e, o) {
  menuIci(e, [
    ["RondPoint", "Recharger", () => void (o.dort ? choisir(o) : ordre("recharger", { id: o.id }))],
    o.url && ["Copier", "Dupliquer", () => nouveau(o.url)],
    o.url && tel.connecte && ["Telephone", "Envoyer", () => void envoyer(o)],
    o.son && ["Muet", "Couper le son", () => ordre("muet", { id: o.id, oui: true })],
    onglets.length > 1 && ["Moins", "Fermer les autres", () => onglets.filter((x) => x.id !== o.id).forEach(fermer)],
    ["Croix", "Fermer", () => fermer(o), true],
  ]);
}

let attenteGarder = 0, garde = "";
/** Le noyau retient les onglets, pour la prochaine fois et pour le téléphone. */
function garder() {
  if (!prets) return;
  clearTimeout(attenteGarder);
  attenteGarder = setTimeout(() => {
    const l = onglets.filter((o) => o.url).map(({ id, url, titre, icone: i }) => ({ url, titre, icone: icones.get(id) ?? i ?? "" })), s = JSON.stringify(l);
    localStorage.setItem("nav-ici", actuel()?.url ?? "");
    if (s !== garde) nav("onglets", { l }).then(() => (garde = s)).catch(() => {});
  }, 700);
}

/* ---- Chercher, aller, ou retrouver un onglet */

let rang = -1, ailleurs = false, vues = [], pour = null; // pour : ce qu'on avait tapé quand elles sont arrivées
async function chercher(neuf = false) {
  if (ouvert === "chercher") return champ.select();
  ailleurs = neuf;
  const source = cadre(accueilVisible() ? $("#grande") : choisi);
  ouvrirStore("chercher");
  champ.value = neuf ? "" : motsDe(actuel()?.url) || (actuel()?.url ?? "");
  propositions.replaceChildren();
  propositions.connus = null;
  const c = $("#chercher label"), b = cadre(c);
  venir(c, { translate: `${source.x + source.width / 2 - b.x - b.width / 2}px ${source.y + source.height / 2 - b.y - b.height / 2}px`, scale: `${source.width / b.width} ${source.height / b.height}` }, DOUX); // la pilule descend et s'élargit
  descendre($("#chercher").offsetHeight);
  champ.focus();
  champ.select();
  await proposer(neuf ? "" : null);
}
async function proposer(q = champ.value) {
  const mots = sansAccent(q ?? "").split(/\s+/).filter(Boolean), va = (o) => mots.length && mots.every((m) => sansAccent(`${o.titre} ${o.url}`).includes(m));
  const l = [], u = q && versAdresse(q);
  if (u) l.push({ ic: "Site", titre: q.trim(), detail: "Aller à cette adresse", faire: () => aller(u, ailleurs) });
  if (q?.trim() && !/^https?:/i.test(q)) l.push({ ic: "Chercher", titre: q.trim(), detail: `Chercher avec ${cherche()[0]}`, faire: () => aller(pourChercher(q), ailleurs) });
  for (const o of onglets) if (o.id !== ici && va(o)) l.push({ page: o, titre: nomDe(o), detail: "Déjà ouvert", faire: () => choisir(o) });
  if (tel.connecte) for (const o of mots.length ? etat.lointain.filter(va) : etat.lointain.slice(0, 2)) l.push({ page: o, titre: nomDe(o), detail: `Sur ${tel.nom}`, faire: () => aller(o.url, ailleurs) });
  const deja = new Set([actuel()?.url, ...l.map((x) => x.page?.url)]);
  const h = await nav("proposer", { q: q ?? "", n: 8 }).catch(() => []);
  if (ouvert !== "chercher" || q !== null && q !== champ.value) return; // on a tapé autre chose entre-temps
  for (const v of h) if (!deja.has(v.url)) l.push({ page: { ...v, icone: iconeConnue(v.url) }, titre: v.titre || hote(v.url), detail: v.url.replace(/^https?:\/\/(www\.)?/, "").replace(/\/$/, ""), faire: () => aller(v.url, ailleurs), oublier: () => nav("oublier", { url: v.url }).then(() => proposer()) });
  vues = l.slice(0, 6);
  pour = q;
  synchroniser(propositions, vues.map((x, i) => ({ ...x, k: i })), () => el("li", { role: "option" }, el("span"), el("b"), el("small")), (li, x) => {
    li.firstChild.replaceWith(x.page ? icon(x.page) : el("span", { className: "site" }, icone(x.ic)));
    li.querySelector("b").textContent = x.titre;
    li.querySelector("small").textContent = x.detail;
    li.onclick = () => valider(x);
    li.onpointermove = (e) => (e.movementX || e.movementY) && viser(x.k); // la page qui descend sous une souris immobile ne choisit rien
  });
  viser(q?.trim() ? 0 : -1); // rien n'est choisi d'avance tant qu'on n'a rien tapé
}
const iconeConnue = (u) => { const o = onglets.find((x) => (icones.get(x.id) || x.icone) && hote(x.url) === hote(u)); return o ? icones.get(o.id) || o.icone : etat.favoris.find((f) => f.icone && hote(f.url) === hote(u))?.icone; };
function viser(i) { rang = Math.max(-1, Math.min(vues.length - 1, i)); [...propositions.children].forEach((li, j) => (li.ariaSelected = String(j === rang))); }
function valider(x) { fermerStore(); x?.faire(); }
champ.oninput = () => proposer();
champ.onkeydown = (e) => {
  if (e.key === "ArrowDown" || e.key === "ArrowUp") viser(rang + (e.key === "ArrowDown" ? 1 : -1));
  else if (e.key === "Enter") valider((rang < 0 || pour === champ.value || pour === null || pour === "") && vues[rang] || (champ.value.trim() && { faire: () => aller(versAdresse(champ.value) ?? pourChercher(champ.value), ailleurs) }));
  else if (e.key === "Delete" && e.shiftKey) vues[rang]?.oublier?.();
  else return;
  e.preventDefault();
  e.stopPropagation();
};

/* ---- L'accueil */

function rangerTuiles(ou, ouvrir) {
  synchroniser(ou, etat.favoris.map((f) => ({ ...f, k: f.url })), () => el("button", { className: "touche tuile" }, el("span"), el("span", { className: "nom" })), (b, f) => {
    b.firstChild.replaceWith(icon(f));
    b.querySelector(".nom").textContent = f.titre || hote(f.url);
    b.onclick = (e) => ouvrir(f.url, e.ctrlKey);
    b.oncontextmenu = (e) => menuIci(e, [["Plus", "Ouvrir dans un nouvel onglet", () => nouveau(f.url)], ["Poubelle", "Retirer des favoris", () => void nav("favori", { url: f.url, oui: false }), true]]);
  });
}
function montrerAccueil() {
  rangerTuiles($("#tuiles"), (u, neuf) => (neuf ? nouveau(u, false) : aller(u)));
  nav("proposer", { q: "", n: 6 }).then((h) => {
    const bloc = (titre, l, bout) => l.length ? [el("section", {}, el("h2", {}, titre, bout ?? ""), el("div", { className: "carte" }, ...l.map((p) => el("button", { className: "touche", onclick: () => aller(p.url) }, icon(p), el("span", { className: "corps" }, el("b", { textContent: p.titre || hote(p.url) }), el("small", { textContent: hote(p.url) })), p.date ? el("time", { textContent: dateCourte(p.date) }) : ""))))] : [];
    $("#suite").replaceChildren(
      ...bloc(`Ouvert sur ${tel.nom}`, tel.connecte ? etat.lointain.slice(0, 6) : []),
      ...bloc("Récemment", h.map((v) => ({ ...v, icone: iconeConnue(v.url) })), lien("Tout effacer", effacer)));
  }).catch(() => {});
}
const effacer = () => demander({ icone: "Poubelle", titre: "Effacer les pages vues sur ce PC ?", texte: "Tes favoris restent.", oui: "Effacer", danger: true }, (oui) => oui && nav("oublier", {}).then(montrerAccueil));
const oublierDonnees = () => demander({ icone: "Poubelle", titre: "Effacer ce que les sites ont gardé ?", texte: "Leurs cookies et leurs fichiers. Tu seras déconnecté des sites où tu t'es identifié.", oui: "Effacer", danger: true }, (oui) => { if (oui) { ordre("oublier-donnees"); bandeau("C'est effacé.", 3500); } });

/* ---- Les favoris et le téléphone */

async function envoyer(o = actuel()) {
  if (!o?.url) return;
  etirer($("#envoyer"), "1.25 .8");
  try { await nav("envoyer", { url: o.url, titre: o.titre }); bandeau(`C'est sur ${tel.nom}.`, 3500); } catch (e) { dire(e); }
}
async function aimer() {
  const o = actuel();
  if (!o?.url) return;
  const oui = !favori(o.url);
  etirer(liste.querySelector(".moi .etoile"), "1.5 .7");
  try { await nav("favori", { url: o.url, titre: o.titre, icone: icones.get(o.id) ?? "", oui }); } catch (e) { dire(e); }
}

/* ---- Les boutons et les touches */

const traqueurs = () => localStorage.getItem("nav-traqueurs") !== "non";
$("#reculer").onclick = () => ordre("reculer");
$("#avancer").onclick = () => ordre("avancer");
$("#recharger").onclick = () => ordre(actuel()?.charge ? "arreter" : "recharger");
$("#grande").onclick = () => chercher();
$("#nouveau").onclick = () => chercher(true);
$("#envoyer").onclick = () => envoyer();
$("#fichiers").onclick = montrerFichiers;
$("#plus").onclick = () => {
  const la = !accueilVisible();
  montrerActions("", [
    ["Enregistrer", "Téléchargements", montrerFichiers],
    ["Extension", "Extensions", montrerExtensions],
    ["Etoile", "Favoris", montrerFavoris],
    ["Horloge", "Historique", montrerHistorique],
    la && ["Chercher", "Dans la page", trouver],
    la && ["Loupe", `Zoom ${Math.round(zoomDe() * 100)} %`, montrerZoom],
    la && ["Imprimer", "Imprimer", () => ordre("imprimer")],
    ["PleinEcran", "Plein écran", () => ordre("plein")],
    ["Bouclier", traqueurs() ? "Traqueurs bloqués" : "Traqueurs permis", () => { localStorage.setItem("nav-traqueurs", traqueurs() ? "non" : "oui"); ordre("traqueurs", { oui: traqueurs() }); ordre("recharger"); bandeau(traqueurs() ? "Les traqueurs et leurs pubs sont bloqués." : "Tout passe. À remettre si la page marchait déjà avant.", 5000); }],
    ["Site", cherche()[0], () => montrerActions("Chercher avec", Object.entries(MOTEURS).map(([k, [nom]]) => [cherche()[0] === nom ? "Valider" : "Chercher", nom, () => { etat.moteur = k; nav("moteur", { moteur: k }).catch(dire); }]))],
    ["Ailleurs", "Par défaut", () => ordre("defaut")],
    ["Poubelle", "Effacer", () => montrerActions("Effacer", [["Horloge", "Les pages vues", effacer], ["Site", "Les données des sites", oublierDonnees]])],
  ]);
};

function touche(t) {
  const i = onglets.findIndex((o) => o.id === ici), n = onglets.length;
  if (t === "nouveau") chercher(true);
  else if (t === "historique") montrerHistorique();
  else if (t === "telechargements") montrerFichiers();
  else if (t === "trouver") trouver();
  else if (t === "adresse") chercher();
  else if (t === "fermer") actuel() && fermer(actuel());
  else if (t === "suivant") choisir(onglets[(i + 1) % n]);
  else if (t === "precedent") choisir(onglets[(i - 1 + n) % n]);
  else if (t === "rouvrir") { const f = fermes.pop(); if (f) nouveau(f.url); }
  else if (t === "favori") aimer();
  else if (t === "plein") ordre("plein");
  else if (/^[1-9]$/.test(t)) { const o = onglets[t === "9" ? n - 1 : t - 1]; if (o) choisir(o); }
}
addEventListener("keydown", (e) => {
  const k = e.key.toLowerCase();
  const t = e.key === "F11" ? "plein" : e.ctrlKey && !e.altKey ? (k === "tab" ? (e.shiftKey ? "precedent" : "suivant") : k === "t" && e.shiftKey ? "rouvrir" : e.shiftKey ? "" : { t: "nouveau", w: "fermer", l: "adresse", k: "adresse", d: "favori", h: "historique", j: "telechargements", f: "trouver" }[k] ?? (/^[1-9]$/.test(k) ? k : "")) : "";
  if (e.key === "F5" || (e.ctrlKey && k === "r")) ordre("recharger");
  else if (t) touche(t);
  else if (!e.ctrlKey && !e.altKey && !e.metaKey && e.key.length === 1 && e.key !== " " && accueilVisible() && !ouvert) { chercher(); champ.value = ""; return; } // sur l'accueil, on tape sans viser
  else return;
  e.preventDefault();
});

/* ---- Ce que dit le moteur, et ce que dit le noyau */

const suite = {
  bonjour: (p) => demarrer(p.deja),
  onglets(p) {
    ranger(p.l);
    if (!aReveiller) ici = p.ici || null;
    montrer();
    garder();
  },
  icone(p) { p.icone ? icones.set(p.id, p.icone) : icones.delete(p.id); montrer(); garder(); },
  visite: (p) => nav("visite", { url: p.url, titre: p.titre }).catch(() => {}),
  touche: (p) => touche(p.t),
  demande,
  "demande-finie": (p) => { if (p.n === question) { question = 0; quitter = null; fermerStore(); } },
  telechargements: (p) => recevoirFichiers(p.l),
  extensions(p) { actives = new Map((p.l ?? []).map((e) => [e.id, e.active])); relireExtensions(); },
  trouve(p) { if (trouves) trouves.textContent = p.n ? `${p.i} sur ${p.n}` : "Rien"; },
  choisi(p) { if (p.n === tourMenu) lignesMenu[p.i]?.[2](); },
  chercher: (p) => nouveau(versAdresse(p.texte) ?? pourChercher(p.texte)),
  "au-telephone": (p) => envoyer({ url: p.url, titre: hote(p.url) }),
  dire: (p) => bandeau(p.texte, 5000),
  plein: (p) => document.body.classList.toggle("plein", p.oui),
};
moteur?.addEventListener("message", (e) => suite[e.data.m]?.(e.data));

/** deja : une page demandée par Windows est déjà en route. */
async function demarrer(deja) {
  if (!traqueurs()) ordre("traqueurs", { oui: false });
  etat = await nav("etat", {}).catch(() => etat);
  onglets = [...etat.session.map((p, i) => ({ ...p, id: "d" + i, dort: true })), ...onglets];
  prets = true;
  if (!deja) {
    const o = onglets.find((x) => x.dort && x.url === localStorage.getItem("nav-ici"));
    o ? choisir(o) : nouveau();
  }
  montrer();
  garder();
}
ecouter("navigateur", {
  etat(e) { tel = { nom: e.nom || "ton téléphone", connecte: e.connecte }; $("#envoyer").disabled = !actuel()?.url || !tel.connecte; if (!$("#accueil").hidden) montrerAccueil(); },
  nav(e) { etat = { ...etat, favoris: e.favoris, lointain: e.lointain, moteur: e.moteur || etat.moteur }; if (!$("#accueil").hidden) montrerAccueil(); montrer(); },
  "nav-ouvrir": (u) => { const a = versAdresse(u); if (a) nouveau(a); },
});
ordre("pret");
