export const $ = (s) => document.querySelector(s);

export function el(nom, props = {}, ...enfants) {
  const e = Object.assign(document.createElement(nom), props);
  e.append(...enfants.filter((x) => x != null && x !== false));
  return e;
}

// Les icônes de icones.svg, produites par maps/commun/icones.py.
export function icone(nom, plein = false) {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  s.setAttribute("class", plein ? "ic plein" : "ic");
  s.setAttribute("aria-hidden", "true");
  s.append(document.createElementNS("http://www.w3.org/2000/svg", "use"));
  s.firstChild.setAttribute("href", "icones.svg#" + nom);
  return s;
}
/** Le triangle de lecture. Dans un élément .joue, il se plie en deux barres (base.css). */
export function signe() {
  const s = icone("");
  s.classList.add("signe");
  s.replaceChildren(...[0, 1].map(() => document.createElementNS("http://www.w3.org/2000/svg", "path")));
  s.setAttribute("viewBox", "0 0 24 24");
  return s;
}
export const garnir = (racine) => { for (const e of racine.querySelectorAll("[data-ic]")) e.prepend(icone(e.dataset.ic)); };
garnir(document);

// Met une liste à jour sans recréer ce qui n'a pas changé, pour que les animations ne sautent pas.
// Chaque objet a une clé k ; creer(o) fabrique l'élément, habiller(e, o) le met à jour. Renvoie les nouveaux.
export function synchroniser(parent, objets, creer, habiller) {
  const connus = (parent.connus ??= new Map());
  const gardes = new Map();
  const neufs = [];
  objets.forEach((o, i) => {
    let e = connus.get(o.k);
    if (!e) neufs.push((e = creer(o)));
    habiller(e, o);
    gardes.set(o.k, e);
    if (parent.children[i] !== e) parent.insertBefore(e, parent.children[i] ?? null);
  });
  for (const [k, e] of connus) if (!gardes.has(k)) e.remove();
  parent.connus = gardes;
  return neufs;
}

// Photos des messages et des contacts : on les demande au téléphone.
export const image = (id) => "/api/image/" + encodeURIComponent(id);

// Mêmes teintes et même choix que sur Android (Theme.kt) : la même personne a la même couleur partout.
export const TEINTES = ["#d3e4ff #0b57d0", "#e9ddff #6e3ad6", "#ffd8e8 #c2185b", "#ffdad5 #c5281f", "#ffdfc2 #b04a00", "#fde9a2 #835600", "#ccefd3 #12733a", "#c1eee8 #00766b", "#c8eafb #02709f", "#dde0ff #3d4ed1"].map((t) => t.split(" "));
export function teinteDe(nom) {
  let h = 0;
  for (let i = 0; i < nom.length; i++) h = (Math.imul(31, h) + nom.charCodeAt(i)) | 0;
  return (h & 0x7fffffff) % TEINTES.length;
}
export function pastille(e, nom, photo, groupe = false) {
  const pour = nom + "|" + (photo ?? "") + groupe;
  if (e.dataset.pour === pour) return e;
  e.dataset.pour = pour;
  const [pale, vif] = TEINTES[teinteDe(nom)];
  e.style.setProperty("--pale", pale);
  e.style.setProperty("--vif", vif);
  const lettre = nom.trimStart().match(/^\p{L}/u)?.[0].toUpperCase();
  e.replaceChildren(groupe ? icone("Gens") : lettre ?? icone("Personne"));
  // la photo se pose sur la lettre, quand sa ligne approche de l'écran ; la lettre reste si elle ne vient pas
  if (photo) e.append(el("img", { loading: "lazy", src: image(photo), alt: "", onerror() { this.remove(); } }));
  return e;
}

export async function api(chemin, corps = {}) {
  const r = await fetch("/api/" + chemin, { method: "POST", body: JSON.stringify(corps) }).catch(() => null);
  if (!r) throw new Error("Echo-system s'est arrêté. Ferme puis rouvre cette fenêtre.");
  const v = await r.json();
  if (!r.ok) throw new Error(v.erreur);
  return v;
}

export function ecouter(app, suivi) {
  new EventSource("/api/evenements?app=" + app).onmessage = (e) => {
    const { ev, p } = JSON.parse(e.data);
    suivi[ev]?.(p);
  };
}
