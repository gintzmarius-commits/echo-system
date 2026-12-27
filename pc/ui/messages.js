import { $, el, api, ecouter, image, synchroniser } from "./base.js";
import { VIF, DOUX, REBOND, venir, partir, glisser, cadre, cascade, basculer, etirer } from "./mouvement.js";

let fils = [];
let contacts = null;
let actif = null; // { id, nums, nom } ; id = null pour une conversation pas encore créée
let msgs = new Map(); // clé -> message du téléphone
let locaux = []; // envois en cours ou ratés
let suite = false;
let charge = false;
let connecte = false;
const brouillons = new Map();

const vus = JSON.parse(localStorage.getItem("vus") ?? "{}");
const tel = (m, p) => api("tel/" + m, p);
const heure = new Intl.DateTimeFormat("fr", { hour: "2-digit", minute: "2-digit" });
const jourLong = new Intl.DateTimeFormat("fr", { weekday: "long", day: "numeric", month: "long" });
const etroit = matchMedia("(max-width: 640px)");
const jourCourt = new Intl.DateTimeFormat("fr", { day: "2-digit", month: "2-digit", year: "2-digit" });
const cleJour = (d) => new Date(d).toDateString();
const sansAccent = (s) => s.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
const chiffres = (s) => s.replace(/\D/g, "");
const estNumero = (s) => /^\+?[\d\s().-]{3,}$/.test(s);
// +33 6 12… et 06 12… sont le même numéro
const memeNumero = (a, b) => {
  const [x, y] = [chiffres(a), chiffres(b)];
  return x === y ? x !== "" || a === b : x.length >= 9 && y.length >= 9 && x.slice(-9) === y.slice(-9);
};

function dateCourte(d) {
  const j = cleJour(d);
  if (j === cleJour(Date.now())) return heure.format(d);
  if (j === cleJour(Date.now() - 864e5)) return "Hier";
  return jourCourt.format(d);
}
function dateSeparateur(d) {
  const j = cleJour(d);
  const jour = j === cleJour(Date.now()) ? "Aujourd'hui" : j === cleJour(Date.now() - 864e5) ? "Hier" : jourLong.format(d);
  return `${jour[0].toUpperCase()}${jour.slice(1)}, ${heure.format(d)}`;
}
const initiale = (nom) => (/\p{L}/u.test(nom[0] ?? "") ? nom[0].toUpperCase() : "#");
function pastille(e, f) {
  if (e.dataset.pour === f.nom + f.photo) return e;
  e.dataset.pour = f.nom + f.photo;
  e.textContent = initiale(f.nom);
  if (!f.photo) return e;
  const img = el("img", { src: image(f.photo), alt: "" });
  img.onload = () => e.replaceChildren(img); // l'initiale reste si la photo ne vient pas
  return e;
}

const DE_GAUCHE = { translate: "-115% 0" };
function dessinerFils() {
  const q = sansAccent($("#chercher").value.trim());
  const liste = fils.filter((f) => !q || sansAccent(f.nom).includes(q) || (chiffres(q) && f.nums.some((n) => chiffres(n).includes(chiffres(q)))));
  const ul = $("#fils");
  const premiere = !ul.children.length;
  const avant = new Map([...ul.children].map((e) => [e, cadre(e)]));
  const neufs = synchroniser(ul, liste.length || !q ? liste.map((f) => ({ k: f.id, f })) : [{ k: "rien" }],
    ({ f }) => f
      ? el("li", {}, el("button", { className: "touche" },
          el("span", { className: "pastille", ariaHidden: "true" }),
          el("span", { className: "corps" }, el("span", { className: "nom" }), el("span", { className: "extrait" })),
          el("time"), el("i")))
      : el("li", { className: "rien discret", textContent: "Aucune conversation trouvée." }),
    (li, { f }) => {
      if (!f) return;
      const b = li.firstChild;
      const nonlu = f.nonlus > 0 && f.date > (vus[f.id] ?? 0) && f.id !== actif?.id;
      b.className = "touche" + (nonlu ? " nonlu" : "");
      b.ariaCurrent = String(f.id === actif?.id);
      b.onclick = () => ouvrir(f);
      pastille(b.querySelector(".pastille"), f);
      b.querySelector(".nom").replaceChildren(f.nom, el("small", { textContent: f.app ?? "" }));
      b.querySelector(".extrait").textContent = f.extrait || "Photo ou pièce jointe";
      b.querySelector("time").textContent = dateCourte(f.date);
      b.querySelector("i").ariaLabel = nonlu ? "non lu" : "";
    });
  if (premiere) cascade(neufs.slice(0, 12), DE_GAUCHE, 32);
  else {
    for (const [e, b] of avant) if (e.isConnected) glisser(e, b); // la conversation qui remonte pousse les autres
    for (const e of neufs) venir(e, DE_GAUCHE);
  }
  deplacerChoix();
}

// Sur PC, une seule pastille glisse d'une conversation à l'autre et s'étire en route.
function deplacerChoix() {
  const c = $("#choisi");
  const li = $("#fils [aria-current=true]")?.parentElement;
  if (!li) { c.hidden = true; return; }
  const y = $("#fils").offsetTop + li.offsetTop - 2;
  const nouvelle = c.hidden;
  c.hidden = false;
  const avant = cadre(c);
  c.style.height = li.offsetHeight + "px";
  c.style.transform = `translateY(${y}px)`;
  if (nouvelle) return venir(c, { scale: ".5 0" }, REBOND);
  if (Math.abs(avant.y - cadre(c).y) < 1) return;
  glisser(c, avant, DOUX);
  c.animate([{ scale: "1 1" }, { scale: ".97 1.16", offset: 0.22 }, { scale: "1 1" }], { duration: DOUX.duration * 0.7, easing: "ease-out" });
}

async function chargerFils() {
  fils = await tel("fils");
  if (actif?.id === null && actif.nums.length) {
    // le premier SMS vient de créer la conversation
    const f = fils.find((f) => f.nums.length === 1 && !f.app && memeNumero(f.nums[0], actif.nums[0]));
    if (f) actif = { ...f };
  }
  marquerVu();
  dessinerFils();
}

function marquerVu() {
  const f = fils.find((f) => f.id === actif?.id);
  if (f && document.hasFocus()) {
    vus[f.id] = Math.max(vus[f.id] ?? 0, f.date);
    localStorage.setItem("vus", JSON.stringify(vus));
  }
}

const EN_BAS = { translate: "0 120px" };
function montrerPanneau() {
  const nouveau = actif?.id === null && !actif.nums.length;
  document.body.classList.toggle("ouvert", !!actif); // écran étroit : liste ou conversation
  $("#destinataire").hidden = !nouveau;
  $("#entete").hidden = !actif || nouveau;
  if (!nouveau) synchroniser($("#propositions"), []);
  if (!actif) return void [$("#ecrire"), $("#lecture-seule")].forEach((e) => basculer(e, false, EN_BAS));
  const groupe = actif.nums.length > 1;
  const muet = !nouveau && !actif.rep && (groupe || !estNumero(actif.nums[0] ?? ""));
  basculer($("#ecrire"), !muet, EN_BAS);
  if (muet)   $("#lecture-seule").textContent = groupe
    ? "Groupe en lecture seule. Réponds depuis Google Messages."
    : "Cet expéditeur n'accepte pas de réponse.";
  basculer($("#lecture-seule"), muet, EN_BAS);
  for (const a of $("#entete").getAnimations()) a.cancel();
  $("#titre").textContent = actif.nom;
  pastille($("#entete-pastille"), actif);
  $("#numero").textContent = groupe ? `${actif.nums.length} personnes` : actif.app || (actif.nums[0] === actif.nom ? "" : actif.nums[0] ?? "");
  $("#numero").hidden = !groupe && !actif.app;
}

function changer(cible) {
  if (actif) brouillons.set(actif.id ?? "nouveau", $("#texte").value);
  actif = cible;
  msgs = new Map();
  locaux = [];
  suite = false;
  vueDe.clear();
  vider();
  $("#texte").value = brouillons.get(cible.id ?? "nouveau") ?? "";
  montrerPanneau();
  ajusterTexte(); // après l'affichage, sinon sa hauteur vaut zéro
}
// Les bulles repartent chacune vers son bord pendant que la conversation suivante arrive.
// Sur téléphone, tout passe par la droite : la liste occupe la gauche.
const versBord = (e) => ({ translate: `${etroit.matches || e.matches(".moi, .etat") ? "" : "-"}104vw 0` });
function vider() {
  const vieux = $("#fil"), m = cadre($("main")), b = cadre(vieux);
  const neuf = el("div", { id: "fil", className: "fil" });
  vieux.replaceWith(neuf);
  if (!vieux.children.length) return;
  vieux.id = "";
  vieux.style.cssText = `left:${b.x - m.x}px;top:${b.y - m.y}px;width:${b.width}px`;
  const sortie = el("div", { className: "sortie" }, vieux);
  $("main").prepend(sortie);
  const visibles = [...vieux.children].filter((e) => { const r = cadre(e); return r.bottom > m.y && r.y < m.bottom; });
  Promise.all(visibles.map((e) => partir(e, versBord(e), etroit.matches ? DOUX : { duration: 260, easing: "cubic-bezier(.5,0,.9,.4)" }, { fill: "forwards" }))).then(() => sortie.remove());
}

async function ouvrir(f) {
  if (f.id === actif?.id) return $("#texte").focus();
  const ligne = $("#fils").connus?.get(f.id)?.querySelector(".pastille");
  const depart = cadre(ligne);
  const avant = $("#entete").hidden ? null : cadre($("#entete"));
  changer({ ...f });
  if (ligne) envol(ligne, depart, 1);
  else if (!avant) venir($("#entete"), { translate: "0 -90px" });
  marquerVu();
  dessinerFils();
  if (!etroit.matches) $("#texte").focus(); // sur téléphone, le clavier cacherait la conversation
  await charger(true);
}

// La photo quitte sa ligne et s'ouvre en pastille de verre dans l'en-tête (sens 1), ou l'inverse (sens -1).
async function envol(ligne, place, sens) {
  const h = $("#entete");
  const e = cadre(h), p = cadre($("#entete-pastille"));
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
async function fermer() {
  const id = actif.id;
  const h = $("#entete");
  const montre = !h.hidden;
  brouillons.set(id ?? "nouveau", $("#texte").value);
  $("#texte").blur();
  actif = null;
  vider();
  const d = $("#destinataire");
  if (!d.hidden) partir(d, { translate: "110vw 0" }).then(() => actif || (d.hidden = true));
  montrerPanneau();
  d.hidden = montre;
  dessinerFils();
  const ligne = $("#fils").connus.get(id)?.querySelector(".pastille");
  if (!montre || !ligne) return;
  h.hidden = false;
  const nav = $("nav"); // la liste est encore en route : viser sa place finale
  nav.style.cssText = "transition:none;translate:0";
  const place = cadre(ligne);
  nav.style.cssText = "transition:none;translate:-104%";
  nav.offsetWidth;
  nav.style.cssText = "";
  await envol(ligne, place, -1);
  if (!actif) h.hidden = true;
}

// Recharge les derniers messages, ou la page d'avant si plusAncien.
async function charger(auBout, plusAncien = false) {
  const cible = actif;
  if (!cible?.id) return;
  const avant = plusAncien ? Math.min(...[...msgs.values()].map((m) => m.date)) : 0;
  try {
    const r = await tel("messages", { fil: cible.id, avant });
    if (cible !== actif) return;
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
    // un envoi local s'efface quand le téléphone l'a enregistré
    locaux = locaux.filter((l) => {
      const m = l.etat !== "attente" && r.liste.find((m) => m.sens !== "recu" && m.texte === l.texte && !l.avant.has(m.cle));
      if (m) {
        vueDe.set(m.cle, "l" + l.no); // même bulle à l'écran, elle ne réapparaît pas
        for (const x of locaux) x.avant.add(m.cle);
      }
      return !m;
    });
    dessiner(auBout);
  } catch (e) {
    if (cible === actif && !msgs.size) $("#fil").replaceChildren(el("p", { className: "heure", textContent: e.message }));
  }
}

const vueDe = new Map();
let enBas = true;
// Clavier qui s'ouvre, fenêtre redimensionnée : le dernier message reste visible.
new ResizeObserver(() => enBas && ($("#conversation").scrollTop = $("#conversation").scrollHeight)).observe($("#conversation"));
function dessiner(auBout) {
  const c = $("#conversation");
  const fil = $("#fil");
  const colle = auBout || c.scrollHeight - c.scrollTop - c.clientHeight < 80;
  const distance = c.scrollHeight - c.scrollTop;
  if (!fil.connus) fil.replaceChildren(); // efface un message d'erreur
  const premiere = !fil.children.length;
  const ancre = [...fil.querySelectorAll(".bulle")].at(-1);
  const avant = cadre(ancre)?.y;

  const tout = [...msgs.values()].sort((a, b) => a.date - b.date || (a.cle < b.cle ? -1 : 1)).map((m) => ({ ...m, k: vueDe.get(m.cle) ?? m.cle }));
  for (const l of locaux) tout.push({ ...l, k: "l" + l.no, sens: l.etat === "rate" ? "echec" : "encours", images: [], autres: 0 });
  const n = [];
  tout.forEach((m, i) => {
    const proche = (a, b) => a && b && (a.sens === "recu") === (b.sens === "recu") && a.de === b.de && Math.abs(a.date - b.date) < 3e5;
    const debut = !proche(tout[i - 1], m);
    if (!i || m.date - tout[i - 1].date > 36e5) n.push({ k: "h" + m.k, classe: "heure", texte: dateSeparateur(m.date) });
    if (debut && m.de) n.push({ k: "d" + m.k, classe: "de", texte: m.de });
    n.push({ k: m.k, m, classe: ["bulle", m.sens === "recu" ? "recu" : "moi", m.images.length && !m.texte && !m.autres && "seule", debut && "debut", !proche(m, tout[i + 1]) && "fin"].filter(Boolean).join(" ") });
    if (m.sens === "echec") n.push({ k: "e" + m.k, classe: "etat echec", rate: m });
    else if (i === tout.length - 1 && m.sens !== "recu") n.push({ k: "etat", classe: "etat", texte: m.sens === "encours" ? "Envoi…" : "Envoyé" });
  });

  const neufs = synchroniser(fil, n, ({ m }) => (m ? bulle(m, c) : el("div")), (e, o) => {
    e.className = o.classe;
    if (o.rate) {
      e.replaceChildren((o.rate.erreur ?? "Non envoyé.") + " ", el("button", { textContent: "Renvoyer", onclick: () => { locaux = locaux.filter((l) => !o.rate.no || l.no !== o.rate.no); envoyer(o.rate.texte); } }));
    } else if (!o.m && e.textContent !== o.texte) {
      if (e.textContent) venir(e, { scale: "0" }, VIF);
      e.textContent = o.texte;
    }
  });
  c.scrollTop = colle ? c.scrollHeight : c.scrollHeight - distance;
  enBas = colle;

  if (premiere) {
    const vues = [...fil.children].slice(-14);
    vues.forEach((e, i) => venir(e, e.matches(".heure") && !etroit.matches ? { scale: "0" } : versBord(e), DOUX, { delay: (vues.length - i) * 22 }));
    return;
  }
  if (!colle || !ancre) return neufs.filter((e) => e.matches(".moi")).forEach(decoller);
  // Le fil monte d'un bloc, la nouvelle bulle le rejoint avec son propre élan.
  const monte = avant - cadre(ancre).y;
  if (monte > 0) venir(fil, { translate: `0 ${monte}px` }, DOUX, { delay: neufs.some((e) => e.matches(".moi")) ? ELAN : 0 });
  for (const e of neufs) {
    if (e.matches(".moi")) decoller(e);
    else if (e.matches(".recu")) venir(e, { scale: "0" }, REBOND, { delay: 40 });
    else venir(e, { scale: "0" }, VIF, { delay: 200 });
  }
}
const ELAN = 70; // elle file d'abord sur le côté, puis monte
// La bulle envoyée sort du champ de texte, passe sous le verre et file à sa place en courbe.
function decoller(e) {
  const b = cadre(e), champ = cadre($("#ecrire"));
  const dx = champ.x + 6 - b.x, dy = champ.y + (champ.height - b.height) / 2 - b.y;
  venir(e, { transform: `translateY(${dy}px)` }, DOUX, { delay: ELAN });
  venir(e, { translate: `${dx}px 0` }, VIF);
  etirer($("#ecrire"), "1.012 .92"); // le champ se tasse sous l'élan
}
function bulle(m, c) {
  const b = el("div");
  for (const id of m.images) {
    const img = el("img", { src: image(id), alt: "Photo", loading: "lazy" });
    img.onload = () => enBas && (c.scrollTop = c.scrollHeight);
    img.onerror = () => img.replaceWith("Photo illisible ici\n");
    b.append(img);
  }
  b.append([m.texte, m.autres && "Pièce jointe à ouvrir sur le téléphone"].filter(Boolean).join("\n"));
  b.title = heure.format(m.date);
  return b;
}

let numero = 0;
async function envoyer(texte) {
  const cible = actif;
  const l = { no: ++numero, texte, date: Date.now(), etat: "attente", avant: new Set(msgs.keys()) };
  locaux.push(l);
  dessiner(true);
  try {
    await tel("envoyer", { a: cible.nums[0], texte, fil: cible.id ?? 0 });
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

$("#ecrire").onsubmit = (e) => {
  e.preventDefault();
  const texte = $("#texte").value.trim();
  if (!texte) return;
  if (!actif.nums.length) {
    const v = $("#a").value.trim();
    if (!estNumero(v)) return $("#a").focus();
    choisir({ nom: v, num: v }, true);
  }
  $("#texte").value = "";
  brouillons.delete(actif.id ?? "nouveau");
  ajusterTexte();
  envoyer(texte);
};
function ajusterTexte() {
  const t = $("#texte");
  t.style.height = "auto";
  t.style.height = t.scrollHeight + "px";
  $("#ecrire").classList.toggle("pret", !!t.value.trim());
}
$("#texte").oninput = ajusterTexte;
$("#texte").onkeydown = (e) => {
  if (e.key === "Enter" && !e.shiftKey && !e.isComposing) {
    e.preventDefault();
    $("#ecrire").requestSubmit();
  }
};

$(".retour").onclick = fermer;
// bouton Retour d'Android
window.EchoRetour = () => (actif && etroit.matches ? (fermer(), true) : false);
$("#entete").onclick = () => {
  const n = $("#numero");
  if (!n.textContent || actif.nums.length > 1 || actif.app) return;
  const avant = cadre($("#titre"));
  n.hidden = !n.hidden;
  glisser($("#titre"), avant, REBOND);
  if (!n.hidden) venir(n, { scale: "1 0" }, REBOND);
};

/* Recherche */
$("#loupe").onclick = () => {
  const ouvre = $("nav").classList.toggle("recherche");
  $("#chercher").tabIndex = ouvre ? 0 : -1;
  if (ouvre) return $("#chercher").focus();
  $("#chercher").value = "";
  dessinerFils();
};
$("#chercher").onkeydown = (e) => e.key === "Escape" && $("#loupe").click();

/* Nouveau message */
async function nouveau() {
  if ($("nav").matches(".recherche")) return $("#loupe").click();
  if (actif?.id === null && !actif.nums.length) return $("#a").focus();
  const plus = cadre($("#nouveau"));
  changer({ id: null, nums: [], nom: "" });
  dessinerFils();
  // le bouton + s'ouvre et devient le champ « À »
  const d = $("#destinataire"), b = cadre(d);
  const reste = b.width - plus.width;
  venir(d, etroit.matches
    ? { translate: `${plus.right - b.right}px ${plus.y - b.y}px`, clipPath: `inset(4px 0 4px ${reste}px round 24px)` }
    : { translate: `${plus.x - b.x}px ${plus.y - b.y}px`, clipPath: `inset(6px ${reste}px 6px 0 round 24px)` });
  $("#a").value = "";
  proposer();
  $("#a").focus();
  contacts ??= await tel("contacts").catch(() => null);
  proposer();
}
$("#nouveau").onclick = nouveau;

let choix = 0;
function propositions() {
  const v = $("#a").value.trim();
  if (!v) return [];
  const q = sansAccent(v);
  const l = (contacts ?? []).filter((c) => sansAccent(c.nom).includes(q) || (chiffres(v).length > 2 && chiffres(c.num).includes(chiffres(v)))).slice(0, 30);
  if (estNumero(v) && !l.some((c) => memeNumero(c.num, v))) l.unshift({ nom: v, num: v });
  return l;
}
function proposer() {
  const l = propositions();
  choix = Math.min(choix, Math.max(0, l.length - 1));
  $("#a").ariaExpanded = String(l.length > 0);
  const neufs = synchroniser($("#propositions"), l.map((c, i) => ({ k: c.nom + c.num, c, i })),
    ({ c }) => el("li", { role: "option", onpointerdown: (e) => e.preventDefault(), onclick: () => choisir(c) },
      el("span", { textContent: c.nom }), el("span", { className: "discret", textContent: c.num === c.nom ? "" : c.num })),
    (li, { i }) => (li.ariaSelected = String(i === choix)));
  cascade(neufs, DE_GAUCHE, 26);
  $("#propositions [aria-selected=true]")?.scrollIntoView({ block: "nearest" });
}
function choisir(c, garderTexte = false) {
  const texte = $("#texte").value;
  const f = fils.find((f) => f.nums.length === 1 && !f.app && memeNumero(f.nums[0], c.num));
  if (f) ouvrir(f);
  else { changer({ id: null, nums: [c.num], nom: c.nom }); venir($("#entete"), { translate: "0 -90px" }); }
  if (texte && !garderTexte) $("#texte").value = texte;
  brouillons.delete("nouveau");
  $("#texte").focus();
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

$("#chercher").oninput = dessinerFils;
document.addEventListener("keydown", (e) => {
  if (e.ctrlKey && e.key === "n") { e.preventDefault(); nouveau(); }
});
$("#conversation").onscroll = async () => {
  const c = $("#conversation");
  enBas = c.scrollHeight - c.scrollTop - c.clientHeight < 80;
  if ($("#conversation").scrollTop < 200 && suite && !charge) {
    charge = true;
    await charger(false, true);
    charge = false;
  }
};

const lecture = () => {
  api("lecture", document.hasFocus()).catch(() => {});
  marquerVu(); // ne pas redessiner la liste ici : le clic qui a donné le focus serait perdu
};
addEventListener("focus", lecture);
addEventListener("blur", lecture);

/* Arrivée des événements */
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
    if (!fils.length) $("#vide").textContent = "Aucun SMS sur ce téléphone pour l'instant.";
  } catch (e) {
    bandeau(e.message);
  }
}
function bandeau(t) {
  if (t) $("#bandeau").textContent = t;
  basculer($("#bandeau"), !!t, { translate: "0 180px" });
}
ecouter("messages", {
  etat(e) {
    connecte = e.connecte;
    $("#envoyer").disabled = !connecte;
    bandeau(connecte ? "" : e.relie ? `${e.nom} n'est pas joignable. Même Wi-Fi que le PC ?` : "Relie un téléphone dans Echo-system.");
    if (!e.relie) { fils = []; actif = null; vider(); contacts = null; montrerPanneau(); dessinerFils(); }
    if (connecte) { contacts = null; toutCharger(); }
    lecture();
  },
  change: toutCharger,
  ouvrir(id) { aOuvrir = id; ouvrirDemande(); },
});
