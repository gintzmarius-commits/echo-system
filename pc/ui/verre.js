// Vrai verre : une lentille. Les bords du panneau courbent l'image derrière lui, nets et un peu irisés ; le milieu s'adoucit
// à peine, pour que le texte se lise. Même optique que sur Android (Verre.kt).
// Fonctionne dans Chrome et WebView2 (Windows). Ailleurs, le CSS garde un flou léger.
const NS = "http://www.w3.org/2000/svg";
export const svg = document.createElementNS(NS, "svg");
svg.setAttribute("width", 0);
svg.setAttribute("height", 0);
svg.style.position = "absolute";
let numero = 0;
// 2 : bords irisés. 1 : bords courbés seulement. 0 : courbés aussi, sans rien adoucir. Le verre courbe toujours ce qu'il y a derrière.
export let niveau = Number(localStorage.getItem("verre") ?? 2);

/** De combien le verre dévie l'image, du milieu (t = 0) au bord (t = 1). */
export const courbure = (t) => 0.55 * t * t + 0.45 * (1 - Math.sqrt(1 - t * t));

// Pour chaque point : d'où vient l'image (rouge, vert) et si elle doit rester nette (bleu).
function carte(l, h, rayon, force, bord, portee) {
  const c = Object.assign(document.createElement("canvas"), { width: l, height: h });
  const x = c.getContext("2d");
  const im = x.createImageData(l, h);
  const d = im.data;
  const r = Math.min(rayon, l / 2, h / 2);
  const g = Math.min(rayon * 1.5, l / 2, h / 2); // les angles tournent un peu avant l'arrondi : pas de pli dans le reflet
  for (let j = 0, k = 0; j < h; j++) {
    for (let i = 0; i < l; i++, k += 4) {
      const px = i + 0.5 - l / 2, py = j + 0.5 - h / 2;
      const qx = Math.abs(px) - l / 2 + r, qy = Math.abs(py) - h / 2 + r;
      const dist = r - Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) - Math.min(Math.max(qx, qy), 0);
      const t = Math.min(1, Math.max(0, 1 - Math.max(dist, 0) / bord));
      const f = courbure(t) * force;
      const gx = Math.max(Math.abs(px) - l / 2 + g, 0), gy = Math.max(Math.abs(py) - h / 2 + g, 0), n = Math.hypot(gx, gy) || 1;
      const s = Math.min(1, Math.max(0, (t - 0.2) / 0.4));
      d[k] = 127.5 - (Math.sign(px) * (gx / n) * f + px * 0.03) / portee * 127.5;
      d[k + 1] = 127.5 - (Math.sign(py) * (gy / n) * f + py * 0.03) / portee * 127.5;
      d[k + 2] = s * s * (3 - 2 * s) * 255;
      d[k + 3] = 255;
    }
  }
  x.putImageData(im, 0, 0);
  return c.toDataURL();
}

export const devier = (de, k, nom) => `<feDisplacementMap in="${de}" in2="c" scale="${k}" xChannelSelector="R" yChannelSelector="G" result="${nom}"/>`;
// Le rouge et le bleu se courbent un peu différemment du vert : c'est ce qui irise les bords.
export const irise = (k) => [["r", 1.035, "1 0 0 0 0 0 0 0 0 0 0 0 0 0 0"], ["v", 1, "0 0 0 0 0 0 1 0 0 0 0 0 0 0 0"], ["b", 0.965, "0 0 0 0 0 0 0 0 0 0 0 0 1 0 0"]]
  .map(([nom, ecart, seul]) => devier("s", k * ecart, nom) + `<feColorMatrix values="${seul} 0 0 0 1 0" result="${nom}"/>`).join("") +
  `<feBlend in="r" in2="v" mode="screen" result="rv"/><feBlend in="rv" in2="b" mode="screen"/>`;

function poser(e) {
  const l = Math.round(e.offsetWidth), h = Math.round(e.offsetHeight);
  if (!l || !h || e.dataset.taille === [l, h, niveau].join()) return;
  e.dataset.taille = [l, h, niveau].join();
  const st = getComputedStyle(e);
  const rond = st.borderTopLeftRadius;
  const petit = Math.min(l, h) / 2;
  const force = Math.min(30, 1.24 * petit);
  const portee = force + Math.max(l, h) * 0.015; // le plus grand écart possible
  const id = (e.dataset.verre ||= "v" + numero++);
  svg.querySelector("#" + id)?.remove();
  svg.insertAdjacentHTML("beforeend",
    `<filter id="${id}" x="0" y="0" width="${l}" height="${h}" filterUnits="userSpaceOnUse" primitiveUnits="userSpaceOnUse" color-interpolation-filters="sRGB">
      <feImage href="${carte(l, h, rond.endsWith("%") ? petit : parseFloat(rond) || 0, force, Math.min(25, petit), portee)}" x="0" y="0" width="${l}" height="${h}" result="c"/>
      <feFlood style="flood-color:var(--fond)"/><feComposite in="SourceGraphic" result="s"/>
      ${!niveau ? devier("s", portee * 2, "v") : `<feColorMatrix in="c" values="0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 1 0 0" result="nets"/>
      <feGaussianBlur in="s" stdDeviation="${st.getPropertyValue("--flou") || 2.4}" result="f"/>
      ${devier("f", portee * 2, "milieu")}
      ${niveau > 1 ? irise(portee * 2) : devier("s", portee * 2, "v")}
      <feComposite in2="nets" operator="in" result="bords"/>
      <feMerge><feMergeNode in="milieu"/><feMergeNode in="bords"/></feMerge>`}</filter>`);
  e.style.backdropFilter = `url(#${id}) saturate(1.35)`;
}

export const actif = CSS.supports("backdrop-filter", "url(#a)") && /Chrome/.test(navigator.userAgent);
const taille = new ResizeObserver((l) => {
  for (const x of l) poser(x.target);
  // une pièce retirée de la page emporte sa lentille
  for (const f of [...svg.children]) if (!document.querySelector(`[data-verre="${f.id}"]`)) f.remove();
});
/** Pose la lentille sur une pièce de verre créée après l'ouverture de la page. */
export function vitrer(e) {
  if (actif) taille.observe(e);
  return e;
}
if (actif) document.body.append(svg);
for (const e of document.querySelectorAll(".verre")) vitrer(e);

// Un petit ordinateur peut peiner avec ce verre. On surveille ce qui bouge après un défilement ou un clic, et on simplifie s'il le faut, un cran à la fois.
function regler(n) {
  niveau = n;
  document.documentElement.classList.toggle("leger", !n);
  if (actif) document.querySelectorAll(".verre").forEach(poser);
}
const images = (combien, suite) => {
  let avant = 0;
  const l = [];
  requestAnimationFrame(function image(t) {
    if (avant) l.push(t - avant);
    avant = t;
    l.length < combien ? requestAnimationFrame(image) : suite(l);
  });
};
let rythme = 0, occupe = false; // rythme : la durée d'une image quand rien ne bouge, 16,7 ms à 60 Hz, 8,3 à 120
setTimeout(() => images(40, (l) => (rythme = l.sort((a, b) => a - b)[8])), 1500);
function surveiller() {
  if (occupe || !niveau || !rythme) return;
  occupe = true;
  images(45, (l) => {
    occupe = false;
    if (l.filter((d) => d > rythme * 1.5).length <= 9) return; // une image sur cinq en retard : trop pour cet ordinateur
    regler(niveau - 1);
    localStorage.setItem("verre", niveau);
  });
}
regler(niveau);
for (const ev of ["scroll", "click"]) addEventListener(ev, surveiller, { capture: true, passive: true });
