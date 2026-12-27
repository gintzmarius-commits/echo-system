// Vrai verre : les bords du panneau dévient l'image derrière lui, comme une lentille.
// Fonctionne dans Chrome et WebView2 (Windows). Ailleurs, le CSS garde un flou simple.
const NS = "http://www.w3.org/2000/svg";
const svg = document.createElementNS(NS, "svg");
svg.setAttribute("width", 0);
svg.setAttribute("height", 0);
svg.style.position = "absolute";
let numero = 0;

function carte(l, h, rayon, bord) {
  const c = document.createElement("canvas");
  c.width = l;
  c.height = h;
  const x = c.getContext("2d");
  const im = x.createImageData(l, h);
  const d = im.data;
  const r = Math.min(rayon, l / 2, h / 2);
  for (let j = 0, k = 0; j < h; j++) {
    for (let i = 0; i < l; i++, k += 4) {
      // distance au bord d'un rectangle arrondi, et direction vers l'extérieur
      const px = i + 0.5 - l / 2, py = j + 0.5 - h / 2;
      const qx = Math.abs(px) - l / 2 + r, qy = Math.abs(py) - h / 2 + r;
      let nx = 0, ny = 0, dist;
      if (qx > 0 && qy > 0) { const g = Math.hypot(qx, qy); dist = r - g; nx = (qx / g) * Math.sign(px); ny = (qy / g) * Math.sign(py); }
      else if (qx > qy) { dist = r - qx; nx = Math.sign(px); }
      else { dist = r - qy; ny = Math.sign(py); }
      const f = dist < bord && dist > 0 ? (1 - dist / bord) ** 2 : 0;
      d[k] = 128 - nx * f * 127;
      d[k + 1] = 128 - ny * f * 127;
      d[k + 2] = 128;
      d[k + 3] = 255;
    }
  }
  x.putImageData(im, 0, 0);
  return c.toDataURL();
}

function poser(e) {
  const l = Math.round(e.offsetWidth), h = Math.round(e.offsetHeight);
  if (!l || !h || e.dataset.taille === l + "x" + h) return;
  e.dataset.taille = l + "x" + h;
  const st = getComputedStyle(e);
  const rond = st.borderTopLeftRadius;
  const rayon = rond.endsWith("%") ? l / 2 : parseFloat(rond) || 0;
  const bord = Math.min(18, h / 2.6, l / 2.6);
  const id = (e.dataset.verre ||= "v" + numero++);
  svg.querySelector("#" + id)?.remove();
  svg.insertAdjacentHTML("beforeend",
    `<filter id="${id}" x="0" y="0" width="${l}" height="${h}" filterUnits="userSpaceOnUse" primitiveUnits="userSpaceOnUse" color-interpolation-filters="sRGB">
      <feImage href="${carte(l, h, rayon, bord)}" x="0" y="0" width="${l}" height="${h}" result="c"/>
      <feGaussianBlur in="SourceGraphic" stdDeviation="${st.getPropertyValue("--flou") || 6}" result="f"/>
      <feDisplacementMap in="f" in2="c" scale="40" xChannelSelector="R" yChannelSelector="G"/></filter>`);
  e.style.backdropFilter = `url(#${id}) saturate(1.5)`;
}

// Un petit ordinateur peut peiner avec ce verre quand une liste défile. On le mesure, et on passe s'il le faut au verre simple.
const simple = () => document.documentElement.classList.add("leger");
let precedente = 0, durees = null;
function mesurer(t) {
  if (precedente) durees.push(t - precedente);
  precedente = t;
  if (durees.length < 45) return requestAnimationFrame(mesurer);
  const mediane = durees.sort((a, b) => a - b)[22];
  if (mediane > 21) { simple(); localStorage.setItem("leger", "1"); } // moins de 48 images par seconde
  durees = null;
}
if (localStorage.getItem("leger")) simple();
else {
  addEventListener("scroll", () => { if (!durees && !document.documentElement.matches(".leger")) { durees = []; precedente = 0; requestAnimationFrame(mesurer); } }, { capture: true, passive: true });
  if (CSS.supports("backdrop-filter", "url(#a)") && /Chrome/.test(navigator.userAgent)) {
    document.body.append(svg);
    const taille = new ResizeObserver((l) => l.forEach((x) => poser(x.target)));
    for (const e of document.querySelectorAll(".verre")) taille.observe(e);
  }
}
