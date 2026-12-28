// Contacts for Windows : le répertoire du téléphone, à lire et à modifier.
import { $, ecouter, el, pastille, synchroniser, teinteDe } from "./base.js";
import { NET, cascade, venir } from "./mouvement.js";
import { DE_GAUCHE, bandeau, correspond, deplacerChoix, direEtat, etroit, sansAccent, tel } from "./commun.js";
import { creerContact, fermerContact, hote, ouvrirContact } from "./contact.js";
import { habiller } from "./allure.js";

let gens = [], lu = "", choix = null; // choix : la clé de la ligne ouverte
let connecte = false;
const lettre = (nom) => sansAccent(nom.trimStart())[0]?.toUpperCase().match(/[A-Z]/)?.[0] ?? "#";

function lignes() {
  const q = $("#chercher").value.trim(), l = gens.filter(correspond(q)), favoris = q ? [] : l.filter((p) => p.favori);
  const n = favoris.length ? [{ k: "favoris", titre: "Favoris" }, ...favoris.map((p) => ({ k: "f" + p.id, p }))] : [];
  let avant = "";
  for (const p of l) {
    const x = lettre(p.nom);
    if (!q && x !== avant) n.push({ k: "=" + x, titre: (avant = x) });
    n.push({ k: p.id, p });
  }
  return n;
}
function dessiner() {
  const ul = $("#gens"), premiere = !ul.children.length, n = lignes();
  const neufs = synchroniser(ul, n,
    ({ titre }) => (titre ? el("li", { className: "lettre", textContent: titre }) : el("li", {}, el("button", { className: "touche seul" }, el("span", { className: "pastille", ariaHidden: "true" }), el("span", { className: "nom" })))),
    (li, { k, p }) => {
      if (!p) return;
      const b = li.firstChild;
      b.onclick = () => ouvrir(k, p);
      b.ariaCurrent = String(k === choix);
      pastille(b.firstChild, p.nom, p.photo);
      b.lastChild.textContent = p.nom;
    });
  if (premiere) cascade(neufs.slice(0, 16), DE_GAUCHE, 26);
  $("#rien").hidden = n.length > 0 || !gens.length;
  deplacerChoix();
}
// La page suit l'ordre de la liste : vers le bas, tout monte ; vers le haut, tout descend.
function sensVers(k) {
  const l = lignes().map((o) => o.k);
  return etroit.matches ? 0 : l.indexOf(k) < l.indexOf(choix) ? -1 : 1;
}
function ouvrir(k, p) {
  const sens = sensVers(k);
  choix = k;
  document.body.classList.add("ouvert");
  habiller({ couleur: teinteDe(p.nom), fond: "courbes" }, sens);
  ouvrirContact({ id: p.id, nom: p.nom, photo: p.photo, num: p.nums[0] }, sens);
  dessiner();
}
function nouveau() {
  const sens = etroit.matches ? 0 : -1;
  choix = null;
  document.body.classList.add("ouvert");
  habiller({ couleur: 0, fond: "courbes" }, sens);
  creerContact(sens);
  dessiner();
}
function fermer() {
  choix = null;
  document.body.classList.remove("ouvert");
  dessiner();
  setTimeout(() => { if (document.body.matches(".ouvert")) return; fermerContact(); habiller(null, 0); }, etroit.matches ? NET.duration : 0);
}
$("#retour").onclick = fermer;
$("#nouveau").onclick = nouveau;
hote.change = async (f) => {
  if (!f) fermer();
  await charger();
  if (f && gens.some((p) => p.id === f.id)) { if (choix !== "f" + f.id) choix = f.id; habiller({ couleur: teinteDe(f.nom), fond: "courbes" }); dessiner(); $("#gens [aria-current=true]")?.scrollIntoView({ block: "nearest" }); }
};

$("#chercher").oninput = dessiner;
$("#chercher").onkeydown = (e) => {
  if (e.key === "Escape") { e.target.value = ""; dessiner(); }
  const p = e.key === "Enter" && lignes().find((o) => o.p);
  if (p) ouvrir(p.k, p.p);
};
addEventListener("keydown", (e) => {
  if (e.ctrlKey && e.key === "n") { e.preventDefault(); nouveau(); }
  if (e.ctrlKey && e.key === "f") { e.preventDefault(); $("#chercher").select(); }
});

async function charger() {
  try {
    const l = await tel("contacts");
    if (JSON.stringify(l) === lu) return;
    lu = JSON.stringify(l);
    gens = l;
    $("#vide").textContent = gens.length ? "Choisis un contact." : "Aucun contact. Autorise l'accès aux contacts sur le téléphone, ou crée le premier ici.";
    dessiner();
  } catch (e) {
    bandeau(e.message, 6000);
  }
}
ecouter("contacts", {
  etat(e) {
    connecte = e.connecte;
    direEtat(e);
    if (!e.relie) { gens = []; lu = ""; fermer(); }
    if (connecte) charger();
  },
  change: charger,
});
