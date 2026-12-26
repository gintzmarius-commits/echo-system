export const $ = (s) => document.querySelector(s);

export function el(nom, props = {}, ...enfants) {
  const e = Object.assign(document.createElement(nom), props);
  e.append(...enfants);
  return e;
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
