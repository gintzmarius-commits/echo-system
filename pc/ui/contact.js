// La fiche d'un contact, lue et écrite dans le téléphone. Dans Messages et Téléphone, c'est un volet de verre posé sur la page ;
// dans Contacts, elle est la page : la nouvelle pousse l'ancienne, dans l'ordre de la liste.
import { $, api, el, icone, pastille } from "./base.js";
import { DOUX, NET, REBOND, SORTIE, venir, partir, cascade, etirer } from "./mouvement.js";
import { vitrer } from "./verre.js";
import { SUR_PLACE, appeler, bandeau, joliNumero, tel } from "./commun.js";
import { choixAllure } from "./allure.js";
import { ouvrirPhoto } from "./photo.js";

const volet = $("#contact"), pleine = volet.tagName !== "ASIDE";
let page = volet.firstElementChild;
let ouvert = null; // l'identifiant ou le numéro affiché

/** Ce que la fenêtre fait à sa façon. allure : la carte des couleurs de la conversation. change : un contact vient d'être enregistré, ou supprimé (null). */
export const hote = {
  ecrire: (num) => api("ouvrir", { app: "messages", num }).catch((e) => bandeau(e.message, 6000)),
  allure: () => null,
  change: () => {},
};

const rond = (ic, nom, clic, couleur = "") => vitrer(el("button", { className: "rond verre touche " + couleur, title: nom, ariaLabel: nom, onclick: clic }, icone(ic, ic === "EtoilePleine")));
const carte = (...l) => { const c = el("div", { className: "carte" }, ...l); return pleine ? (c.classList.add("verre"), vitrer(c)) : c; };
const lien = (ic, texte, clic) => el("button", { className: "lien touche", onclick: clic }, icone(ic), texte);
const fermeture = () => (pleine ? el("span") : rond("Croix", "Fermer", fermerContact));

// sens : 1 ou -1 quand on passe d'un contact à l'autre dans Contacts, 0 si la page est déjà en place.
function arriver(sens) {
  volet.hidden = false;
  if (!pleine) {
    venir(volet, { translate: "110% 0" }, DOUX);
    etirer(volet, "1.03 .985");
    return cascade([...page.querySelectorAll(".grand, h2, .actions button, .carte")], { translate: "110% 0" }, 28);
  }
  if (sens) venir(page, { translate: `0 ${100 * sens}%` }, NET);
}
function pageNeuve(sens) {
  if (!pleine) return;
  const vieille = page;
  page = el("div");
  volet.append(page);
  if (sens && vieille.children.length) partir(vieille, { translate: `0 ${-100 * sens}%` }, NET, { fill: "forwards" }).then(() => vieille.remove());
  else vieille.remove();
}
/** Un groupe, ou la conversation d'une autre messagerie : seulement son nom, sa couleur et son fond. */
export function ouvrirGroupe(f) {
  if (ouvert === f.id) return fermerContact();
  ouvert = f.id;
  page.replaceChildren(el("header", {}, fermeture()), pastille(el("span", { className: "pastille grand" }), f.nom, f.photo, f.nums.length > 1), el("h2", { textContent: f.nom }), choixAllure(f));
  arriver();
}
/** p : { id ou num, nom, photo }. Son nom et sa photo s'affichent tout de suite, le reste quand le téléphone répond. */
export async function ouvrirContact(p, sens = 1) {
  const cle = p.id || p.num;
  if (ouvert === cle) return pleine || fermerContact();
  ouvert = cle;
  pageNeuve(sens);
  montrer({ id: 0, nom: p.nom, photo: p.photo, nums: p.num ? [{ valeur: p.num, etiquette: "" }] : [], mails: [], adresses: [], attend: true });
  arriver(sens);
  const f = await tel("fiche", { id: p.id, num: p.num }).catch((e) => void bandeau(e.message, 6000));
  if (ouvert === cle && f) montrer(f.id ? f : { id: 0, nom: p.nom, nums: [{ valeur: p.num, etiquette: "" }], mails: [], adresses: [] });
}
export async function fermerContact() {
  if (volet.hidden || ouvert === null) return;
  ouvert = null;
  if (!pleine) await partir(volet, { translate: "110% 0" }, SORTIE);
  if (ouvert === null) volet.hidden = true;
}
if (!pleine) addEventListener("keydown", (e) => e.key === "Escape" && fermerContact());

function donnee(ic, valeur, detail, ...boutons) {
  return el("div", { className: "donnee" }, ic && icone(ic), el("div", { className: "valeur" }, valeur, detail && el("span", { className: "discret", textContent: detail })), ...boutons);
}
const jolieDate = (d) => new Intl.DateTimeFormat("fr", { day: "numeric", month: "long", ...(d.startsWith("--") ? {} : { year: "numeric" }) }).format(new Date(d.startsWith("--") ? "2000" + d.slice(1) + "T12:00" : d.slice(0, 10) + "T12:00"));

function montrer(f) {
  const num = f.nums[0]?.valeur;
  const p = pastille(el(f.photo ? "button" : "span", { className: "pastille grand" }), f.nom, f.photo);
  if (f.photo) p.onclick = () => { const i = p.querySelector("img"); if (i?.naturalWidth) ouvrirPhoto(i, f.nom + ".jpg"); };
  const action = (ic, nom, clic) => el("button", { className: "touche", onclick: clic }, vitrer(el("span", { className: "rond verre bleu touche" }, icone(ic))), nom);
  page.replaceChildren(...[
    el("header", {}, fermeture(), f.id > 0 && el("div", {}, etoile(f), f.modifiable && rond("Crayon", "Modifier", () => modifier(f)))),
    p, el("h2", { textContent: f.nom }),
    [f.poste, f.entreprise].some(Boolean) && el("p", { className: "sous discret", textContent: [f.poste, f.entreprise].filter(Boolean).join(", ") }),
    num && el("div", { className: "actions" }, action("Appeler", "Appeler", () => appeler(num)), action("Bulle", "Message", () => hote.ecrire(num, f.nom))),
    hote.allure(),
    f.id > 0 && f.nums.length > 0 && carte(...f.nums.map((n, i) => donnee(i ? null : "Appeler", joliNumero(n.valeur), n.etiquette, el("button", { title: "Appeler", ariaLabel: "Appeler", onclick: () => appeler(n.valeur) }, icone("Appeler"))))),
    f.id === 0 && num && carte(donnee("Appeler", joliNumero(num)), !f.attend && lien("AjouterPersonne", "Ajouter aux contacts", () => modifier({ ...VIDE, nums: [{ id: 0, valeur: num, modifiable: true }] }))),
    f.mails.length > 0 && carte(...f.mails.map((m, i) => donnee(i ? null : "Mail", el("a", { className: "lien", href: "mailto:" + m.valeur, textContent: m.valeur }), m.etiquette))),
    f.adresses.length > 0 && carte(...f.adresses.map((a, i) => donnee(i ? null : "Lieu", a.valeur, a.etiquette))),
    f.anniversaire && carte(donnee("Gateau", jolieDate(f.anniversaire), "Anniversaire")),
    f.note && carte(donnee("Note", f.note, "Note")),
    f.id > 0 && (f.modifiable ? suppression(f) : el("p", { className: "sous discret", textContent: "Ce contact vient d'une autre appli : il ne se modifie que là-bas." })),
  ].filter(Boolean));
}
function etoile(f) {
  const b = rond(f.favori ? "EtoilePleine" : "Etoile", f.favori ? "Retirer des favoris" : "Mettre en favori", async () => {
    try {
      await tel("favori", { id: f.id, oui: !f.favori });
      f.favori = !f.favori;
      const neuve = etoile(f);
      b.replaceWith(neuve);
      venir(neuve.firstChild, { scale: "0", rotate: "-70deg" }, REBOND);
      hote.change(f);
    } catch (e) { bandeau(e.message, 6000); }
  }, f.favori ? "favori" : "");
  return b;
}
// Supprimer se demande deux fois : la ligne devient la question.
function suppression(f) {
  const c = carte(lien("Poubelle", "Supprimer le contact", () => {
    c.replaceChildren(el("p", { textContent: `Supprimer ${f.nom} du téléphone et du compte Google ? Les messages restent.` }), el("div", { className: "choix" },
      el("button", { className: "bouton touche", textContent: "Garder", onclick: () => c.replaceWith(suppression(f)) }),
      el("button", { className: "bouton rouge touche", textContent: "Supprimer", onclick: async () => {
        try {
          await tel("supprimer", { id: f.id });
          bandeau(`${f.nom} est supprimé`, 3500);
          hote.change(null);
          fermerContact();
        } catch (e) { bandeau(e.message, 6000); }
      } })));
    venir(c.lastChild, { translate: "0 60px" }, REBOND);
    c.scrollIntoView({ block: "nearest", behavior: "smooth" });
  }));
  c.classList.add("effacer");
  return c;
}

const VIDE = { id: 0, nom: "", prenom: "", famille: "", entreprise: "", note: "", nums: [], mails: [], adresses: [] };
/** Un formulaire vierge, dans Contacts. */
export function creerContact(sens) {
  if (ouvert === "neuf") return;
  ouvert = "neuf";
  pageNeuve(sens);
  modifier({ ...VIDE, nums: [{ id: 0, valeur: "", modifiable: true }] });
  arriver(sens);
}
function modifier(f) {
  const saisie = (ic, indice, valeur = "", props = {}) => {
    const i = el(props.lignes ? "textarea" : "input", { value: valeur, placeholder: indice, ariaLabel: indice, ...(props.type && { type: props.type }), rows: 1 });
    const l = el("div", { className: "donnee" }, ic && icone(ic), i, ...(props.boutons ?? []));
    l.champ = i;
    return l;
  };
  const prenom = saisie("Personne", "Prénom", f.prenom), famille = saisie(null, "Nom", f.famille), entreprise = saisie("Travail", "Entreprise", f.entreprise);
  const note = saisie("Note", "Note", f.note, { lignes: true });
  // Un groupe garde l'identifiant de chaque ligne : le téléphone ne touche qu'à ce qui a changé.
  function groupe(ic, indice, ajout, l, type) {
    const c = carte(), plus = lien("Plus", ajout, () => { const x = ligne({ id: 0, valeur: "", modifiable: true }); plus.before(x); venir(x, { scale: "1 0" }, REBOND); x.champ.focus(SUR_PLACE); });
    const ligne = (n) => {
      const x = saisie(c.children.length > 1 ? null : ic, indice, n.valeur, { type, boutons: n.modifiable ? [el("button", { type: "button", title: "Retirer", ariaLabel: "Retirer", onclick: () => x.remove() }, icone("Croix"))] : [] });
      x.champ.disabled = !n.modifiable;
      x.ligne = n;
      return x;
    };
    c.append(plus);
    for (const n of l) plus.before(ligne(n));
    c.lire = () => [...c.children].filter((x) => x.ligne).map((x) => ({ id: x.ligne.id, valeur: x.champ.value }));
    return c;
  }
  const nums = groupe("Appeler", "Numéro", "Ajouter un numéro", f.nums, "tel"), mails = groupe("Mail", "E-mail", "Ajouter un e-mail", f.mails, "email"), adresses = groupe("Lieu", "Adresse", "Ajouter une adresse", f.adresses, "text");
  const ici = page;
  const valider = rond("Valider", "Enregistrer", async () => {
    valider.disabled = true;
    try {
      const neuf = await tel("enregistrer", { id: f.id, prenom: prenom.champ.value, famille: famille.champ.value, entreprise: entreprise.champ.value, note: note.champ.value, nums: nums.lire(), mails: mails.lire(), adresses: adresses.lire() });
      bandeau("Contact enregistré sur le téléphone", 3500);
      if (page === ici) { ouvert = neuf.id; montrer(neuf); }
      hote.change(neuf);
    } catch (e) {
      valider.disabled = false;
      bandeau(e.message, 6000);
    }
  }, "bleu");
  const annuler = () => (f.id ? montrer(f) : f.nums[0]?.valeur ? montrer({ ...f, nom: joliNumero(f.nums[0].valeur) }) : fermerContact());
  page.replaceChildren(
    el("header", {}, rond("Croix", "Annuler", annuler), valider),
    pastille(el("span", { className: "pastille grand" }), f.nom, f.photo),
    carte(prenom, famille, entreprise), nums, mails, adresses, carte(note));
  prenom.champ.focus(SUR_PLACE);
}
