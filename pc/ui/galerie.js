import { $, api, ecouter, el, icone, synchroniser } from "./base.js";
import { AUTRE, adresse, deposer, fichiers, poids, suivreTransfert, transferer, vignette } from "./appareils.js";
import { bandeau, deplacerChoix, minuit } from "./commun.js";
import { menu } from "./menu.js";
import { DOUX, NET, SORTIE, basculer, cadre, glisser, partir, venir } from "./mouvement.js";
import { minutes, ouvrirPhoto } from "./photo.js";

const dire = (e) => bandeau(e.message ?? e, 6000);
const photos = { pc: null, tel: null }, erreur = {};
let relie = false, nomTel = "Téléphone";
let ou = localStorage.getItem("galerie-ou") ?? "tout", album = null, cote = Number(localStorage.getItem("galerie-cote") ?? 150);
let jours = [], choisis = new Set(), ancre = null;

const LISIBLES = { Camera: "Appareil photo", Screenshots: "Captures d'écran", Download: "Téléchargements", Pictures: "Images", Movies: "Vidéos" };
const nomAlbum = (n) => LISIBLES[n] ?? n;
const jourSemaine = new Intl.DateTimeFormat("fr", { weekday: "long" }), jourMois = new Intl.DateTimeFormat("fr", { day: "numeric", month: "long" }), jourAn = new Intl.DateTimeFormat("fr", { day: "numeric", month: "long", year: "numeric" }), moisAn = new Intl.DateTimeFormat("fr", { month: "long", year: "numeric" });
const maj = (s) => s[0].toUpperCase() + s.slice(1);
function nomJour(d) {
  const n = Math.round((minuit(Date.now()) - d) / 864e5);
  return n <= 0 ? "Aujourd'hui" : n === 1 ? "Hier" : n < 7 ? maj(jourSemaine.format(d)) : (new Date(d).getFullYear() === new Date().getFullYear() ? jourMois : jourAn).format(d);
}

/* ---- Lire les deux appareils */

async function lire(q) {
  let l = [];
  try {
    for (let p; !p || p.length === 400; ) {
      p = await fichiers(q, "galerie", { de: l.length, n: 400 });
      l = l.concat(p.map((e) => Object.assign(e, { ou: q })));
      if (l.length > (photos[q]?.length ?? 0) || p.length < 400) { photos[q] = l; montrer(); } // les premières tout de suite, le reste ensuite
    }
    erreur[q] = "";
  } catch (e) {
    photos[q] = null;
    erreur[q] = e.message;
    montrer();
  }
}

/* ---- La frise */

const frise = $("#frise");
const visibles = () => (ou === "tout" ? ["pc", "tel"] : [ou]).flatMap((q) => photos[q] ?? []).filter((e) => !album || e.album === album);
/** Les tuiles d'un jour ne sont fabriquées que quand il approche de l'écran. */
const veille = new IntersectionObserver((l) => { for (const x of l) if (x.isIntersecting) garnirJour(x.target); }, { root: frise, rootMargin: "900px 0px" });
let toutes = [];

function montrer() {
  toutes = visibles().sort((a, b) => b.date - a.date);
  const parJour = new Map();
  for (const e of toutes) { const d = minuit(e.date); parJour.get(d)?.push(e) ?? parJour.set(d, [e]); }
  jours = [...parJour].map(([d, l]) => ({ k: d, d, l }));
  const encore = new Set(toutes);
  choisis = new Set([...choisis].filter((e) => encore.has(e)));
  synchroniser(frise, jours, (o) => {
    const s = el("section", {}, el("h2", {}, el("span"), el("small"), el("button", { className: "touche", textContent: "Tout choisir", onclick: () => { s.o.l.forEach((e) => choisis.add(e)); suivre(); } })), el("div", { className: "tuiles" }));
    veille.observe(s);
    return s;
  }, (s, o) => {
    const change = !s.o || s.o.l.length !== o.l.length || s.o.l.some((e, i) => e.chemin !== o.l[i].chemin);
    s.o = o;
    s.querySelector("span").textContent = nomJour(o.d);
    s.querySelector("small").textContent = o.l.length;
    if (change && s.garni) { s.garni = false; garnirJour(s); }
  });
  poser();
  $("#titre b").textContent = album ? nomAlbum(album) : { tout: "Toutes les photos", pc: "Ce PC", tel: nomTel }[ou];
  $("#titre span").textContent = toutes.length ? toutes.length.toLocaleString("fr") : "";
  const manque = ou !== "tout" && erreur[ou] || !photos.pc && !photos.tel && (erreur.pc || erreur.tel);
  const vide = !toutes.length && (photos.pc || photos.tel || manque);
  $("#rien").hidden = !vide;
  if (vide) $("#rien").replaceChildren(icone(manque ? "Telephone" : "Albums"), el("p", { textContent: manque || "Aucune photo ici. Glisse des images dans cette fenêtre pour les ajouter au dossier Images." }));
  listerAlbums();
  suivre();
}
/** La hauteur de chaque jour est connue d'avance : la barre de défilement ne saute pas. */
function poser() {
  frise.style.setProperty("--cote", cote + "px");
  const large = frise.clientWidth - 28, n = Math.max(1, Math.round((large + 4) / (cote + 4))), t = (large - (n - 1) * 4) / n;
  frise.style.setProperty("--n", n);
  for (const s of frise.children) s.querySelector(".tuiles").style.minHeight = Math.ceil(s.o.l.length / n) * (t + 4) - 4 + "px";
}
new ResizeObserver(poser).observe(frise);

function garnirJour(s) {
  if (s.garni) return;
  s.garni = true;
  synchroniser(s.querySelector(".tuiles"), s.o.l.map((e) => ({ k: e.ou + e.chemin + e.date, e })), (o) => tuile(o.e), (t, o) => { t.e = o.e; t.ariaSelected = String(choisis.has(o.e)); });
}
function tuile(e) {
  const video = e.type.startsWith("video/");
  const t = el("button", { className: "tuile", draggable: true, ariaLabel: `${video ? "Vidéo" : "Photo"} du ${jourAn.format(e.date)}` },
    el("img", { loading: "lazy", draggable: false, src: vignette(e.ou, e), alt: "", onload() { this.parentElement.classList.add("vue"); }, onerror() { this.hidden = true; } }),
    video && el("span", { className: "duree" }, icone("LirePlein", true), e.duree ? minutes(e.duree / 1000) : ""),
    ou === "tout" && el("i", { title: e.ou === "pc" ? "Sur ce PC" : "Sur ton téléphone" }, icone(e.ou === "pc" ? "Ordinateur" : "Telephone")),
    el("span", { className: "coche", role: "checkbox", title: "Choisir" }, icone("Valider")));
  t.onclick = (ev) => {
    if (ev.shiftKey && ancre) { const [a, b] = [toutes.indexOf(ancre), toutes.indexOf(t.e)].sort((x, y) => x - y); toutes.slice(a, b + 1).forEach((x) => choisis.add(x)); return suivre(); }
    if (ev.ctrlKey || ev.target.closest(".coche") || choisis.size) { choisis.has(t.e) ? choisis.delete(t.e) : choisis.add(t.e); ancre = t.e; return suivre(); }
    const i = t.querySelector("img");
    if (i.naturalWidth) ouvrirPhoto(i, e.nom, autour(t.e));
  };
  t.oncontextmenu = (ev) => {
    const l = choisis.has(t.e) ? [...choisis] : [t.e];
    menu(ev, "Photo", [
      ...envois(l),
      l.length === 1 && ["Dossier", "Voir dans son dossier", () => void api("ouvrir", { app: "fichiers", chemin: (t.e.ou === "tel" ? "tel:" : "") + t.e.chemin.replace(/[\\/][^\\/]*$/, "") }).catch(dire)],
      l.length === 1 && ["Ailleurs", "Ouvrir avec Windows", () => void api("ouvrir-fichier", { ou: t.e.ou, chemin: t.e.chemin }).catch(dire)],
      ["Poubelle", "Supprimer", () => question(l), true],
    ], `${l.length > 1 ? `${l.length} photos, ` : ""}${poids(l.reduce((s, x) => s + x.taille, 0))}`);
  };
  t.ondragstart = (ev) => {
    const l = choisis.has(t.e) ? [...choisis] : [t.e];
    tenus = l;
    ev.dataTransfer.effectAllowed = "copy";
    ev.dataTransfer.setData("application/x-echo", "1");
    if (l.length === 1) ev.dataTransfer.setData("DownloadURL", `application/octet-stream:${e.nom.replace(/[:\\/]/g, "_")}:${location.origin}${adresse(e.ou, e)}&enregistrer`);
    ev.dataTransfer.setDragImage(t.querySelector("img"), 40, 40);
  };
  t.ondragend = () => { tenus = null; };
  return t;
}
let tenus = null;

/** La tuile d'une photo, même si son jour n'est pas encore fabriqué. */
function tuileDe(e) {
  const s = [...frise.children].find((x) => x.o.d === minuit(e.date));
  garnirJour(s);
  return [...s.querySelectorAll(".tuile")].find((t) => t.e === e);
}
function autour(e) {
  return {
    source: adresse(e.ou, e), video: e.type.startsWith("video/"),
    gestes: [...envois([e]), ["Poubelle", "Supprimer", async (fermer, passer) => { if (!passer(1) && !passer(-1)) await fermer(); jeter([e]); }]],
    voisine: (s) => {
      const v = toutes[toutes.indexOf(e) + s];
      if (!v) return null;
      const t = tuileDe(v);
      return { get vignette() { return t.querySelector("img"); }, nom: v.nom, get plus() { return autour(v); } };
    },
  };
}

/* ---- Agir */

/** Vers l'autre appareil, pour celles qui n'y sont pas déjà. */
function envois(l) {
  return (relie && photos.tel ? ["pc", "tel"] : []).flatMap((vers) => {
    const a = l.filter((e) => e.ou !== vers);
    return a.length ? [[vers === "tel" ? "Telephone" : "Ordinateur", vers === "tel" ? "Envoyer au téléphone" : "Copier sur ce PC", () => void envoyer(a, vers)]] : [];
  });
}
async function envoyer(l, vers) {
  try { await transferer(AUTRE[vers], l.map((e) => e.chemin)); bandeau(vers === "tel" ? "C'est dans les téléchargements du téléphone." : "C'est dans tes téléchargements.", 4000); lire(vers); } catch (e) { dire(e); }
}
const question = (l) => ({
  titre: l.length > 1 ? `Supprimer ces ${l.length} photos ?` : "Supprimer cette photo ?",
  texte: l.every((e) => e.ou === "pc") ? "Tu pourras la retrouver dans la corbeille de Windows." : l.every((e) => e.ou === "tel") ? "Elle reste trente jours dans la corbeille de Fichiers, sur ton téléphone." : "Chacune va à la corbeille de son appareil.",
  lignes: [["Retour", "Annuler", () => {}], ["Poubelle", "Supprimer", () => void jeter(l), true]],
});
async function jeter(l) {
  try {
    for (const q of ["pc", "tel"]) {
      const a = l.filter((e) => e.ou === q);
      if (!a.length) continue;
      await fichiers(q, "supprimer", { chemins: a.map((e) => e.chemin) });
      photos[q] = photos[q].filter((e) => !a.includes(e));
    }
    const partis = new Set(l);
    await Promise.all([...frise.querySelectorAll(".tuile")].filter((t) => partis.has(t.e)).map((t) => partir(t, { scale: "0" }, SORTIE, { fill: "forwards" })));
  } catch (e) { dire(e); }
  bouger(montrer);
}
/** Fait un changement, puis fait glisser les tuiles qu'on voyait vers leur nouvelle place. */
function bouger(f) {
  const h = innerHeight, avant = new Map([...frise.querySelectorAll(".tuile")].map((t) => [t, cadre(t)]).filter(([, c]) => c.bottom > 0 && c.y < h));
  f();
  for (const [t, c] of avant) if (t.isConnected) { const n = cadre(t); if (n.bottom > -200 && n.y < h + 200) glisser(t, c, NET, n.width !== c.width ? { scale: `${c.width / n.width}`, transformOrigin: "0 0" } : {}); }
}

function suivre() {
  for (const t of frise.querySelectorAll(".tuile")) t.ariaSelected = String(choisis.has(t.e));
  document.body.classList.toggle("choix", choisis.size > 0);
  const l = [...choisis], b = $("#gestes-bas");
  if (l.length) b.replaceChildren(
    el("p", {}, el("b", { textContent: l.length > 1 ? `${l.length} photos` : "1 photo" }), el("span", { textContent: poids(l.reduce((s, e) => s + e.taille, 0)) })),
    ...envois(l).map(([ic, titre, f]) => el("button", { className: "touche", onclick: f }, icone(ic), titre)),
    el("button", { className: "touche danger", onclick(ev) { const r = cadre(this), q = question([...choisis]); menu({ preventDefault() {}, currentTarget: this, clientX: r.x + r.width / 2, clientY: r.y }, q.titre, q.lignes, q.texte); } }, icone("Poubelle"), "Supprimer"),
    el("button", { className: "touche", title: "Ne plus rien choisir (Échap)", ariaLabel: "Ne plus rien choisir", onclick: () => { choisis.clear(); suivre(); } }, icone("Croix")));
  basculer(b, l.length > 0, { translate: "0 120px" });
  basculer($("#ou"), !l.length, { translate: "0 120px" });
}

/* ---- Les albums, et de quel appareil */

function listerAlbums() {
  const m = new Map();
  for (const e of (ou === "tout" ? ["pc", "tel"] : [ou]).flatMap((q) => photos[q] ?? [])) { const a = m.get(e.album); if (!a) m.set(e.album, { n: 1, e }); else { a.n++; if (e.date > a.e.date) a.e = e; } }
  const l = [{ k: "", nom: "Toutes les photos", n: [...m.values()].reduce((s, a) => s + a.n, 0), e: [...m.values()].sort((a, b) => b.e.date - a.e.date)[0]?.e }, ...[...m].sort((a, b) => b[1].n - a[1].n).map(([k, a]) => ({ k: "a" + k, album: k, nom: nomAlbum(k), ...a }))];
  synchroniser($("#albums"), l, (o) => el("li", {}, el("button", { className: "touche", onclick: () => { if (album === (o.album ?? null)) return; album = o.album ?? null; frise.scrollTop = 0; montrer(); venir(frise, { translate: "0 60vh" }, NET); } }, el("span", { className: "couverture" }), el("span", { className: "corps" }, el("span", { className: "nom", textContent: o.nom }), el("span", { className: "extrait" })))), (li, o) => {
    li.firstChild.ariaCurrent = String((o.album ?? null) === album);
    li.querySelector(".extrait").textContent = o.n.toLocaleString("fr");
    const c = li.querySelector(".couverture"), src = o.e ? vignette(o.e.ou, o.e, 128) : "";
    if (c.dataset.src !== src) { c.dataset.src = src; c.replaceChildren(src ? el("img", { src, alt: "", loading: "lazy" }) : icone("Albums")); }
  });
  deplacerChoix();
}
const choix = [["tout", "Tout", "Appareils"], ["pc", "Ce PC", "Ordinateur"], ["tel", "Téléphone", "Telephone"]];
$("#ou").append(el("i"), ...choix.map(([q, nom, ic]) => el("button", { role: "radio", className: "touche", onclick: () => { if (ou === q) return; ou = q; album = null; localStorage.setItem("galerie-ou", q); marquer(); frise.scrollTop = 0; bouger(montrer); } }, icone(ic), nom)));
function marquer() {
  const l = [...$("#ou").querySelectorAll("button")], i = choix.findIndex((c) => c[0] === ou), b = l[i], g = $("#ou i"), avant = cadre(g);
  l.forEach((x, j) => (x.ariaChecked = String(i === j)));
  g.style.cssText = `left:${b.offsetLeft}px;width:${b.offsetWidth}px`;
  if (avant.width) venir(g, { left: avant.x - cadre($("#ou")).x + "px", width: avant.width + "px" }, DOUX);
}
document.fonts.ready.then(marquer);

/* ---- La taille des photos : Ctrl et la molette, ou la réglette */

const reglette = $("#taille input");
const [PETIT, GRAND] = [84, 340];
function agrandir(v, point) {
  v = Math.max(PETIT, Math.min(GRAND, v));
  if (Math.abs(v - cote) < 1) return;
  // la photo sous la souris reste sous la souris
  const t = point && document.elementFromPoint(...point)?.closest(".tuile"), y = t && cadre(t).y;
  bouger(() => { cote = v; poser(); if (t) frise.scrollTop += cadre(t).y - y; });
  localStorage.setItem("galerie-cote", cote);
  reglette.value = (cote - PETIT) / (GRAND - PETIT);
  reglette.style.setProperty("--k", reglette.value * 100 + "%");
}
reglette.oninput = () => agrandir(PETIT + reglette.value * (GRAND - PETIT));
frise.addEventListener("wheel", (e) => { if (!e.ctrlKey) return; e.preventDefault(); agrandir(cote * Math.exp(-e.deltaY / 500), [e.clientX, e.clientY]); }, { passive: false });
reglette.value = (cote - PETIT) / (GRAND - PETIT);
reglette.style.setProperty("--k", reglette.value * 100 + "%");

/* ---- Le mois, quand on défile vite */

let fige = 0, dernier = [0, 0];
frise.addEventListener("scroll", () => {
  const n = performance.now(), v = Math.abs(frise.scrollTop - dernier[1]) / Math.max(1, n - dernier[0]);
  dernier = [n, frise.scrollTop];
  const s = [...frise.children].findLast((x) => x.offsetTop <= frise.scrollTop + 120), m = $("#mois");
  if (!s) return;
  m.textContent = maj(moisAn.format(s.o.d));
  if (v > 4 && frise.scrollHeight > innerHeight * 4) basculer(m, true, { translate: "200px 0" });
  clearTimeout(fige);
  fige = setTimeout(() => basculer(m, false, { translate: "200px 0" }), 700);
}, { passive: true });

/* ---- Lâcher des images dans la fenêtre, et le clavier */

addEventListener("dragover", (e) => e.preventDefault());
addEventListener("drop", async (e) => {
  e.preventDefault();
  if (tenus || !e.dataTransfer.files.length) return;
  const vers = ou === "tel" ? "tel" : "pc";
  try {
    const r = await fichiers(vers, "racines", {});
    await deposer(vers, [...e.dataTransfer.files].filter((f) => /^(image|video)\//.test(f.type)), r.lieux.findLast((l) => l.genre === "images").chemin);
    lire(vers);
  } catch (x) { dire(x); }
});
addEventListener("keydown", (e) => {
  if (!$("#photo").hidden) return;
  if (e.key === "Escape") { choisis.clear(); suivre(); }
  else if (e.ctrlKey && e.key === "a") { toutes.forEach((x) => choisis.add(x)); suivre(); }
  else if (e.key === "Delete" && choisis.size) $("#gestes-bas .danger").click();
  else if (e.ctrlKey && /^[+=-]$/.test(e.key)) agrandir(cote * (e.key === "-" ? 0.8 : 1.25));
  else if (e.key === "F5") { lire("pc"); lire("tel"); }
  else return;
  e.preventDefault();
});

ecouter("galerie", {
  etat(e) {
    const avant = relie;
    relie = e.connecte;
    nomTel = e.nom || "Téléphone";
    if (relie !== avant) relie ? lire("tel") : ((photos.tel = null), (erreur.tel = "Ton téléphone n'est pas là pour l'instant."), montrer());
  },
  transfert(a) { suivreTransfert(a); if (a.fini && a.erreur && a.erreur !== "Annulé") dire(a.erreur); if (a.fini && a.chemin) lire(a.vers); },
});
addEventListener("focus", () => lire("pc"));
lire("pc");
