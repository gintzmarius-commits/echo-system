import { $, TEINTES, api, ecouter, el, icone, synchroniser, teinteDe } from "./base.js";
import { bandeau, dateCourte, sansAccent } from "./commun.js";
import { DOUX, REBOND, SORTIE, cadre, cascade, etirer, partir, venir } from "./mouvement.js";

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

const store = $("#store"), page = $("main"), champ = $("#chercher input"), propositions = $("#chercher ul"), actions = $("#actions");
let ouvert = null; // "chercher", "actions", ou rien
function descendre(h) {
  ordre("trace", { url: "store " + h }); // TRACE
  ordre("store", { h });
  page.style.translate = `0 ${h}px`; // l'accueil descend comme une page
}
function ouvrirStore(quoi) {
  store.classList.add("la");
  for (const e of [$("#chercher"), actions]) e.hidden = e.id !== quoi;
  $("#grande").style.visibility = quoi === "chercher" ? "hidden" : ""; // c'est elle qui monte
  ouvert = quoi;
}
function fermerStore() {
  if (!ouvert) return;
  ouvert = null;
  champ.blur();
  descendre(0);
  setTimeout(() => { if (!ouvert) { store.classList.remove("la"); $("#chercher").hidden = actions.hidden = true; $("#grande").style.visibility = ""; } }, 420);
}
/** Des boutons ronds sous la rangée. lignes : [icône, texte, action, rouge]. Une action qui renvoie d'autres lignes les montre à la place. */
function montrerActions(titre, lignes) {
  ouvrirStore("actions");
  actions.replaceChildren(el("b", { textContent: titre }), el("div", {}, ...lignes.filter(Boolean).map(([ic, texte, action, rouge]) => el("button", { className: "touche" + (rouge ? " danger" : ""), onclick() {
    const suite = action();
    Array.isArray(suite) ? montrerActions(...suite) : fermerStore();
  } }, el("span", { className: "rond" }, icone(ic)), texte))));
  cascade([...actions.lastChild.children], { translate: "0 -26px", scale: ".8" }, 18, REBOND);
  descendre(actions.offsetHeight);
  actions.querySelector("button").focus({ focusVisible: false });
}
addEventListener("pointerdown", (e) => { if (ouvert && !store.contains(e.target)) { fermerStore(); if (e.target.closest("#plus, #nouveau, [aria-current=true]")) e.target.closest("button").addEventListener("click", (c) => c.stopImmediatePropagation(), { capture: true, once: true }); } }, true);
addEventListener("blur", () => setTimeout(() => document.hasFocus() || fermerStore(), 60)); // on a cliqué dans la page
addEventListener("keydown", (e) => { if (e.key === "Escape" && ouvert) { e.preventDefault(); fermerStore(); } }, true);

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
    li.classList.toggle("etroit", l < 88);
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
    el("button", { className: "etoile touche", title: "Ajouter aux favoris (Ctrl+D)", ariaLabel: "Favori", onclick: aimer }),
    el("button", { className: "fermer touche", title: "Fermer (Ctrl+W)", ariaLabel: "Fermer l'onglet", onclick: () => fermer(li.o) }, icone("Croix")),
    el("i"));
  li.onauxclick = (e) => { if (e.button === 1) fermer(li.o); };
  li.oncontextmenu = (e) => { e.preventDefault(); menuOnglet(li.o); };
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
  const nom = moi ? motsDe(x.url) || hote(x.url) || "Nouvel onglet" : nomDe(x), n = li.querySelector(".nom");
  if (n.textContent !== nom) n.textContent = nom;
  b.title = x.titre ? `${x.titre}\n${x.url}` : "";
  if (li.clef !== clef) { li.clef = clef; b.firstChild.replaceWith(x.charge && !moi ? el("span", { className: "site tourne" }) : x.son ? el("span", { className: "site son" }, icone("HautParleur")) : icon(x)); }
  const e = li.querySelector(".etoile"), f = !!favori(x.url);
  e.hidden = !moi || !x.url;
  if (e.mis !== f) { e.mis = f; e.replaceChildren(icone("Etoile", f)); e.classList.toggle("mis", f); }
}

function montrer() {
  const o = actuel(), u = o?.url ?? "";
  const avant = new Map([...liste.children].map((li) => [li.o.k ?? li.o.id, li]));
  for (const x of onglets) x.k ??= x.id;
  const neufs = synchroniser(liste, onglets, creerOnglet, habiller);
  // celui qu'on ferme rétrécit sur place pendant que les autres se rapprochent
  for (const [k, li] of avant) if (!li.isConnected && onglets.length) {
    li.classList.add("part");
    rail.append(li);
    partir(li, { scale: "0" }, SORTIE).then(() => li.remove());
  }
  if (neufs.length) liste.offsetWidth; // leur départ est posé avant leur arrivée
  aligner();
  $("#reculer").disabled = !o?.recule;
  $("#avancer").disabled = !o?.avance;
  $("#recharger").disabled = !u;
  const rc = o?.charge ? "Croix" : "RondPoint", r = $("#recharger");
  if (r.dataset.sens !== rc) { r.dataset.sens = rc; r.replaceChildren(icone(rc)); }
  $("#envoyer").disabled = !u || !tel.connecte;
  const maison = accueilVisible(), faute = !maison && o && !o.charge && FAUTES[o.erreur];
  if ($("#accueil").hidden === maison) { $("#accueil").hidden = !maison; if (maison) { montrerAccueil(); cascade([$("#grande"), ...$("#tuiles").children], { translate: "0 60vh" }, 18, DOUX); } }
  if ($("#erreur").hidden !== !faute) $("#erreur").hidden = !faute;
  if (faute) $("#erreur div").replaceChildren(icone(o.erreur === 11 || o.erreur === 13 ? "Site" : "Info"), el("h2", { textContent: faute[0] }), el("p", { className: "discret", textContent: faute[1].replace("$", hote(u)) }), el("button", { className: "bouton touche", textContent: "Réessayer", onclick: () => ordre("recharger", { id: ici }) }));
}
const PERDU = ["Pas de réponse", "$ ne répond pas. Vérifie ta connexion, ou réessaie dans un moment."];
// ces numéros-là cachent aussi la page (aVoir, dans navigateur_windows.go)
const FAUTES = { 6: PERDU, 7: PERDU, 8: PERDU, 9: PERDU, 10: PERDU, 12: PERDU, 11: ["Pas de connexion", "Ce PC n'est plus relié à Internet."], 13: ["Adresse introuvable", "Aucun site ne s'appelle $. Vérifie l'orthographe."], "-1": ["Cette page s'est arrêtée", "Elle demandait peut-être trop de mémoire."] };

function choisir(o) {
  if (o.dort) { aReveiller = o.id; ici = o.id; montrer(); return ordre("nouveau", { url: o.url, oui: true }); }
  if (o.id === ici) return;
  ici = o.id; // la rangée répond tout de suite ; le moteur suit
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
function menuOnglet(o) {
  montrerActions(nomDe(o), [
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
  const deja = new Set(l.map((x) => x.page?.url));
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
    li.onpointermove = () => viser(x.k);
  });
  viser(q?.trim() ? 0 : -1); // rien n'est choisi d'avance tant qu'on n'a rien tapé
  descendre($("#chercher").offsetHeight);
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

function montrerAccueil() {
  synchroniser($("#tuiles"), etat.favoris.map((f) => ({ ...f, k: f.url })), () => el("button", { className: "touche tuile" }, el("span"), el("span", { className: "nom" })), (b, f) => {
    b.firstChild.replaceWith(icon(f));
    b.querySelector(".nom").textContent = f.titre || hote(f.url);
    b.onclick = (e) => (e.ctrlKey ? nouveau(f.url, false) : aller(f.url));
    b.oncontextmenu = (e) => { e.preventDefault(); montrerActions(f.titre, [["Plus", "Nouvel onglet", () => nouveau(f.url)], ["Poubelle", "Retirer", () => void nav("favori", { url: f.url, oui: false }), true]]); };
  });
  nav("proposer", { q: "", n: 6 }).then((h) => {
    const bloc = (titre, l, bout) => l.length ? [el("section", {}, el("h2", {}, titre, bout ?? ""), el("div", { className: "carte" }, ...l.map((p) => el("button", { className: "touche", onclick: () => aller(p.url) }, icon(p), el("span", { className: "corps" }, el("b", { textContent: p.titre || hote(p.url) }), el("small", { textContent: hote(p.url) })), p.date ? el("time", { textContent: dateCourte(p.date) }) : ""))))] : [];
    $("#suite").replaceChildren(
      ...bloc(`Ouvert sur ${tel.nom}`, tel.connecte ? etat.lointain.slice(0, 6) : []),
      ...bloc("Récemment", h.map((v) => ({ ...v, icone: iconeConnue(v.url) })), el("button", { className: "lien touche", textContent: "Tout effacer", onclick: effacer })));
  }).catch(() => {});
}
const effacer = () => montrerActions("Effacer les pages vues sur ce PC ? Tes favoris restent.", [["Retour", "Annuler", () => {}], ["Poubelle", "Effacer", () => void nav("oublier", {}).then(montrerAccueil), true]]);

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
$("#plus").onclick = () => montrerActions("Navigateur", [
  ["Maison", "Accueil", () => nouveau()],
  ["Horloge", "Déjà vues", () => { setTimeout(() => chercher(true), 60); }],
  ["Bouclier", traqueurs() ? "Traqueurs bloqués" : "Traqueurs permis", () => { localStorage.setItem("nav-traqueurs", traqueurs() ? "non" : "oui"); ordre("traqueurs", { oui: traqueurs() }); ordre("recharger"); bandeau(traqueurs() ? "Les traqueurs et leurs pubs sont bloqués." : "Tout passe. À remettre si la page marchait déjà avant.", 5000); }],
  ["Chercher", cherche()[0], () => ["Chercher avec", Object.entries(MOTEURS).map(([k, [nom]]) => [cherche()[0] === nom ? "Valider" : "Chercher", nom, () => { etat.moteur = k; nav("moteur", { moteur: k }).catch(dire); }])]],
  ["PleinEcran", "Plein écran", () => ordre("plein")],
]);

function touche(t) {
  const i = onglets.findIndex((o) => o.id === ici), n = onglets.length;
  if (t === "nouveau" || t === "historique") chercher(true);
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
  const t = e.key === "F11" ? "plein" : e.ctrlKey && !e.altKey ? (k === "tab" ? (e.shiftKey ? "precedent" : "suivant") : k === "t" && e.shiftKey ? "rouvrir" : e.shiftKey ? "" : { t: "nouveau", w: "fermer", l: "adresse", k: "adresse", d: "favori", h: "historique" }[k] ?? (/^[1-9]$/.test(k) ? k : "")) : "";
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
for (const n of ["blur", "focus", "error", "unhandledrejection"]) addEventListener(n, (e) => ordre("trace", { url: `${n} ${document.hasFocus()} ${ouvert} ${e.message ?? e.reason ?? ""}` })); // TRACE
addEventListener("keydown", (e) => ordre("trace", { url: "touche " + e.key + " " + ouvert }), true); // TRACE
ordre("pret");
