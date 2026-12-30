import { $, TEINTES, api, ecouter, el, icone, synchroniser, teinteDe } from "./base.js";
import { bandeau, dateCourte, deplacerChoix, sansAccent } from "./commun.js";
import { menu } from "./menu.js";
import { DOUX, NET, REBOND, SORTIE, basculer, cascade, etirer, partir, venir } from "./mouvement.js";

// La page du web est une autre fenêtre de Windows, posée sur #page (navigateur_windows.go). Rien de cette interface ne peut passer devant elle :
// avant de montrer une palette ou un menu, on lui demande une image de la page, on la cache, et le verre courbe cette image.
const moteur = window.chrome?.webview;
const ordre = (m, p = {}) => moteur?.postMessage({ m, ...p });
const nav = (m, p) => api("nav/" + m, p);
const dire = (e) => bandeau(e.message ?? e, 5000);

let onglets = []; // les vrais, tels que le moteur les décrit, et ceux de la dernière fois qui dorment encore (dort)
let ici = null, etat = { favoris: [], session: [], lointain: [], moteur: "" }, tel = { nom: "Téléphone", connecte: false };
const fermes = []; // pour Ctrl+Maj+T
let aReveiller = null, prets = false;

const MOTEURS = { google: ["Google", "https://www.google.com/search?q="], qwant: ["Qwant", "https://www.qwant.com/?q="], duckduckgo: ["DuckDuckGo", "https://duckduckgo.com/?q="], bing: ["Bing", "https://www.bing.com/search?q="] };
const cherche = () => MOTEURS[etat.moteur] ?? MOTEURS.google;
const hote = (u) => { try { return new URL(u).host.replace(/^www\./, ""); } catch { return ""; } };
const nomDe = (o) => o.titre || hote(o.url) || "Nouvel onglet";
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
  const e = el("span", { className: "site" });
  if (p.icone) e.append(el("img", { src: p.icone, alt: "" }));
  else {
    const h = hote(p.url), [pale, vif] = TEINTES[teinteDe(h || "x")];
    e.style.setProperty("--pale", pale);
    e.style.setProperty("--vif", vif);
    e.classList.add("lettre-site");
    e.append(h ? h[0].toUpperCase() : icone("Site"));
  }
  return e;
}

/* ---- Voir la page, ou son image */

let figee = false, attenteImage = null;
async function figer() {
  if (figee || !actuel() || accueilVisible()) return;
  figee = true;
  const b = await new Promise((r) => { attenteImage = r; ordre("figer"); setTimeout(r, 700); });
  attenteImage = null;
  const i = $("#image");
  if (b) { i.src = b; await i.decode().catch(() => {}); i.hidden = false; }
  await new Promise(requestAnimationFrame);
  ordre("montrer", { oui: false });
}
function degeler() {
  if (!$("#palette").hidden && $("#palette").voulu !== false || $("#menu:not(.part)")) return;
  figee = false;
  if (accueilVisible()) return;
  ordre("montrer", { oui: true });
  setTimeout(() => figee || ($("#image").hidden = true), 120);
}
/** Le menu de menu.js, au-dessus de la page. */
async function menuDevant(ev, titre, lignes, texte) {
  ev.preventDefault();
  const x = { preventDefault() {}, currentTarget: ev.currentTarget, clientX: ev.clientX, clientY: ev.clientY };
  await figer();
  menu(x, titre, lignes, texte);
  const m = $("#menu");
  new MutationObserver((_, o) => { if (!m.isConnected) { o.disconnect(); degeler(); } }).observe(document.body, { childList: true });
}

const place = () => { const b = $("#page").getBoundingClientRect(); ordre("cadre", { x: b.x, y: b.y, l: b.width, h: b.height, r: document.body.classList.contains("plein") ? 0 : 14 }); };
new ResizeObserver(place).observe($("#page"));

/* ---- Les onglets */

const accueilVisible = () => { const o = actuel(); return !o || !o.url && !o.charge; };
const vide = (o) => !o.url;

function ranger(l) {
  const connus = new Map(onglets.map((o) => [o.id, o]));
  const suite = onglets.filter((o) => o.dort || l.some((x) => x.id === o.id)).map((o) => (o.dort ? o : { ...o, ...l.find((x) => x.id === o.id) }));
  l.forEach((x, i) => {
    if (connus.has(x.id)) return;
    const o = { ...x, titre: x.titre };
    const r = aReveiller ? suite.findIndex((y) => y.id === aReveiller) : -1;
    if (r >= 0) { Object.assign(o, { titre: suite[r].titre, icone: suite[r].icone }); suite.splice(r, 1, o); aReveiller = null; }
    else { const apres = l[i - 1] && l[i + 1] ? suite.findIndex((y) => y.id === l[i - 1].id) : -1; apres >= 0 ? suite.splice(apres + 1, 0, o) : suite.push(o); }
  });
  onglets = suite;
}

function montrer() {
  const o = actuel();
  synchroniser($("#onglets"), onglets.map((x) => ({ k: String(x.id), ...x })), (x) => {
    const li = el("li", {}, el("button", { className: "touche onglet", onclick: () => choisir(li.o) }, el("span"), el("span", { className: "nom" })),
      el("button", { className: "fermer touche", title: "Fermer (Ctrl+W)", ariaLabel: "Fermer l'onglet", onclick: () => fermer(li.o) }, icone("Croix")));
    li.onauxclick = (e) => { if (e.button === 1) fermer(li.o); };
    li.firstChild.oncontextmenu = (e) => menuOnglet(e, li.o);
    return li;
  }, (li, x) => {
    li.o = x;
    const b = li.firstChild, clef = x.charge + (x.icone ?? "") + x.son + hote(x.url);
    b.ariaCurrent = String(x.id === ici);
    li.classList.toggle("dort", !!x.dort);
    li.querySelector(".nom").textContent = nomDe(x);
    b.title = x.titre ? `${x.titre}\n${x.url}` : "";
    if (li.clef !== clef) { li.clef = clef; b.firstChild.replaceWith(x.charge ? el("span", { className: "site tourne" }) : x.son ? el("span", { className: "site son" }, icone("HautParleur")) : icon(x)); }
  }).forEach((li) => venir(li, { translate: "-110% 0" }, DOUX));
  deplacerChoix();
  const u = o?.url ?? "";
  const nom = $("#adresse span");
  if (nom.textContent !== (hote(u) || "Chercher ou taper une adresse")) { nom.textContent = hote(u) || "Chercher ou taper une adresse"; if (u) venir(nom, { translate: "0 26px" }, DOUX); }
  $("#adresse").classList.toggle("vide", !u);
  $("#barre").classList.toggle("charge", !!o?.charge);
  $("#barre").classList.toggle("claire", u.startsWith("http:"));
  $("#reculer").disabled = !o?.recule;
  $("#avancer").disabled = !o?.avance;
  $("#recharger").disabled = !u;
  const rc = o?.charge ? "Croix" : "RondPoint";
  if ($("#recharger").dataset.sens !== rc) { $("#recharger").dataset.sens = rc; $("#recharger").replaceChildren(icone(rc)); }
  $("#etoile").hidden = !u;
  $("#etoile").replaceChildren(icone("Etoile", !!favori(u)));
  $("#etoile").classList.toggle("mis", !!favori(u));
  $("#envoyer").disabled = !u || !tel.connecte;
  document.title = "Navigateur for Windows";
  const maison = accueilVisible(), faute = !maison && o && !o.charge && FAUTES[o.erreur];
  if ($("#accueil").hidden === maison) { $("#accueil").hidden = !maison; if (maison) { montrerAccueil(); cascade([$("#grande"), ...$("#tuiles").children], { translate: "0 70vh" }, 22, DOUX); } }
  if ($("#erreur").hidden !== !faute) $("#erreur").hidden = !faute;
  if (faute) $("#erreur div").replaceChildren(icone(o.erreur === 11 || o.erreur === 13 ? "Site" : "Info"), el("h2", { textContent: faute[0] }), el("p", { className: "discret", textContent: faute[1].replace("$", hote(u)) }), el("button", { className: "bouton touche", textContent: "Réessayer", onclick: () => ordre("recharger", { id: ici }) }));
  if (!figee) ordre("montrer", { oui: !maison && !faute });
  teinter(o);
}
const PERDU = ["Pas de réponse", "$ ne répond pas. Vérifie ta connexion, ou réessaie dans un moment."];
const FAUTES = { 6: PERDU, 7: PERDU, 8: PERDU, 9: PERDU, 10: PERDU, 12: PERDU, 11: ["Pas de connexion", "Ce PC n'est plus relié à Internet."], 13: ["Adresse introuvable", "Aucun site ne s'appelle $. Vérifie l'orthographe."], "-1": ["Cette page s'est arrêtée", "Elle demandait peut-être trop de mémoire."] };

function choisir(o) {
  if (o.dort) { aReveiller = o.id; ici = o.id; montrer(); return ordre("nouveau", { url: o.url, oui: true }); }
  if (o.id !== ici) ordre("choisir", { id: o.id });
}
function fermer(o) {
  if (o.url) fermes.push({ url: o.url, titre: o.titre });
  if (o.dort) { onglets = onglets.filter((x) => x !== o); garder(); return montrer(); }
  // le voisin prend la place : s'il dormait, on le réveille
  const i = onglets.indexOf(o), voisin = onglets[i + 1] ?? onglets[i - 1];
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
  menuDevant(e, nomDe(o), [
    ["RondPoint", "Recharger", () => (o.dort ? choisir(o) : ordre("recharger", { id: o.id }))],
    o.url && ["Copier", "Dupliquer", () => nouveau(o.url)],
    o.url && tel.connecte && ["Telephone", "Continuer sur le téléphone", () => void envoyer(o)],
    o.son && ["Muet", "Couper le son", () => ordre("muet", { id: o.id, oui: true })],
    onglets.length > 1 && ["Moins", "Fermer les autres", () => onglets.filter((x) => x.id !== o.id).forEach(fermer)],
    ["Croix", "Fermer", () => fermer(o), true],
  ]);
}

let attenteGarder = 0;
/** Le noyau retient les onglets, pour la prochaine fois et pour le téléphone. */
function garder() {
  if (!prets) return;
  clearTimeout(attenteGarder);
  attenteGarder = setTimeout(() => {
    nav("onglets", { l: onglets.filter((o) => o.url).map(({ url, titre, icone: i }) => ({ url, titre, icone: i ?? "" })) }).catch(() => {});
    localStorage.setItem("nav-ici", actuel()?.url ?? "");
  }, 700);
}

/* ---- La couleur de la page déborde sur la liste */

const teintesPages = new Map();
function teinter(o) { $("#teinte").style.setProperty("--ambiance", o?.url && teintesPages.get(o.id) || "transparent"); }
async function mesurerTeinte(id, image) {
  const i = Object.assign(new Image(), { src: image });
  await i.decode();
  const c = Object.assign(document.createElement("canvas"), { width: 24, height: 24 }), x = c.getContext("2d", { willReadFrequently: true });
  x.drawImage(i, 0, 0, i.naturalWidth / 3, i.naturalHeight, 0, 0, 24, 24); // le côté qui touche la liste
  const d = x.getImageData(0, 0, 24, 24).data;
  let [r, g, b, n] = [0, 0, 0, 0];
  for (let k = 0; k < d.length; k += 4) { // les couleurs franches comptent plus que le blanc et le gris
    const m = Math.max(d[k], d[k + 1], d[k + 2]), s = m ? (m - Math.min(d[k], d[k + 1], d[k + 2])) / m : 0, p = 0.02 + s * s;
    r += d[k] * p; g += d[k + 1] * p; b += d[k + 2] * p; n += p;
  }
  teintesPages.set(id, `rgb(${[r, g, b].map((v) => Math.round(v / n))})`);
  teinter(actuel());
}

/* ---- La palette : une grande pièce de verre sur la page, pour chercher, aller, ou retrouver un onglet */

const palette = $("#palette"), saisie = palette.querySelector("input"), propositions = palette.querySelector("ul");
let rang = -1, ailleurs = false, vues = [], pour = null; // pour : ce qu'on avait tapé quand elles sont arrivées
async function ouvrirPalette(neuf = false) {
  if (palette.voulu) return saisie.select();
  ailleurs = neuf;
  palette.voulu = undefined;
  await figer();
  saisie.value = neuf ? "" : actuel()?.url ?? "";
  basculer(palette, true, { translate: "0 -120%", scale: ".9" }, REBOND);
  saisie.focus();
  saisie.select();
  await proposer(neuf ? "" : null);
}
async function fermerPalette() {
  if (palette.hidden) return;
  basculer(palette, false, { translate: "0 -130%" }).then(degeler);
  setTimeout(degeler, 160); // la page revient dès que le verre est en route
}
async function proposer(q = saisie.value) {
  const mots = sansAccent(q ?? "").split(/\s+/).filter(Boolean), va = (o) => mots.length && mots.every((m) => sansAccent(`${o.titre} ${o.url}`).includes(m));
  const l = [], u = q && versAdresse(q);
  if (u) l.push({ ic: "Site", titre: q.trim(), detail: "Aller à cette adresse", faire: () => aller(u, ailleurs) });
  if (q?.trim() && !/^https?:/i.test(q)) l.push({ ic: "Chercher", titre: q.trim(), detail: `Chercher avec ${cherche()[0]}`, faire: () => aller(pourChercher(q), ailleurs) });
  for (const o of onglets) if (o.id !== ici && va(o)) l.push({ page: o, titre: nomDe(o), detail: "Déjà ouvert", faire: () => choisir(o) });
  for (const o of etat.lointain) if (va(o)) l.push({ page: o, titre: nomDe(o), detail: `Sur ${tel.nom}`, faire: () => aller(o.url, ailleurs) });
  const deja = new Set(l.map((x) => x.page?.url));
  const h = await nav("proposer", { q: q ?? "", n: 8 }).catch(() => []);
  if (q !== null && q !== saisie.value) return; // on a tapé autre chose entre-temps
  for (const v of h) if (!deja.has(v.url)) l.push({ page: { ...v, icone: iconeConnue(v.url) }, titre: v.titre || hote(v.url), detail: v.url.replace(/^https?:\/\/(www\.)?/, "").replace(/\/$/, ""), faire: () => aller(v.url, ailleurs), oublier: () => nav("oublier", { url: v.url }).then(() => proposer()) });
  vues = l.slice(0, 7);
  pour = q;
  synchroniser(propositions, vues.map((x, i) => ({ k: (x.page?.url ?? x.ic) + i + x.titre, ...x })), () => el("li", { role: "option" }, el("span"), el("span", { className: "corps" }, el("b"), el("small"))), (li, x) => {
    li.firstChild.replaceWith(x.page ? icon(x.page) : el("span", { className: "site" }, icone(x.ic)));
    li.querySelector("b").textContent = x.titre;
    li.querySelector("small").textContent = x.detail;
    li.onclick = () => valider(x);
    li.onpointermove = () => viser(vues.findIndex((v) => v.titre === x.titre && v.detail === x.detail));
  });
  viser(q?.trim() ? 0 : -1); // rien n'est choisi d'avance tant qu'on n'a rien tapé
}
const iconeConnue = (u) => [...onglets, ...etat.favoris].find((o) => o.icone && hote(o.url) === hote(u))?.icone;
function viser(i) { rang = Math.max(-1, Math.min(vues.length - 1, i)); [...propositions.children].forEach((li, j) => (li.ariaSelected = String(j === rang))); }
function valider(x) { fermerPalette(); x?.faire(); }
saisie.oninput = () => proposer();
saisie.onkeydown = (e) => {
  if (e.key === "ArrowDown" || e.key === "ArrowUp") viser(rang + (e.key === "ArrowDown" ? 1 : -1));
  else if (e.key === "Enter") valider((rang < 0 || pour === saisie.value || pour === null || pour === "") && vues[rang] || (saisie.value.trim() && { faire: () => aller(versAdresse(saisie.value) ?? pourChercher(saisie.value), ailleurs) }));
  else if (e.key === "Delete" && e.shiftKey) vues[rang]?.oublier?.();
  else if (e.key === "Escape") fermerPalette();
  else return;
  e.preventDefault();
  e.stopPropagation();
};
addEventListener("pointerdown", (e) => { if (!palette.hidden && !palette.contains(e.target)) fermerPalette(); }, true);

/* ---- L'accueil */

function montrerAccueil() {
  synchroniser($("#tuiles"), etat.favoris.map((f) => ({ k: f.url, ...f })), (f) => el("button", { className: "touche tuile" }, el("span"), el("span", { className: "nom" })), (b, f) => {
    b.firstChild.replaceWith(icon(f));
    b.querySelector(".nom").textContent = f.titre || hote(f.url);
    b.onclick = () => aller(f.url);
    b.oncontextmenu = (e) => menuDevant(e, f.titre, [["Plus", "Ouvrir dans un nouvel onglet", () => nouveau(f.url)], ["Poubelle", "Retirer des favoris", () => void nav("favori", { url: f.url, oui: false }), true]]);
  });
  nav("proposer", { q: "", n: 6 }).then((h) => {
    const bloc = (titre, l, bout) => l.length ? [el("section", {}, el("h2", {}, titre, bout ?? ""), el("div", { className: "carte" }, ...l.map((p) => el("button", { className: "touche", onclick: () => aller(p.url) }, icon(p), el("span", { className: "corps" }, el("b", { textContent: p.titre || hote(p.url) }), el("small", { textContent: hote(p.url) })), p.date ? el("time", { textContent: dateCourte(p.date) }) : ""))))] : [];
    $("#suite").replaceChildren(
      ...bloc(`Ouvert sur ${tel.nom}`, tel.connecte ? etat.lointain.slice(0, 6) : []),
      ...bloc("Récemment", h.map((v) => ({ ...v, icone: iconeConnue(v.url) })), el("button", { className: "lien touche", textContent: "Tout effacer", onclick(e) { menuDevant(e, "Effacer l'historique ?", [["Retour", "Annuler", () => {}], ["Poubelle", "Effacer", () => void nav("oublier", {}).then(montrerAccueil), true]], "Les pages que tu as vues sur ce PC. Tes favoris restent."); } })));
  }).catch(() => {});
}

/* ---- Les favoris et le téléphone */

function montrerPartage() {
  synchroniser($("#favoris"), etat.favoris.slice(0, 8).map((f) => ({ k: f.url, ...f })), () => el("button", { className: "touche" }), (b, f) => {
    b.replaceChildren(icon(f));
    b.title = b.ariaLabel = f.titre || hote(f.url);
    b.onclick = (e) => (e.ctrlKey ? nouveau(f.url, false) : aller(f.url, true));
    b.oncontextmenu = (e) => menuDevant(e, f.titre, [["Poubelle", "Retirer des favoris", () => void nav("favori", { url: f.url, oui: false }), true]]);
  });
  const l = tel.connecte ? etat.lointain : [];
  $("#la-bas").hidden = !l.length;
  $("#la-bas").replaceChildren(icone("Telephone"), `Sur ${tel.nom}`);
  synchroniser($("#lointains"), l.map((p, i) => ({ k: i + p.url, ...p })), (p) => el("li", {}, el("button", { className: "touche onglet", onclick: () => nouveau(p.url) }, icon(p), el("span", { className: "nom", textContent: nomDe(p) }))), () => {});
  if (!$("#accueil").hidden) montrerAccueil();
}
async function envoyer(o = actuel()) {
  if (!o?.url) return;
  etirer($("#envoyer"), "1.25 .8");
  try { await nav("envoyer", { url: o.url, titre: o.titre }); bandeau(`C'est sur ${tel.nom}.`, 3500); } catch (e) { dire(e); }
}
async function aimer() {
  const o = actuel();
  if (!o?.url) return;
  const oui = !favori(o.url);
  etirer($("#etoile"), "1.5 .7");
  try { await nav("favori", { url: o.url, titre: o.titre, icone: o.icone ?? "", oui }); } catch (e) { dire(e); }
}

/* ---- Les boutons et les touches */

$("#reculer").onclick = () => ordre("reculer");
$("#avancer").onclick = () => ordre("avancer");
$("#recharger").onclick = () => ordre(actuel()?.charge ? "arreter" : "recharger");
$("#adresse").onclick = $("#grande").onclick = () => ouvrirPalette();
$("#adresse").oncontextmenu = (e) => menuDevant(e, "Chercher avec", Object.entries(MOTEURS).map(([k, [nom]]) => [cherche()[0] === nom ? "Valider" : "Chercher", nom, () => { etat.moteur = k; nav("moteur", { moteur: k }).catch(dire); }]));
$("#etoile").onclick = aimer;
$("#nouveau").onclick = () => ouvrirPalette(true);
$("#envoyer").onclick = () => envoyer();
function replier(oui = !document.body.classList.contains("replie")) {
  document.body.classList.toggle("replie", oui);
  localStorage.setItem("nav-replie", oui ? 1 : "");
  $("#replier").title = $("#replier").ariaLabel = oui ? "Montrer la liste (Ctrl+B)" : "Cacher la liste (Ctrl+B)";
  deplacerChoix();
}
$("#replier").onclick = () => replier();

function touche(t) {
  const i = onglets.findIndex((o) => o.id === ici), n = onglets.length;
  if (t === "nouveau") ouvrirPalette(true);
  else if (t === "adresse") ouvrirPalette();
  else if (t === "fermer") actuel() && fermer(actuel());
  else if (t === "suivant") choisir(onglets[(i + 1) % n]);
  else if (t === "precedent") choisir(onglets[(i - 1 + n) % n]);
  else if (t === "rouvrir") { const f = fermes.pop(); if (f) nouveau(f.url); }
  else if (t === "favori") aimer();
  else if (t === "liste") replier();
  else if (t === "historique") ouvrirPalette(true);
  else if (t === "plein") ordre("plein");
  else if (/^[1-9]$/.test(t)) { const o = onglets[t === "9" ? n - 1 : t - 1]; if (o) choisir(o); }
}
addEventListener("keydown", (e) => {
  const k = e.key.toLowerCase();
  const t = e.key === "F11" ? "plein" : e.ctrlKey && !e.altKey ? (k === "tab" ? (e.shiftKey ? "precedent" : "suivant") : k === "t" && e.shiftKey ? "rouvrir" : e.shiftKey ? "" : { t: "nouveau", w: "fermer", l: "adresse", k: "adresse", d: "favori", b: "liste", h: "historique" }[k] ?? (/^[1-9]$/.test(k) ? k : "")) : "";
  if (e.key === "F5" || (e.ctrlKey && k === "r")) ordre("recharger");
  else if (t) touche(t);
  else if (!e.ctrlKey && !e.altKey && !e.metaKey && e.key.length === 1 && e.key !== " " && accueilVisible() && !e.target.matches("input")) { ouvrirPalette(); saisie.value = ""; return; } // sur l'accueil, on tape sans viser
  else return;
  e.preventDefault();
});

/* ---- Ce que dit le moteur, et ce que dit le noyau */

const suite = {
  bonjour: (p) => demarrer(p.url),
  onglets(p) {
    ranger(p.l);
    if (!aReveiller) ici = p.ici || null;
    montrer();
    garder();
  },
  visite(p) { nav("visite", { url: p.url, titre: p.titre }).catch(() => {}); if (p.id === ici && !figee) setTimeout(() => ordre("couleur", { id: p.id }), 500); },
  figer: (p) => attenteImage?.(p.image),
  couleur: (p) => p.image && mesurerTeinte(p.id, p.image).catch(() => {}),
  touche: (p) => touche(p.t),
  plein: (p) => document.body.classList.toggle("plein", p.oui),
};
moteur?.addEventListener("message", (e) => suite[e.data.m]?.(e.data));

async function demarrer(url) {
  etat = await nav("etat", {}).catch(() => etat);
  const devant = localStorage.getItem("nav-ici");
  onglets = etat.session.map((p, i) => ({ ...p, id: "d" + i, dort: true }));
  prets = true;
  montrerPartage();
  if (url && versAdresse(url)) nouveau(versAdresse(url));
  else {
    const o = onglets.find((x) => x.url === devant);
    o ? choisir(o) : nouveau();
  }
  montrer();
}
ecouter("navigateur", {
  etat(e) { tel = { nom: e.nom || "ton téléphone", connecte: e.connecte }; montrerPartage(); $("#envoyer").disabled = !actuel()?.url || !tel.connecte; },
  nav(e) { etat = { ...etat, favoris: e.favoris, lointain: e.lointain, moteur: e.moteur || etat.moteur }; montrerPartage(); montrer(); },
  "nav-ouvrir": (u) => { const a = versAdresse(u); if (a) nouveau(a); },
});
if (localStorage.getItem("nav-replie")) replier(true);
place();
ordre("pret");
