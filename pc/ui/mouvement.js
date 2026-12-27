// Toutes les animations de la suite partent d'ici : des ressorts, et jamais de fondu.
// Ce qui arrive vient d'un bord, d'un autre élément ou grandit depuis zéro.
const reduit = matchMedia("(prefers-reduced-motion: reduce)");

// Ressort amorti (masse 1) échantillonné en courbe CSS linear().
function ressort(raideur, amorti) {
  const w = Math.sqrt(raideur), z = Math.min(amorti / (2 * w), 0.999), wd = w * Math.sqrt(1 - z * z);
  const x = (t) => 1 - Math.exp(-z * w * t) * (Math.cos(wd * t) + ((z * w) / wd) * Math.sin(wd * t));
  const fin = Math.log(500) / (z * w); // il ne reste que 0,2 % du chemin
  const pts = Array.from({ length: 41 }, (_, i) => (i === 40 ? 1 : +x((fin * i) / 40).toFixed(4)));
  return { easing: `linear(${pts})`, duration: Math.round(fin * 1000) };
}
export const VIF = ressort(640, 36); // petits éléments
export const DOUX = ressort(330, 26); // grands déplacements : dépasse de 4 %, puis se pose
export const REBOND = ressort(400, 23); // ce qui surgit
export const SORTIE = { duration: 220, easing: "cubic-bezier(.5,0,.9,.5)" };

document.documentElement.style.setProperty("--ressort", REBOND.easing);
document.documentElement.style.setProperty("--ressort-duree", REBOND.duration + "ms");
document.documentElement.style.setProperty("--glisse", DOUX.easing);
document.documentElement.style.setProperty("--glisse-duree", DOUX.duration + "ms");

// Anime un élément depuis un état vers sa place normale.
export function venir(e, depuis, r = DOUX, options = {}) {
  if (reduit.matches || !e) return null;
  return e.animate([{ offset: 0, ...depuis }], { ...r, fill: "backwards", ...options });
}
// Anime vers un état, puis rend la main.
export function partir(e, vers, r = VIF, options = {}) {
  if (reduit.matches || !e) return Promise.resolve();
  return e.animate([{ offset: 1, ...vers }], { ...r, ...options }).finished.catch(() => {});
}
// Fait entrer ou sortir un élément par le même chemin. cache = sa position hors de vue.
export async function basculer(e, visible, cache, r = DOUX) {
  if ((e.voulu ?? !e.hidden) === visible) return;
  e.voulu = visible;
  for (const a of e.getAnimations()) a.cancel();
  if (visible) {
    e.hidden = false;
    return venir(e, cache, r, { delay: 140 }); // laisse la place à ce qui sort
  }
  await partir(e, cache, SORTIE);
  if (!e.voulu) e.hidden = true;
}
// Déplace un élément depuis l'endroit où on le voyait.
export function glisser(e, avant, r = DOUX, plus = {}) {
  if (!avant || !e) return null;
  const b = e.getBoundingClientRect();
  const dx = avant.x - b.x, dy = avant.y - b.y;
  return dx || dy || Object.keys(plus).length ? venir(e, { translate: `${dx}px ${dy}px`, ...plus }, r) : null;
}
export const cadre = (e) => e?.getBoundingClientRect();
