// Le contact en entier, à droite de la conversation. Tout est lu et écrit dans le téléphone.
import { $, el, icone, pastille } from "./base.js";
import { DOUX, REBOND, SORTIE, venir, partir, cascade, etirer } from "./mouvement.js";
import { vitrer } from "./verre.js";
import { appeler, bandeau, courante, ecrireA, joliNumero, tel } from "./messages.js";
import { choixAllure } from "./allure.js";
import { ouvrirPhoto } from "./photo.js";

const volet = $("#contact"), page = volet.firstElementChild;
let ouvert = null; // le numéro affiché

const rond = (ic, nom, clic, bleu = false) => vitrer(el("button", { className: "rond verre touche" + (bleu ? " bleu" : ""), title: nom, ariaLabel: nom, onclick: clic }, icone(ic)));
const carte = (...l) => el("div", { className: "carte" }, ...l);
const lien = (ic, texte, clic) => el("button", { className: "lien touche", onclick: clic }, icone(ic), texte);

function deplier() {
  volet.hidden = false;
  venir(volet, { translate: "110% 0" }, DOUX);
  etirer(volet, "1.03 .985");
  cascade([...page.querySelectorAll(".grand, h2, .actions button, .carte")], { translate: "110% 0" }, 28);
}
/** Un groupe, ou la conversation d'une autre messagerie : seulement son nom, sa couleur et son fond. */
export function ouvrirGroupe(f) {
  if (ouvert === f.id) return fermerContact();
  ouvert = f.id;
  page.replaceChildren(el("header", {}, rond("Croix", "Fermer", fermerContact)), pastille(el("span", { className: "pastille grand" }), f.nom, f.photo, f.nums.length > 1), el("h2", { textContent: f.nom }), choixAllure(f));
  deplier();
}
export async function ouvrirContact(num, nom, photo) {
  if (ouvert === num) return fermerContact();
  ouvert = num;
  montrer({ id: 0, nom, photo, nums: [{ valeur: num, etiquette: "" }], mails: [], adresses: [] });
  deplier();
  const f = await tel("fiche", { num }).catch((e) => void bandeau(e.message, 6000));
  if (ouvert === num && f?.id) montrer(f);
}
export async function fermerContact() {
  if (volet.hidden || !ouvert) return;
  ouvert = null;
  await partir(volet, { translate: "110% 0" }, SORTIE);
  if (!ouvert) volet.hidden = true;
}
addEventListener("keydown", (e) => e.key === "Escape" && fermerContact());

function donnee(ic, valeur, detail, ...boutons) {
  return el("div", { className: "donnee" }, ic && icone(ic), el("div", { className: "valeur" }, valeur, detail && el("span", { className: "discret", textContent: detail })), ...boutons);
}
const jolieDate = (d) => new Intl.DateTimeFormat("fr", { day: "numeric", month: "long", ...(d.startsWith("--") ? {} : { year: "numeric" }) }).format(new Date(d.startsWith("--") ? "2000" + d.slice(1) + "T12:00" : d.slice(0, 10) + "T12:00"));

function montrer(f) {
  const num = f.nums[0]?.valeur ?? ouvert;
  const p = pastille(el(f.photo ? "button" : "span", { className: "pastille grand" }), f.nom, f.photo);
  if (f.photo) p.onclick = () => p.querySelector("img") && ouvrirPhoto(p.querySelector("img"), f.nom + ".jpg");
  const action = (ic, nom, clic) => el("button", { className: "touche", onclick: clic }, vitrer(el("span", { className: "rond verre bleu touche" }, icone(ic))), nom);
  page.replaceChildren(...[
    el("header", {}, rond("Croix", "Fermer", fermerContact), f.id > 0 && f.modifiable && rond("Crayon", "Modifier", () => modifier(f))),
    p, el("h2", { textContent: f.nom }),
    [f.poste, f.entreprise].some(Boolean) && el("p", { className: "sous discret", textContent: [f.poste, f.entreprise].filter(Boolean).join(", ") }),
    el("div", { className: "actions" }, action("Appeler", "Appeler", () => appeler(num)), action("Bulle", "Message", () => { fermerContact(); ecrireA(num, f.nom); })),
    courante() && choixAllure(courante()),
    f.id > 0 ? carte(...f.nums.map((n, i) => donnee(i ? null : "Appeler", joliNumero(n.valeur), n.etiquette, el("button", { title: "Appeler", ariaLabel: "Appeler", onclick: () => appeler(n.valeur) }, icone("Appeler")))))
      : carte(donnee("Appeler", joliNumero(num)), lien("Personne", "Ajouter aux contacts", () => modifier({ id: 0, nom: "", prenom: "", famille: "", entreprise: "", nums: [{ id: 0, valeur: num, modifiable: true }], mails: [], adresses: [], note: "" }))),
    f.mails.length > 0 && carte(...f.mails.map((m, i) => donnee(i ? null : "Mail", el("a", { className: "lien", href: "mailto:" + m.valeur, textContent: m.valeur }), m.etiquette))),
    f.adresses.length > 0 && carte(...f.adresses.map((a, i) => donnee(i ? null : "Lieu", a.valeur, a.etiquette))),
    f.anniversaire && carte(donnee("Gateau", jolieDate(f.anniversaire), "Anniversaire")),
    f.note && carte(donnee("Note", f.note, "Note")),
    f.id > 0 && !f.modifiable && el("p", { className: "sous discret", textContent: "Ce contact vient d'une autre appli : il ne se modifie que là-bas." }),
  ].filter(Boolean));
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
    const c = carte(), plus = lien("Plus", ajout, () => { const x = ligne({ id: 0, valeur: "", modifiable: true }); plus.before(x); venir(x, { scale: "1 0" }, REBOND); x.champ.focus({ preventScroll: true }); });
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
  const valider = rond("Valider", "Enregistrer", async () => {
    valider.disabled = true;
    try {
      const neuf = await tel("enregistrer", { id: f.id, prenom: prenom.champ.value, famille: famille.champ.value, entreprise: entreprise.champ.value, note: note.champ.value, nums: nums.lire(), mails: mails.lire(), adresses: adresses.lire() });
      montrer(neuf);
      bandeau("Contact enregistré sur le téléphone", 3500);
    } catch (e) {
      valider.disabled = false;
      bandeau(e.message, 6000);
    }
  }, true);
  page.replaceChildren(
    el("header", {}, rond("Croix", "Annuler", () => montrer(f.id ? f : { ...f, nom: joliNumero(f.nums[0].valeur) })), valider),
    pastille(el("span", { className: "pastille grand" }), f.nom, f.photo),
    carte(prenom, famille, entreprise), nums, mails, adresses, carte(note));
  prenom.champ.focus({ preventScroll: true });
}
