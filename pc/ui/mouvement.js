// Toutes les animations de la suite partent d'ici : des ressorts, jamais de courbe fixe.
const reduit = matchMedia("(prefers-reduced-motion: reduce)");

// Ressort amorti (masse 1) échantillonné en courbe CSS linear().
function ressort(raideur, amorti) {
  const w = Math.sqrt(raideur), z = Math.min(amorti / (2 * w), 0.999), wd = w * Math.sqrt(1 - z * z);
  const x = (t) => 1 - Math.exp(-z * w * t) * (Math.cos(wd * t) + ((z * w) / wd) * Math.sin(wd * t));
  const fin = Math.log(500) / (z * w); // il ne reste que 0,2 % du chemin
  const pts = Array.from({ length: 41 }, (_, i) => (i === 40 ? 1 : +x((fin * i) / 40).toFixed(4)));
  return { easing: `linear(${pts})`, duration: Math.round(fin * 1000) };
}
export const VIF = ressort(620, 40); // petits éléments
export const DOUX = ressort(300, 29); // grands déplacements
export const REBOND = ressort(380, 21); // ce qui surgit
export const GOUTTE = ressort(95, 11); // les gouttes qui s'étirent dans Echo-system

document.documentElement.style.setProperty("--ressort", REBOND.easing);
document.documentElement.style.setProperty("--ressort-duree", REBOND.duration + "ms");

// Anime un élément depuis un état vers sa place normale.
export function venir(e, depuis, r = DOUX, options = {}) {
  if (reduit.matches || !e) return null;
  return e.animate([{ offset: 0, ...depuis }], { ...r, fill: "backwards", ...options });
}
// Anime vers un état, puis rend la main.
export function partir(e, vers, r = VIF, options = {}) {
  if (reduit.matches || !e) return Promise.resolve();
  // une page qui sort reste visible le temps de sortir
  const debut = vers.visibility ? [{ offset: 0, visibility: "visible" }] : [];
  return e.animate([...debut, { offset: 1, ...vers }], { ...r, ...options }).finished.catch(() => {});
}
// Déplace un élément depuis l'endroit où on le voyait.
export function glisser(e, avant, r = DOUX, plus = {}) {
  if (!avant || !e) return null;
  const b = e.getBoundingClientRect();
  const dx = avant.x - b.x, dy = avant.y - b.y;
  return dx || dy || Object.keys(plus).length ? venir(e, { translate: `${dx}px ${dy}px`, ...plus }, r) : null;
}
export const cadre = (e) => e?.getBoundingClientRect();
// Une petite cascade : chaque élément part un peu après le précédent.
export function cascade(liste, depuis, pas = 24, r = DOUX) {
  liste.forEach((e, i) => venir(e, depuis, r, { delay: i * pas }));
}

addEventListener("pointermove", (ev) => {
  const v = ev.target.closest?.(".verre");
  if (!v) return;
  const b = v.getBoundingClientRect();
  v.style.setProperty("--mx", ev.clientX - b.x + "px");
  v.style.setProperty("--my", ev.clientY - b.y + "px");
}, { passive: true });
