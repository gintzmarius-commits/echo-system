export const $ = (s) => document.querySelector(s);

export function el(nom, props = {}, ...enfants) {
  const e = Object.assign(document.createElement(nom), props);
  e.append(...enfants);
  return e;
}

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

// Photos des MMS et des contacts : même demande au téléphone.
export const image = (id) => "/api/image/" + encodeURIComponent(id);

export async function api(chemin, corps = {}) {
  const r = await fetch("/api/" + chemin, { method: "POST", body: JSON.stringify(corps) }).catch(() => null);
  if (!r) throw new Error("Echo-system s'est arrêté. Ferme puis rouvre cette fenêtre.");
  const v = await r.json();
  if (!r.ok) throw new Error(v.erreur);
  return v;
}

export function ecouter(app, suivi) {
  const s = new EventSource("/api/evenements?app=" + app);
  s.onmessage = (e) => {
    const { ev, p } = JSON.parse(e.data);
    suivi[ev]?.(p);
  };
}
