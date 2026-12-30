import { $, api, ecouter, el, garnir, icone, synchroniser } from "./base.js";
import { AUTRE, adresse, deposer, fichiers, poids, suivreTransfert, transferer, vignette } from "./appareils.js";
import { bandeau, dateCourte, deplacerChoix, moment, sansAccent } from "./commun.js";
import { Eau } from "./eau.js";
import { ouvrirDocument, son } from "./lecteur.js";
import { menu } from "./menu.js";
import { DOUX, NET, REBOND, SORTIE, basculer, cadre, cascade, glisser, partir, venir } from "./mouvement.js";
import { ouvrirPhoto } from "./photo.js";
import { vitrer } from "./verre.js";

const APPAREILS = ["pc", "tel"];
const etat = { pc: null, tel: null, erreur: {}, nom: { pc: "Ce PC", tel: "Téléphone" }, ici: "pc" };
const dire = (e) => bandeau(e.message ?? e, 6000);
const sep = (c) => (c.includes("\\") ? "\\" : "/");
const parent = (c) => c.slice(0, c.lastIndexOf(sep(c))).replace(/^([A-Z]:)$/i, "$1\\") || "/";
const nomDe = (c) => c.split(/[\\/]/).filter(Boolean).pop() ?? c;
const GENRES = { bureau: "Ordinateur", documents: "Texte", images: "Image", videos: "Film", musique: "Musique", telechargements: "Enregistrer", disque: "Disque", telephone: "Telephone", carte: "Disque" };
const genre = (e) => (e.dossier ? "Dossier" : /^image\//.test(e.type) ? "Image" : /^video\//.test(e.type) ? "Film" : /^audio\/|ogg$/.test(e.type) ? "Musique" : /pdf|^text\/|document|word/.test(e.type) ? "Texte" : /zip|compressed|tar|rar/.test(e.type) ? "Archive" : "Fichier");
const imagee = (e) => /^(image\/(?!svg|x-icon)|video\/)/.test(e.type);
const texte = (e) => /^text\/(?!html)|json$|xml$/.test(e.type) || /\.(txt|md|csv|log|json|xml|ini)$/i.test(e.nom);

/** Ce qui s'ouvre dans cette fenêtre. Le reste va à l'appli de Windows. */
const ici = (e) => !e.dossier && (imagee(e) || texte(e) || /^audio\/|ogg$/.test(e.type));

/* ---- Les deux appareils */

const bulles = Object.fromEntries(APPAREILS.map((ou) => {
  const toile = el("canvas"), e = el("button", { className: "reserve touche", role: "tab" }, toile, vitrer(el("span", { className: "verre" })), icone(ou === "pc" ? "Ordinateur" : "Telephone"), el("b"), el("small"));
  const eau = new Eau(toile);
  e.onclick = () => { eau.remuer(.6, 1.4); choisirAppareil(ou); };
  $("#reserves").append(e);
  accueillir(e, () => ({ ou, dossier: "", nom: etat.nom[ou] }), () => { eau.remuer(.35); clearTimeout(e.attend); e.attend = setTimeout(() => e.matches(".vise") && choisirAppareil(ou, false), 650); });
  return [ou, { e, eau }];
}));

async function lireRacines(ou) {
  try {
    etat[ou] = await fichiers(ou, "racines", {});
    etat.erreur[ou] = "";
    if (ou === "pc") etat.nom.pc = "Ce PC";
  } catch (e) {
    etat[ou] = null;
    etat.erreur[ou] = e.message;
  }
  const { e, eau } = bulles[ou], r = etat[ou];
  e.querySelector("b").textContent = etat.nom[ou];
  e.querySelector("small").textContent = r ? `${poids(r.libre)} libres` : "Absent";
  e.classList.toggle("absente", !r);
  eau.remplir(r?.total ? 1 - r.libre / r.total : 0);
  if (ou === etat.ici) montrerLieux();
}
function montrerLieux() {
  const r = etat[etat.ici], p = actif();
  for (const ou of APPAREILS) bulles[ou].e.ariaSelected = String(ou === etat.ici);
  synchroniser($("#lieux"), (r?.lieux ?? []).map((l) => ({ k: etat.ici + l.chemin, ...l })), (l) => {
    const ou = etat.ici, b = el("button", { className: "touche", onclick: () => actif().aller(ou, l.chemin) }, el("span", { className: "lieu" }, icone(GENRES[l.genre] ?? "Dossier")), el("span", { className: "nom", textContent: l.nom }));
    accueillir(b, () => ({ ou, dossier: l.chemin, nom: l.nom }));
    return el("li", {}, b);
  }, (li, l) => (li.firstChild.ariaCurrent = String(p?.ou === etat.ici && p.lieu()?.chemin === l.chemin)));
  $("#absent").hidden = !!r;
  $("#absent").textContent = r ? "" : etat.erreur[etat.ici];
  deplacerChoix();
}
function choisirAppareil(ou, aller = true) {
  const change = etat.ici !== ou;
  etat.ici = ou;
  montrerLieux();
  if (change) cascade([...$("#lieux").children], { translate: (ou === "tel" ? "" : "-") + "110% 0" }, 18, NET);
  if (aller && etat[ou] && actif().ou !== ou) actif().aller(ou, depart(ou));
}
const depart = (ou) => (etat[ou].lieux.find((l) => l.genre === "telechargements") ?? etat[ou].lieux[0]).chemin;

/* ---- Prendre et lâcher */

let tenus = null; // ce qu'on traîne : { ou, l }. Au-dessus des autres fenêtres, le navigateur ne dit pas ce que c'est.
const NOTRE = "application/x-echo";
// lâché ou abandonné : plus rien n'est visé
for (const fin of ["drop", "dragend"]) addEventListener(fin, () => document.querySelectorAll(".vise").forEach((x) => { x.dedans = 0; x.classList.remove("vise"); }), true);
/** Fait d'un élément un endroit où lâcher des fichiers. cible() : { ou, dossier, nom }. */
function accueillir(e, cible, passe) {
  e.dedans = 0;
  const bon = (ev) => {
    const t = [...ev.dataTransfer.types];
    if (!t.includes(NOTRE) && !t.includes("Files")) return false;
    const c = cible();
    return c && !(tenus && c.ou === tenus.ou && (!c.dossier || tenus.l.some((x) => x.chemin === c.dossier || parent(x.chemin) === c.dossier && !ev.ctrlKey)));
  };
  e.addEventListener("dragenter", (ev) => { if (bon(ev)) { e.dedans++; e.classList.add("vise"); passe?.(); } });
  e.addEventListener("dragleave", (ev) => { if (e.dedans && --e.dedans <= 0) e.classList.remove("vise"); });
  e.addEventListener("dragover", (ev) => { if (!bon(ev)) return; ev.preventDefault(); ev.stopPropagation(); ev.dataTransfer.dropEffect = tenus && tenus.ou === cible().ou && !ev.ctrlKey ? "move" : "copy"; });
  e.addEventListener("drop", async (ev) => {
    if (!bon(ev)) return;
    ev.preventDefault();
    ev.stopPropagation();
    const c = cible(), t = tenus;
    bulles[c.ou].eau.remuer(1, 2);
    try {
      if (t) await poser(t, c, ev.ctrlKey);
      else await deposer(c.ou, ev.dataTransfer.files, c.dossier || depart(c.ou));
      relire();
    } catch (x) { dire(x); relire(); }
  });
}
/** Des fichiers t = { ou, l } vont en c. D'un appareil à l'autre c'est toujours une copie, sauf si on les a coupés. */
async function poser(t, c, copier, couper = false) {
  const chemins = t.l.map((e) => e.chemin);
  if (t.ou === c.ou) return fichiers(c.ou, "deplacer", { chemins, dossier: c.dossier || depart(c.ou), garder: copier });
  await transferer(t.ou, chemins, c.dossier);
  if (couper) await fichiers(t.ou, "supprimer", { chemins });
}
/** L'image qui suit la souris : la pile de ce qu'on emporte. */
function pile(l) {
  const e = el("div", { id: "pile" }, ...l.slice(0, 3).reverse().map((x) => apercu(actif().ou, x)), el("b", { textContent: l.length > 1 ? `${l.length} éléments` : l[0].nom }));
  document.body.append(e);
  setTimeout(() => e.remove());
  return e;
}
addEventListener("dragover", (ev) => ev.preventDefault()); // lâché à côté : la fenêtre n'ouvre pas le fichier à notre place
addEventListener("drop", (ev) => ev.preventDefault());

let presse = null; // couper ou copier : { ou, l, couper }

/* ---- Un dossier ouvert */

function apercu(ou, e) {
  const b = el("span", { className: "apercu " + genre(e).toLowerCase() }, icone(genre(e)));
  if (e.dossier) b.replaceChildren(dossierDessine());
  else {
    const ext = e.nom.match(/\.([a-z0-9]{1,5})$/i)?.[1];
    if (ext) b.append(el("em", { textContent: ext.toLowerCase() }));
    if (imagee(e) || /pdf/.test(e.type)) b.append(el("img", { loading: "lazy", draggable: false, src: vignette(ou, e), alt: "", onload: () => b.classList.add("vue"), onerror() { this.remove(); } }));
    if (/^video\//.test(e.type)) b.append(icone("LirePlein", true));
  }
  return b;
}
function dossierDessine() {
  const t = document.createElement("template");
  t.innerHTML = `<svg class="dessin" viewBox="0 0 96 80" aria-hidden="true"><path d="M8 20a10 10 0 0 1 10-10h17c4 0 6 1 9 4l4 4h30a10 10 0 0 1 10 10v30H8z" fill="url(#dos)"/><rect x="17" y="23" width="62" height="30" rx="6" fill="#fff" opacity=".86"/><path d="M6 40a12 12 0 0 1 12-12h60a12 12 0 0 1 12 12v20a14 14 0 0 1-14 14H20A14 14 0 0 1 6 60z" fill="url(#face)"/></svg>`;
  return t.content.firstChild;
}
document.body.insertAdjacentHTML("beforeend", `<svg width="0" height="0" style="position:absolute" aria-hidden="true"><linearGradient id="dos" x2="0" y2="1"><stop stop-color="#7d45fa"/><stop offset="1" stop-color="#4a20da"/></linearGradient><linearGradient id="face" x2="0" y2="1"><stop stop-color="#ecb4ff"/><stop offset=".45" stop-color="#a566ff"/><stop offset="1" stop-color="#7438f6"/></linearGradient></svg>`);

const panneaux = [];
let devant = null;
const actif = () => devant ?? panneaux[0];
const relire = () => { panneaux.forEach((p) => p.lire()); APPAREILS.forEach(lireRacines); };

class Panneau {
  constructor() {
    this.passe = [];
    this.tous = [];
    this.choisis = new Set();
    this.vue = localStorage.getItem("fichiers-vue") ?? "grille";
    this.tri = localStorage.getItem("fichiers-tri") ?? "nom";
    const b = (ic, titre, f, classe = "touche") => el("button", { className: classe, title: titre, ariaLabel: titre, onclick: f }, icone(ic));
    this.e = el("section", { className: "panneau", ariaLabel: "Dossier" },
      (this.zone = el("div", { className: "zone", tabIndex: -1 }, (this.grille = el("div", { className: "fichiers", role: "listbox", ariaMultiSelectable: "true" })), (this.rien = el("div", { className: "rien", hidden: true })))),
      el("header", {}, (this.arriere = b("Retour", "Dossier précédent (Alt+←)", () => this.reculer(), "rond verre touche")), (this.fil = el("div", { className: "fil verre", role: "navigation", ariaLabel: "Emplacement" })),
        el("div", { className: "outils verre" },
          b("NouveauDossier", "Nouveau dossier (Ctrl+Maj+N)", () => this.creer(), "touche large"),
          b("Permuter", "Trier", (ev) => menu(ev, "Trier", this.tris()), "touche large"),
          (this.bVue = b("Lignes", "Voir en liste", () => this.changerVue())),
          b("Deux", "Deux dossiers côte à côte", () => deux(), "touche deux"))),
      (this.outils = el("footer", {}, el("label", { className: "recherche verre" }, icone("Chercher"), (this.champ = el("input", { type: "search", placeholder: "Chercher ici", ariaLabel: "Chercher dans ce dossier" }))))),
      (this.gestes = el("footer", { className: "gestes verre", hidden: true })));
    this.e.querySelectorAll(".verre").forEach(vitrer);
    this.e.addEventListener("pointerdown", () => { if (devant !== this) { devant = this; panneaux.forEach((p) => p.e.classList.toggle("devant", p === this)); etat.ici = this.ou; montrerLieux(); } }, true);
    this.champ.oninput = () => { clearTimeout(this.attente); this.attente = setTimeout(() => this.chercher(), 180); };
    this.champ.onkeydown = (ev) => { if (ev.key === "Escape") { ev.stopPropagation(); this.champ.value = ""; this.champ.blur(); this.chercher(); } };
    accueillir(this.zone, () => (this.chemin ? { ou: this.ou, dossier: this.chemin, nom: "" } : null));
    this.zone.onpointerdown = (ev) => this.lasso(ev);
    this.zone.oncontextmenu = (ev) => { if (ev.target.closest(".fichier")) return; menu(ev, "Dossier", [presse && ["Ranger", `Coller ${presse.l.length > 1 ? presse.l.length + " éléments" : "« " + presse.l[0].nom + " »"}`, () => this.coller()], ["NouveauDossier", "Nouveau dossier", () => this.creer()], ["Choisi", "Tout choisir", () => this.choisir(this.vus)], ["Permuter", "Trier", () => ({ titre: "Trier", texte: "", lignes: this.tris() })]]); };
    this.changerVue(false);
  }

  tris() { return [["nom", "Par nom"], ["date", "Par date"], ["taille", "Par taille"]].map(([t, n]) => [t === this.tri ? "Valider" : "Lignes", n, () => { this.tri = t; localStorage.setItem("fichiers-tri", t); this.montrer(); }]); }
  lieu() {
    const l = etat[this.ou]?.lieux ?? [];
    return l.filter((x) => this.chemin === x.chemin || this.chemin?.startsWith(x.chemin.endsWith(sep(x.chemin)) ? x.chemin : x.chemin + sep(x.chemin))).sort((a, b) => b.chemin.length - a.chemin.length)[0];
  }

  async aller(ou, chemin, sens = 1) {
    if (sens === 1 && this.chemin) this.passe.push([this.ou, this.chemin]);
    const autre = ou !== this.ou;
    Object.assign(this, { ou, chemin });
    this.champ.value = "";
    this.trouves = null;
    this.choisis.clear();
    if (autre && this === actif()) etat.ici = ou;
    this.arriere.disabled = !this.passe.length;
    this.situer();
    if (this === actif()) montrerLieux();
    const ancienne = this.grille.cloneNode(true);
    this.grille.replaceChildren();
    this.grille.connus = null;
    this.rien.hidden = true;
    if (ancienne.children.length) { // l'ancien dossier sort d'un côté pendant que le nouveau entre de l'autre
      ancienne.classList.add("sortie");
      ancienne.style.top = -this.zone.scrollTop + "px";
      this.e.prepend(ancienne);
      partir(ancienne, { translate: `${-sens * 104}% 0` }, NET, { fill: "forwards" }).then(() => ancienne.remove());
    }
    this.zone.scrollTop = 0;
    await this.lire();
    if (this.chemin === chemin) venir(this.grille, { translate: `${sens * 104}% 0` }, NET);
  }
  reculer() { const p = this.passe.pop(); if (p) this.aller(...p, -1); }
  monter() { const l = this.lieu(); if (l && l.chemin !== this.chemin) this.aller(this.ou, parent(this.chemin), -1); }

  async lire() {
    const { ou, chemin } = this;
    try {
      const l = await fichiers(ou, "lister", { chemin });
      if (this.chemin !== chemin || this.ou !== ou) return;
      this.tous = l;
      this.montrer();
    } catch (e) {
      if (this.chemin !== chemin || this.ou !== ou) return;
      this.tous = [];
      this.montrer(e.message);
    }
  }
  async chercher() {
    const q = this.champ.value.trim();
    if (!q) { this.trouves = null; return this.montrer(); }
    try { this.trouves = await fichiers(this.ou, "chercher", { chemin: this.chemin, q }); if (this.champ.value.trim() === q) this.montrer(); } catch (e) { dire(e); }
  }

  situer() {
    const l = this.lieu(), reste = l ? this.chemin.slice(l.chemin.length).split(sep(this.chemin)).filter(Boolean) : [this.chemin];
    let c = l?.chemin ?? "";
    const morceaux = [[l?.nom ?? nomDe(this.chemin), l?.chemin ?? this.chemin], ...(l ? reste : []).map((n) => [n, (c = c.endsWith(sep(this.chemin)) ? c + n : c + sep(this.chemin) + n)])];
    const vus = morceaux.length > 3 ? [morceaux[0], ["…", morceaux.at(-3)[1]], ...morceaux.slice(-2)] : morceaux;
    this.fil.replaceChildren(icone(this.ou === "pc" ? "Ordinateur" : "Telephone"), ...vus.flatMap(([n, ch], i) => {
      const b = el("button", { textContent: n, className: "touche", onclick: () => ch !== this.chemin && this.aller(this.ou, ch, -1) });
      if (i === vus.length - 1) b.ariaCurrent = "page";
      else accueillir(b, () => ({ ou: this.ou, dossier: ch, nom: n }));
      return i ? [icone("Suivant"), b] : [b];
    }));
  }

  montrer(erreur) {
    const clef = { nom: (a, b) => a.nom.localeCompare(b.nom, "fr", { numeric: true, sensitivity: "base" }), date: (a, b) => b.date - a.date, taille: (a, b) => b.taille - a.taille }[this.tri];
    const l = (this.vus = (this.trouves ?? this.tous).toSorted((a, b) => !!b.dossier - !!a.dossier || clef(a, b)));
    const k = new Set([...this.choisis].map((e) => e.chemin));
    this.choisis = new Set(l.filter((e) => k.has(e.chemin)));
    synchroniser(this.grille, l.map((e) => ({ ...e, e, k: `${e.chemin}|${e.date}|${e.taille}` })), (o) => this.ligne(o.e), (x, o) => { x.e = o.e; x.ariaSelected = String(this.choisis.has(o.e)); });
    this.rien.hidden = !!l.length;
    this.rien.replaceChildren(icone(erreur ? "Info" : this.trouves ? "Chercher" : "Ouvert"), el("p", { textContent: erreur ?? (this.trouves ? "Rien trouvé à ce nom." : "Ce dossier est vide. Glisse des fichiers ici.") }));
    this.suivreChoix();
  }

  ligne(e) {
    const x = el("div", { className: "fichier", role: "option", draggable: true, tabIndex: -1, title: e.nom }, apercu(this.ou, e), el("span", { className: "nom", textContent: e.nom }), el("span", { className: "date", textContent: dateCourte(e.date) }), el("span", { className: "taille", textContent: e.dossier ? "" : poids(e.taille) }));
    x.onclick = (ev) => {
      if (ev.shiftKey && this.ancre) { const [a, b] = [this.vus.indexOf(this.ancre), this.vus.indexOf(x.e)].sort((p, q) => p - q); this.choisir(this.vus.slice(a, b + 1)); }
      else if (ev.ctrlKey) { this.choisis.has(x.e) ? this.choisis.delete(x.e) : this.choisis.add(x.e); this.ancre = x.e; this.suivreChoix(); }
      else { this.ancre = x.e; this.choisir([x.e]); }
    };
    x.ondblclick = () => this.ouvrir(x.e, x);
    x.oncontextmenu = (ev) => { if (!this.choisis.has(x.e)) this.choisir([x.e]); this.menu(ev, x); };
    x.ondragstart = (ev) => {
      if (!this.choisis.has(x.e)) this.choisir([x.e]);
      const l = [...this.choisis];
      tenus = { ou: this.ou, l };
      ev.dataTransfer.effectAllowed = "copyMove";
      ev.dataTransfer.setData(NOTRE, "1");
      // lâché sur le bureau ou dans l'Explorateur, Windows vient chercher le fichier ici
      if (l.length === 1 && !e.dossier) ev.dataTransfer.setData("DownloadURL", `application/octet-stream:${e.nom.replace(/[:\\/]/g, "_")}:${location.origin}${adresse(this.ou, e)}&enregistrer`);
      ev.dataTransfer.setDragImage(pile(l), 46, 40);
      document.body.classList.add("traine");
    };
    x.ondragend = () => { tenus = null; document.body.classList.remove("traine"); };
    if (e.dossier) accueillir(x, () => ({ ou: this.ou, dossier: x.e.chemin, nom: x.e.nom }));
    return x;
  }

  choisir(l) { this.choisis = new Set(l); this.suivreChoix(); }
  suivreChoix() {
    for (const x of this.grille.children) x.ariaSelected = String(this.choisis.has(x.e));
    const l = [...this.choisis], n = l.length, vers = AUTRE[this.ou], seul = n === 1 ? l[0] : null;
    const bouton = (ic, titre, f, plus = "") => el("button", { className: "touche " + plus, title: titre, onclick: f }, icone(ic), titre);
    if (n) this.gestes.replaceChildren( // vide, elle garde ce qu'elle disait le temps de descendre
      el("p", {}, el("b", { textContent: seul ? seul.nom : `${n} éléments` }), el("span", { textContent: seul?.dossier ? "Dossier" : poids(l.reduce((s, e) => s + (e.taille || 0), 0)) })),
      etat[vers] && bouton(vers === "tel" ? "Telephone" : "Ordinateur", vers === "tel" ? "Envoyer au téléphone" : "Copier sur ce PC", () => this.envoyer()) || "",
      bouton("Poubelle", "Supprimer", () => this.supprimer(), "danger"));
    // la barre du bas change de rôle : l'une descend, l'autre monte
    basculer(this.gestes, n > 0, { translate: "0 120px" });
    basculer(this.outils, !n, { translate: "0 120px" });
  }

  menu(ev, x) {
    const l = [...this.choisis], seul = l.length === 1 ? l[0] : null, vers = AUTRE[this.ou];
    menu(ev, seul?.nom ?? `${l.length} éléments`, [
      seul && [seul.dossier ? "Ouvert" : genre(seul), "Ouvrir", () => this.ouvrir(seul, x)],
      seul && ici(seul) && ["Ailleurs", "Ouvrir avec Windows", () => this.dehors(seul)],
      etat[vers] && [vers === "tel" ? "Telephone" : "Ordinateur", vers === "tel" ? "Envoyer au téléphone" : "Copier sur ce PC", () => this.envoyer()],
      ["Copier", "Copier", () => { presse = { ou: this.ou, l, couper: false }; }],
      ["Couper", "Couper", () => { presse = { ou: this.ou, l, couper: true }; }],
      seul && ["Crayon", "Renommer", () => this.renommer(seul)],
      ["Poubelle", "Supprimer", () => this.questionJeter(l), true],
    ], seul ? `${seul.dossier ? "Dossier" : poids(seul.taille)}, ${moment(seul.date).toLowerCase()}` : poids(l.reduce((s, e) => s + (e.taille || 0), 0)));
  }

  async agir(f) { try { await f(); } catch (e) { dire(e); } relire(); }
  envoyer() {
    const l = [...this.choisis], vers = AUTRE[this.ou], autre = panneaux.find((p) => p !== this && p.ou === vers);
    bulles[vers].eau.remuer(1, 2);
    return this.agir(async () => { await transferer(this.ou, l.map((e) => e.chemin), autre?.chemin ?? ""); bandeau(autre ? "C'est copié." : vers === "tel" ? "C'est dans les téléchargements du téléphone." : "C'est dans tes téléchargements.", 4000); });
  }
  questionJeter(l) {
    return { titre: l.length > 1 ? `Supprimer ces ${l.length} éléments ?` : `Supprimer « ${l[0].nom} » ?`, texte: this.ou === "pc" ? `Tu ${l.length > 1 ? "les" : "le"} retrouveras dans la corbeille de Windows.` : `${l.length > 1 ? "Ils restent" : "Il reste"} trente jours dans la corbeille de Fichiers, sur ton téléphone.`, lignes: [["Retour", "Annuler", () => {}], ["Poubelle", "Supprimer", () => void this.jeter(l), true]] };
  }
  jeter(l) {
    const partis = [...this.grille.children].filter((x) => l.includes(x.e));
    for (const x of partis) partir(x, { scale: "0" }, SORTIE, { fill: "forwards" });
    return this.agir(() => fichiers(this.ou, "supprimer", { chemins: l.map((e) => e.chemin) }));
  }
  supprimer() {
    const b = this.gestes.lastElementChild, r = cadre(b), q = this.questionJeter([...this.choisis]);
    menu({ preventDefault() {}, currentTarget: b, clientX: r.x + r.width / 2, clientY: r.y }, q.titre, q.lignes, q.texte);
  }
  coller() {
    const p = presse;
    if (!p) return;
    if (p.couper) presse = null;
    if (p.ou === this.ou && p.couper && p.l.every((e) => parent(e.chemin) === this.chemin)) return;
    return this.agir(() => poser(p, { ou: this.ou, dossier: this.chemin }, !p.couper, p.couper));
  }

  async creer() {
    try {
      const e = await fichiers(this.ou, "creer", { dossier: this.chemin, nom: "Nouveau dossier" });
      await this.lire();
      const n = this.vus.find((x) => x.chemin === e.chemin);
      if (n) { this.choisir([n]); this.renommer(n); }
    } catch (e) { dire(e); }
  }
  renommer(e) {
    const x = [...this.grille.children].find((c) => c.e === e), nom = x.querySelector(".nom");
    x.scrollIntoView({ block: "nearest" });
    const c = el("input", { className: "nom", value: e.nom, ariaLabel: "Nouveau nom", spellcheck: false });
    let fini = false;
    const finir = async (garder) => {
      if (fini) return;
      fini = true;
      c.replaceWith(nom);
      x.draggable = true;
      if (garder && c.value.trim() && c.value !== e.nom) { nom.textContent = c.value; await this.agir(() => fichiers(this.ou, "renommer", { chemin: e.chemin, nom: c.value })); }
    };
    c.onkeydown = (ev) => { ev.stopPropagation(); if (ev.key === "Enter") finir(true); if (ev.key === "Escape") finir(false); };
    c.onblur = () => finir(true);
    c.onclick = c.ondblclick = (ev) => ev.stopPropagation();
    x.draggable = false;
    nom.replaceWith(c);
    c.focus();
    c.setSelectionRange(0, e.dossier || e.nom.lastIndexOf(".") < 1 ? e.nom.length : e.nom.lastIndexOf("."));
  }

  voisines(e) {
    const l = this.vus.filter((x) => !x.dossier && imagee(x));
    const plus = (x) => ({
      source: adresse(this.ou, x), video: /^video\//.test(x.type),
      gestes: [
        etat[AUTRE[this.ou]] && [this.ou === "pc" ? "Telephone" : "Ordinateur", this.ou === "pc" ? "Envoyer au téléphone" : "Copier sur ce PC", () => this.agir(() => transferer(this.ou, [x.chemin]))],
        ["Ailleurs", "Ouvrir avec Windows", () => this.dehors(x)],
      ].filter(Boolean),
      voisine: (s) => { const v = l[l.indexOf(x) + s]; return v ? { vignette: this.image(v), nom: v.nom, plus: plus(v) } : null; },
    });
    return plus(e);
  }
  image(e) { const x = [...this.grille.children].find((c) => c.e === e); return x.querySelector("img") ?? x.querySelector(".apercu"); }

  ouvrir(e, x) {
    if (e.dossier) return this.aller(this.ou, e.chemin);
    const i = x?.querySelector("img");
    if (imagee(e) && i) return ouvrirPhoto(i, e.nom, this.voisines(e));
    const p = { id: e.chemin, nom: e.nom, type: e.type, url: adresse(this.ou, e) };
    if (ici(e)) return ouvrirDocument(p, x, { href: p.url + "&enregistrer", download: e.nom });
    return this.dehors(e);
  }
  async dehors(e) {
    if (this.ou === "tel") bandeau(`« ${e.nom} » arrive du téléphone…`);
    try { await api("ouvrir-fichier", { ou: this.ou, chemin: e.chemin }); bandeau(""); } catch (x) { dire(x); }
  }

  changerVue(changer = true) {
    if (changer) { this.vue = this.vue === "grille" ? "lignes" : "grille"; localStorage.setItem("fichiers-vue", this.vue); }
    const avant = changer ? [...this.grille.children].slice(0, 60).map((x) => [x, cadre(x)]) : [];
    this.grille.classList.toggle("lignes", this.vue === "lignes");
    this.bVue.replaceChildren(icone(this.vue === "grille" ? "Lignes" : "Grille"));
    this.bVue.title = this.bVue.ariaLabel = this.vue === "grille" ? "Voir en liste" : "Voir en grille";
    for (const [x, c] of avant) glisser(x, c, DOUX);
  }

  /** Un rectangle tiré dans le vide choisit ce qu'il touche. */
  lasso(ev) {
    if (ev.button || ev.target.closest(".fichier") || ev.offsetX > this.zone.clientWidth) return;
    if (!ev.ctrlKey) this.choisir([]);
    const b = cadre(this.zone), base = new Set(this.choisis), x0 = ev.clientX - b.x, y0 = ev.clientY - b.y + this.zone.scrollTop;
    let r = null;
    const bouger = (m) => {
      const x = Math.max(0, Math.min(m.clientX - b.x, this.zone.clientWidth - 2)), y = m.clientY - b.y + this.zone.scrollTop;
      if (!r && Math.hypot(x - x0, y - y0) < 6) return;
      if (!r) { r = el("i", { className: "lasso" }); this.zone.append(r); this.places = [...this.grille.children].map((c) => [c.e, c.offsetLeft, c.offsetTop, c.offsetWidth, c.offsetHeight]); }
      const [g, h, l, k] = [Math.min(x, x0), Math.min(y, y0), Math.abs(x - x0), Math.abs(y - y0)];
      r.style.cssText = `left:${g}px;top:${h}px;width:${l}px;height:${k}px`;
      const pris = this.places.filter(([, a, c, w, z]) => a < g + l && a + w > g && c < h + k && c + z > h).map((p) => p[0]);
      this.choisir([...base, ...pris]);
      if (m.clientY > b.bottom - 40) this.zone.scrollTop += 12;
      if (m.clientY < b.y + 90) this.zone.scrollTop -= 12;
    };
    const fin = () => { r?.remove(); removeEventListener("pointermove", bouger); removeEventListener("pointerup", fin); };
    addEventListener("pointermove", bouger);
    addEventListener("pointerup", fin);
  }
}

/** Ajoute ou retire le deuxième dossier. Il s'ouvre sur l'autre appareil. */
function deux(garder = true) {
  if (panneaux.length > 1) {
    const p = panneaux.pop(), a = cadre(panneaux[0].e);
    if (devant === p) devant = panneaux[0];
    document.body.classList.remove("double");
    partir(p.e, { translate: "104% 0" }, NET, { fill: "forwards" }).then(() => p.e.remove());
    p.e.classList.add("sort");
    etat.ici = panneaux[0].ou;
    montrerLieux();
  } else {
    const p = new Panneau(), ou = etat[AUTRE[panneaux[0].ou]] ? AUTRE[panneaux[0].ou] : panneaux[0].ou;
    panneaux.push(p);
    document.body.classList.add("double");
    $("main").insertBefore(p.e, $("#bandeau"));
    p.aller(ou, depart(ou));
    venir(p.e, { translate: "104% 0" }, NET);
  }
  panneaux.forEach((p) => p.e.classList.toggle("devant", p === actif()));
  if (garder) localStorage.setItem("fichiers-deux", panneaux.length);
}

/* ---- Le clavier */

addEventListener("keydown", (ev) => {
  const p = actif();
  if (!p || ev.target.matches("input") || !$("#photo").hidden || !$("#document").hidden) return;
  const l = [...p.choisis], c = ev.ctrlKey, i = p.vus?.indexOf(p.ancre) ?? -1;
  const pas = () => { const g = p.grille.children; let n = 1; while (n < g.length && g[n].offsetTop === g[0].offsetTop) n++; return p.vue === "lignes" ? 1 : n; };
  const vers = { ArrowRight: 1, ArrowLeft: -1, ArrowDown: pas(), ArrowUp: -pas() }[ev.key];
  if (ev.altKey && ev.key === "ArrowLeft" || ev.key === "Backspace") p.reculer();
  else if (ev.altKey && ev.key === "ArrowUp") p.monter();
  else if (vers && p.vus.length) {
    const e = p.vus[Math.max(0, Math.min(p.vus.length - 1, i < 0 ? 0 : i + vers))];
    p.ancre = e;
    p.choisir(ev.shiftKey ? [...p.choisis, e] : [e]);
    p.grille.children[p.vus.indexOf(e)].scrollIntoView({ block: "nearest" });
  } else if (ev.key === "Enter" && l.length === 1) p.ouvrir(l[0], p.grille.children[p.vus.indexOf(l[0])]);
  else if (ev.key === "Delete" && l.length) p.supprimer();
  else if (ev.key === "F2" && l.length === 1) p.renommer(l[0]);
  else if (ev.key === "F5") relire();
  else if (ev.key === "Escape") p.choisir([]);
  else if (c && ev.shiftKey && ev.code === "KeyN") p.creer();
  else if (c && ev.key === "a") p.choisir(p.vus);
  else if (c && ev.key === "f") p.champ.focus();
  else if (c && (ev.key === "c" || ev.key === "x") && l.length) presse = { ou: p.ou, l, couper: ev.key === "x" };
  else if (c && ev.key === "v") p.coller();
  else return;
  ev.preventDefault();
});

/* ---- Ce que dit le noyau */

/** Un dossier demandé par une notification ou par Galerie. « tel: » devant s'il est sur le téléphone. */
const montrerLa = (d) => (d.startsWith("tel:") ? actif().aller("tel", d.slice(4)) : actif().aller("pc", d));

let connecte = null;
ecouter("fichiers", {
  etat(e) {
    etat.nom.tel = e.nom || "Téléphone";
    bulles.tel.e.querySelector("b").textContent = etat.nom.tel;
    const o = $("#ouvert");
    o.hidden = !e.relie;
    o.ariaChecked = String(e.ouvert);
    o.querySelector("small").textContent = e.ouvert ? "Il voit Bureau, Documents, Images…" : "Il peut seulement en envoyer";
    if (connecte !== null && connecte !== e.connecte) lireRacines("tel").then(() => panneaux.forEach((p) => p.ou === "tel" && p.lire()));
    connecte = e.connecte;
  },
  transfert(a) {
    suivreTransfert(a);
    if (a.fini && a.erreur && a.erreur !== "Annulé") dire(a.erreur);
    if (a.fini) relire();
  },
  montrer: (d) => montrerLa(d),
});
$("#ouvert").onclick = () => api("ouvert", $("#ouvert").ariaChecked !== "true").catch(dire);
addEventListener("focus", () => panneaux.forEach((p) => p.lire())); // on revient : un dossier a pu changer

const ecran = $("#document").querySelector("div");
new MutationObserver(() => ecran.querySelector(".son") && ecran.classList.add("musique")).observe(ecran, { childList: true });

await Promise.all(APPAREILS.map(lireRacines));
panneaux.push(new Panneau());
$("main").insertBefore(panneaux[0].e, $("#bandeau"));
panneaux[0].e.classList.add("devant");
const voulu = new URLSearchParams(location.search).get("chemin");
if (voulu) await montrerLa(voulu);
else if (etat.pc) await panneaux[0].aller("pc", depart("pc"));
if (localStorage.getItem("fichiers-deux") === "2" && innerWidth > 900) deux(false);
