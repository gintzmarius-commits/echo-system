import { $, el, api, ecouter, image } from "./base.js";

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
const jourLong = new Intl.DateTimeFormat("fr", { weekday: "long", day: "numeric", month: "long", year: "numeric" });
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
const initiale = (nom) => (/\p{L}/u.test(nom[0] ?? "") ? nom[0].toUpperCase() : "#");
function pastille(e, f) {
  e.textContent = initiale(f.nom);
  if (!f.photo) return e;
  const img = el("img", { src: image(f.photo), alt: "" });
  img.onload = () => e.replaceChildren(img); // l'initiale reste si la photo ne vient pas
  return e;
}

function dessinerFils() {
  const q = sansAccent($("#chercher").value.trim());
  const liste = fils.filter((f) => !q || sansAccent(f.nom).includes(q) || (chiffres(q) && f.nums.some((n) => chiffres(n).includes(chiffres(q)))));
  $("#fils").replaceChildren(
    ...liste.map((f) => {
      const nonlu = f.nonlus > 0 && f.date > (vus[f.id] ?? 0) && f.id !== actif?.id;
      const b = el("button", { className: nonlu ? "nonlu" : "", onclick: () => ouvrir(f) },
        pastille(el("span", { className: "pastille", ariaHidden: "true" }), f),
        el("span", { className: "corps" },
          el("span", { className: "nom", textContent: f.nom }),
          el("span", { className: "extrait", textContent: f.extrait || "Photo ou pièce jointe" })),
        el("time", { textContent: dateCourte(f.date) }));
      b.ariaCurrent = String(f.id === actif?.id);
      if (nonlu) b.append(el("span", { hidden: true, textContent: "non lu" }));
      return el("li", {}, b);
    }));
  if (!liste.length && q) $("#fils").append(el("li", { className: "discret", style: "padding: 10px 14px", textContent: "Aucune conversation trouvée." }));
}

async function chargerFils() {
  fils = await tel("fils");
  if (actif?.id === null && actif.nums.length) {
    // le premier SMS vient de créer la conversation
    const f = fils.find((f) => f.nums.length === 1 && memeNumero(f.nums[0], actif.nums[0]));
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

function montrerPanneau() {
  const nouveau = actif?.id === null && !actif.nums.length;
  document.body.classList.toggle("ouvert", !!actif); // écran étroit : liste ou conversation
  $("#vide").hidden = !!actif;
  $("#destinataire").hidden = !nouveau;
  $("#entete").hidden = !actif || nouveau;
  $("#conversation").hidden = !actif;
  if (!actif) return;
  const groupe = actif.nums.length > 1;
  const muet = !nouveau && !groupe && !estNumero(actif.nums[0] ?? "");
  $("#ecrire").hidden = groupe || muet;
  $("#lecture-seule").hidden = !groupe && !muet;
  $("#lecture-seule").textContent = groupe
    ? "Les groupes sont en lecture seule ici. Réponds depuis ton téléphone."
    : "Cet expéditeur n'accepte pas de réponse.";
  $("#titre").textContent = actif.nom;
  pastille($("#entete-pastille"), actif);
  $("#numero").textContent = groupe ? `${actif.nums.length} personnes` : actif.nums[0] === actif.nom ? "" : actif.nums[0] ?? "";
}

function changer(cible) {
  if (actif) brouillons.set(actif.id ?? "nouveau", $("#texte").value);
  actif = cible;
  msgs = new Map();
  locaux = [];
  suite = false;
  $("#texte").value = brouillons.get(cible.id ?? "nouveau") ?? "";
  montrerPanneau();
  ajusterTexte(); // après l'affichage, sinon sa hauteur vaut zéro
  dessiner(true);
}

async function ouvrir(f) {
  if (f.id === actif?.id) return $("#texte").focus();
  changer({ ...f });
  marquerVu();
  dessinerFils();
  $("#texte").focus();
  await charger(true);
}

// Recharge les derniers messages, ou la page d'avant si plusAncien.
async function charger(auBout, plusAncien = false) {
  const cible = actif;
  if (!cible?.id) return dessiner(auBout);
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
      if (m) for (const x of locaux) x.avant.add(m.cle);
      return !m;
    });
    dessiner(auBout);
  } catch (e) {
    if (cible === actif && !msgs.size) $("#conversation").replaceChildren(el("p", { className: "jour", textContent: e.message }));
  }
}

function dessiner(auBout) {
  const c = $("#conversation");
  const colle = auBout || c.scrollHeight - c.scrollTop - c.clientHeight < 80;
  const distance = c.scrollHeight - c.scrollTop;
  const liste = [...msgs.values()].sort((a, b) => a.date - b.date || (a.cle < b.cle ? -1 : 1));
  const tout = [...liste, ...locaux.map((l) => ({ ...l, cle: "", sens: l.etat === "rate" ? "echec" : "encours", images: [], autres: 0 }))];
  const n = [];
  tout.forEach((m, i) => {
    const p = tout[i - 1];
    const s = tout[i + 1];
    const proche = (a, b) => a && b && (a.sens === "recu") === (b.sens === "recu") && a.de === b.de && Math.abs(a.date - b.date) < 3e5 && cleJour(a.date) === cleJour(b.date);
    if (!p || cleJour(p.date) !== cleJour(m.date)) n.push(el("div", { className: "jour", textContent: cleJour(m.date) === cleJour(Date.now()) ? "Aujourd'hui" : jourLong.format(m.date) }));
    const debut = !proche(p, m);
    const fin = !proche(m, s);
    if (debut && m.de) n.push(el("div", { className: "de", textContent: m.de }));
    const b = el("div", { className: ["bulle", m.sens === "recu" ? "recu" : "moi", m.sens === "encours" && "encours", debut && "debut", fin && "fin", m.images.length && "photo"].filter(Boolean).join(" ") });
    for (const id of m.images) {
      const img = el("img", { src: image(id), alt: "Photo", loading: "lazy" });
      img.onload = () => colle && (c.scrollTop = c.scrollHeight);
      img.onerror = () => img.replaceWith(el("span", { className: "t", textContent: "Photo illisible ici" }));
      b.append(img);
    }
    const texte = [m.texte, m.autres && "Pièce jointe à ouvrir sur le téléphone"].filter(Boolean).join("\n");
    if (texte) b.append(el("span", { className: "t", textContent: texte }));
    n.push(b);
    if (m.sens === "echec") {
      const r = el("div", { className: "rate" }, m.erreur ?? "Non envoyé.", " ");
      r.append(el("button", { textContent: "Renvoyer", onclick: () => { locaux = locaux.filter((l) => l.no !== m.no || !m.no); envoyer(m.texte); } }));
      n.push(r);
    } else if (fin) {
      n.push(el("div", { className: "heure" + (m.sens === "recu" ? "" : " droite"), textContent: m.sens === "encours" ? "Envoi…" : heure.format(m.date) }));
    }
  });
  c.replaceChildren(...n);
  c.scrollTop = colle ? c.scrollHeight : c.scrollHeight - distance;
}

let numero = 0;
async function envoyer(texte) {
  const cible = actif;
  const l = { no: ++numero, texte, date: Date.now(), etat: "attente", avant: new Set(msgs.keys()) };
  locaux.push(l);
  dessiner(true);
  try {
    await tel("envoyer", { a: cible.nums[0], texte });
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
}
$("#texte").oninput = ajusterTexte;
$("#texte").onkeydown = (e) => {
  if (e.key === "Enter" && !e.shiftKey && !e.isComposing) {
    e.preventDefault();
    $("#ecrire").requestSubmit();
  }
};

for (const b of document.querySelectorAll(".retour")) b.onclick = () => {
  brouillons.set(actif.id ?? "nouveau", $("#texte").value);
  actif = null;
  montrerPanneau();
  dessinerFils();
};

/* Nouveau message */
async function nouveau() {
  changer({ id: null, nums: [], nom: "" });
  dessinerFils();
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
  $("#propositions").replaceChildren(...l.map((c, i) => {
    const li = el("li", { role: "option", ariaSelected: String(i === choix), onmousedown: (e) => { e.preventDefault(); choisir(c); } },
      el("span", { textContent: c.nom }), el("span", { className: "discret", textContent: c.num === c.nom ? "" : c.num }));
    return li;
  }));
  $("#propositions [aria-selected=true]")?.scrollIntoView({ block: "nearest" });
}
function choisir(c, garderTexte = false) {
  const texte = $("#texte").value;
  const f = fils.find((f) => f.nums.length === 1 && memeNumero(f.nums[0], c.num));
  $("#propositions").replaceChildren();
  if (f) ouvrir(f);
  else changer({ id: null, nums: [c.num], nom: c.nom });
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
    if (!fils.length) $("#vide-texte").textContent = "Aucun SMS sur ce téléphone pour l'instant.";
  } catch (e) {
    bandeau(e.message);
  }
}
function bandeau(t) {
  $("#bandeau").textContent = t;
  $("#bandeau").hidden = !t;
}
ecouter("messages", {
  etat(e) {
    connecte = e.connecte;
    $("#envoyer").disabled = !connecte;
    bandeau(connecte ? "" : e.relie ? `${e.nom} n'est pas joignable. Vérifie que le PC et le téléphone sont sur le même Wi-Fi.` : "Aucun téléphone relié. Ouvre Echo-system pour en ajouter un.");
    if (!e.relie) { fils = []; actif = null; contacts = null; montrerPanneau(); dessinerFils(); }
    if (connecte) { contacts = null; toutCharger(); }
    lecture();
  },
  change: toutCharger,
  ouvrir(id) { aOuvrir = id; ouvrirDemande(); },
});
