// Téléphone for Windows : le journal du téléphone, un clavier, et l'appel mené d'ici.
import { $, ecouter, el, icone, pastille, synchroniser, teinteDe } from "./base.js";
import { DOUX, REBOND, basculer, cascade, venir } from "./mouvement.js";
import { DE_GAUCHE, appeler, bandeau, chiffres, correspond, dateCourte, deplacerChoix, direEtat, etroit, joliNumero, moment, sansAccent, tel } from "./commun.js";
import { fermerContact, ouvrirContact } from "./contact.js";
import { habiller } from "./allure.js";
import { vitrer } from "./verre.js";

const duree = (s) => { const [h, m] = [Math.floor(s / 3600), Math.floor(s / 60) % 60]; return h ? `${h} h ${String(m).padStart(2, "0")}` : m ? `${m} min${m < 10 && s % 60 ? ` ${s % 60} s` : ""}` : `${s} s`; };

/* ---- Le journal */

let journal = [], contacts = [], manques = false, choix = null;
// Les numéros de CallLog.Calls.TYPE, dans Android.
const SENS = { 1: ["Recu", "Entrant"], 2: ["Emis", "Sortant"], 3: ["Manque", "Manqué"], 4: ["Messagerie", "Message vocal"], 5: ["Manque", "Refusé"], 6: ["Manque", "Bloqué"], 7: ["Recu", "Pris sur un autre appareil"] };
const nomDe = (a) => a.nom || (a.num ? joliNumero(a.num) : "Numéro masqué");

function ligne() {
  return el("li", {}, el("button", { className: "touche" }, el("span", { className: "pastille", ariaHidden: "true" }), el("span", { className: "corps" }, el("span", { className: "nom" }), el("span", { className: "extrait" })), el("time")),
    el("button", { className: "vers touche" }, icone("Appeler")));
}
function remplir(li, k, p, ic, detail, date) {
  const [b, vers] = li.children, nom = nomDe(p);
  pastille(b.querySelector(".pastille"), p.num ? nom : "", p.photo);
  b.querySelector(".nom").textContent = p.nombre > 1 ? `${nom} (${p.nombre})` : nom;
  b.querySelector(".extrait").replaceChildren(...[ic && icone(ic), detail].filter(Boolean));
  b.querySelector("time").textContent = date ? dateCourte(date) : "";
  b.title = date ? moment(date) : "";
  b.ariaCurrent = String(k === choix);
  b.onclick = () => choisir(k, { num: p.num, nom, photo: p.photo });
  li.classList.toggle("manque", p.type === 3);
  vers.hidden = !p.num;
  vers.title = vers.ariaLabel = `Appeler ${nom}`;
  vers.onclick = () => appeler(p.num);
}
function dessiner() {
  const q = $("#chercher").value.trim(), voulu = correspond(q);
  const l = journal.filter((a) => (!manques || a.type === 3) && voulu({ nom: nomDe(a), nums: [a.num] }));
  const ul = $("#journal"), premiere = !ul.children.length;
  const neufs = synchroniser(ul, l.map((a) => ({ k: a.id, a })), ligne, (li, { k, a }) => {
    const [ic, mot] = SENS[a.type] ?? SENS[1];
    remplir(li, k, a, ic, a.duree ? `${mot}, ${duree(a.duree)}` : mot, a.date);
  });
  if (premiere) cascade(neufs.slice(0, 12), DE_GAUCHE, 30);
  // une recherche trouve aussi ceux qu'on n'a jamais appelés
  const t = q ? contacts.filter(voulu).flatMap((p) => p.nums.map((num) => ({ ...p, num }))).slice(0, 30) : [];
  $("#dans").hidden = !t.length;
  synchroniser($("#trouves"), t.map((p) => ({ k: p.id + p.num, p })), ligne, (li, { k, p }) => remplir(li, k, p, null, joliNumero(p.num)));
  $("#rien").hidden = l.length + t.length > 0;
  $("#rien").textContent = q ? "Rien trouvé." : manques ? "Aucun appel manqué." : "Aucun appel.";
  deplacerChoix();
}
const [tous, seulsManques] = $("#filtre").querySelectorAll("button");
for (const b of [tous, seulsManques]) b.onclick = () => {
  manques = b === seulsManques;
  $("#filtre").classList.toggle("manques", manques);
  tous.ariaPressed = String(!manques);
  seulsManques.ariaPressed = String(manques);
  dessiner();
};
$("#chercher").oninput = dessiner;
$("#chercher").onkeydown = (e) => { if (e.key === "Escape") { e.target.value = ""; dessiner(); } };
function choisir(k, p) {
  if (!p.num) return;
  choix = choix === k ? null : k;
  document.body.classList.add("ouvert");
  ouvrirContact(p);
  dessiner();
}
// Le volet se ferme aussi de lui-même : sa ligne n'est plus choisie.
new MutationObserver(() => { if ($("#contact").hidden && choix !== null) { choix = null; dessiner(); } }).observe($("#contact"), { attributeFilter: ["hidden"] });

/* ---- Le clavier */

const TOUCHES = [["1", ""], ["2", "ABC"], ["3", "DEF"], ["4", "GHI"], ["5", "JKL"], ["6", "MNO"], ["7", "PQRS"], ["8", "TUV"], ["9", "WXYZ"], ["*", ""], ["0", "+"], ["#", ""]];
for (const [boite, clic] of [[$("#clavier .touches"), taper], [$("#appel .touches"), (t) => tel("touche", { t }).catch(dire)]])
  boite.append(...TOUCHES.map(([t, l]) => vitrer(el("button", { className: "verre touche", onclick: () => clic(t), oncontextmenu: (e) => { if (t === "0") { e.preventDefault(); clic("+"); } } }, t, el("small", { textContent: l })))));
// Inès devient 4637 : le nom tapé avec les lettres des touches.
const t9 = (nom) => sansAccent(nom).replace(/[a-z]/g, (c) => "22233344455566677778889999"[c.charCodeAt(0) - 97]);

let numero = "";
const dire = (e) => bandeau(e.message, 6000);
function taper(t) { ecrire(numero + t); venir($("#numero"), { scale: "1.04 .94" }, REBOND); }
function ecrire(n) {
  numero = n.slice(0, 30);
  const o = $("#numero"), c = chiffres(numero);
  o.textContent = /^0\d{0,9}$/.test(numero) ? numero.match(/\d{1,2}/g).join(" ") : numero;
  o.classList.toggle("long", numero.length > 15);
  $("#effacer").style.visibility = numero ? "" : "hidden";
  const p = c.length > 1 && contacts.find((p) => p.nums.length && (p.nums.some((x) => chiffres(x).includes(c.replace(/^0/, ""))) || (" " + t9(p.nom)).includes(" " + c)));
  if (p) {
    pastille($("#qui .pastille"), p.nom, p.photo);
    $("#qui .nom").textContent = p.nom;
    $("#qui .discret").textContent = joliNumero(p.nums[0]);
    $("#qui").onclick = () => ecrire(p.nums[0]);
  }
  basculer($("#qui"), !!p, { translate: "0 -90px" }, REBOND);
}
$("#effacer").onclick = () => ecrire(numero.slice(0, -1));
$("#lancer").onclick = () => {
  const dernier = journal.find((a) => a.type === 2 && a.num);
  if (!numero) return dernier && ecrire(dernier.num); // comme sur le téléphone : le dernier numéro composé revient
  appeler(numero);
};
$("#composer").onclick = () => { fermerContact(); document.body.classList.add("ouvert"); if (!etroit.matches) cascade([...document.querySelectorAll("#clavier .touches button")], { scale: ".6" }, 14, REBOND); };
$("#retour").onclick = () => { fermerContact(); document.body.classList.remove("ouvert"); };
addEventListener("keydown", (e) => {
  if (e.target.matches("input, textarea") || e.ctrlKey && e.key !== "f") return;
  if (e.ctrlKey) { e.preventDefault(); return $("#chercher").select(); }
  if (!$("#appel").hidden) { if (/^[\d*#]$/.test(e.key)) tel("touche", { t: e.key }).catch(dire); return; }
  if (/^[\d*#+]$/.test(e.key)) { document.activeElement.blur(); taper(e.key); } // sinon Entrée toucherait le bouton resté actif
  else if (e.key === "Backspace") ecrire(numero.slice(0, -1));
  else if (e.key === "Enter" && numero && !e.target.matches("button")) appeler(numero);
});
addEventListener("paste", (e) => {
  if (e.target.matches?.("input, textarea")) return;
  const n = e.clipboardData.getData("text").replace(/[^\d+*#]/g, "");
  if (n) ecrire(n);
});

/* ---- L'appel en cours */

const VERT = { couleur: 6, fond: "courbes" };
habiller(VERT, 0);
let appel = null, debut = 0, fin = 0, sons = {};
const pousse = { translate: "0 110%" }, tombe = { translate: "0 -110%" };
function montrerAppel(a) {
  sons = a;
  $("#defaut").hidden = a.defaut;
  $("#appel").classList.toggle("simple", !a.defaut); // vu de loin, l'appel se prend et se raccroche, c'est tout
  // Un appel mené sur le téléphone reste là-bas. Seule la sonnerie est commune.
  const l = a.liste.filter((x) => a.pc !== false || x.etat === "sonne"), c = l.find((x) => x.etat === "sonne") ?? l.find((x) => x.etat !== "pause") ?? l[0], avant = appel, boite = $("#appel");
  appel = c ?? null;
  if (c) {
    clearTimeout(fin);
    debut = Date.now() - c.depuis;
    boite.classList.remove("fini");
    boite.classList.toggle("sonne", c.etat === "sonne");
    pastille(boite.querySelector(".pastille"), c.nom, c.photo);
    boite.querySelector("h2").textContent = c.nom;
    $("#raccrocher span + span").textContent = c.etat === "sonne" ? "Refuser" : "Raccrocher";
    const autre = l.find((x) => x !== c);
    boite.dataset.autre = autre ? ` · ${autre.nom} ${autre.etat === "pause" ? "en attente" : "aussi en ligne"}` : "";
    for (const [ordre, oui] of [["micro", a.muet], ["hautparleur", a.hautparleur]]) boite.querySelector(`[data-ordre=${ordre}]`).ariaPressed = String(oui);
    const micro = boite.querySelector("[data-ordre=micro] .rond");
    micro.replaceChildren(icone(a.muet ? "MicroCoupe" : "Micro"));
    if (!avant) {
      bandeau("");
      fermerContact();
      document.body.classList.add("ouvert");
      basculer($("#clavier"), false, pousse);
      basculer(boite, true, tombe, DOUX);
      habiller({ couleur: teinteDe(c.nom), fond: "courbes" }, -1);
    }
    battre();
  } else if (avant) {
    boite.classList.add("fini");
    boite.classList.remove("sonne", "tapant");
    boite.querySelector("[data-ordre=touches]").ariaPressed = "false";
    $("#etat").textContent = a.liste.length ? "Pris sur le téléphone" : "Appel terminé";
    fin = setTimeout(() => {
      basculer(boite, false, tombe);
      basculer($("#clavier"), true, pousse, DOUX);
      habiller(VERT, 1);
      ecrire("");
    }, 1300);
  }
}
function battre() {
  if (!appel) return;
  const s = Math.max(0, Math.floor((Date.now() - debut) / 1000)), deux = (n) => String(n).padStart(2, "0");
  $("#etat").textContent = ({ sonne: "Appel entrant", appelle: "Appel…", pause: "En attente", ligne: "Appel en cours" }[appel.etat] ?? (s >= 3600 ? Math.floor(s / 3600) + ":" + deux(Math.floor(s / 60) % 60) : Math.floor(s / 60)) + ":" + deux(s % 60)) + $("#appel").dataset.autre;
}
setInterval(battre, 500);
const ordonner = (m, p = {}) => tel(m, p).catch(dire);
// Relié en mains libres, le PC porte le son de l'appel : on peut alors le rendre au téléphone.
function direMains(m) {
  $("[data-ordre=reprendre]").hidden = !m.relie;
  $("[data-ordre=hautparleur]").hidden = m.relie;
  $("#ou").textContent = m.son === "pc" ? "Tu parles et tu entends sur ce PC." : m.relie ? "Le son arrive sur ce PC." : "Tu parles et tu entends sur ton téléphone.";
}
$("#raccrocher").onclick = () => ordonner("raccrocher");
$("#repondre").onclick = () => ordonner("repondre");
for (const b of document.querySelectorAll("[data-ordre]")) b.onclick = () => {
  if (b.dataset.ordre === "micro") ordonner("micro", { coupe: !sons.muet });
  else if (b.dataset.ordre === "reprendre") ordonner("reprendre");
  else if (b.dataset.ordre === "hautparleur") ordonner("hautparleur", { oui: !sons.hautparleur });
  else {
    b.ariaPressed = String($("#appel").classList.toggle("tapant"));
    cascade([...document.querySelectorAll("#appel .touches button")], { scale: "0" }, 14, REBOND);
  }
};

/* ---- Arrivée des événements */

async function charger() {
  try {
    [journal, contacts] = await Promise.all([tel("journal"), tel("contacts").catch(() => [])]);
    dessiner();
  } catch (e) { dire(e); }
}
ecouter("telephone", {
  etat(e) {
    direEtat(e);
    direMains(e.mains);
    if (!e.relie) { journal = []; contacts = []; dessiner(); }
    if (e.connecte) { charger(); tel("appels").then(montrerAppel, () => {}); }
    else if (appel) montrerAppel({ ...sons, liste: [] });
  },
  appels: montrerAppel,
  journal: charger,
  mains: direMains,
  change: charger,
});
ecrire(new URLSearchParams(location.search).get("num") ?? "");
