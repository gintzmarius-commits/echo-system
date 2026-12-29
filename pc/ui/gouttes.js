// La scène d'Echo-system : ce PC et le téléphone sont deux gouttes d'eau. Reliées, elles se rejoignent en une seule ; sinon elles
// s'écartent. Chaque casque est une goutte plus petite : posée contre l'appareil d'où sort le son, ou dans sa bulle quand on l'y a glissée.
// On peut toutes les tirer. Même optique que sur Android (Gouttes.kt). La carte graphique ne travaille que si quelque chose bouge.
import { $, el, icone } from "./base.js";
import { vitrer } from "./verre.js";

const toile = $("#eau"), scene = $("#scene"), reduit = matchMedia("(prefers-reduced-motion: reduce)");
const gl = toile.getContext("webgl2", { alpha: false, antialias: false });

const DESSIN = `#version 300 es
precision highp float;
uniform vec2 taille;
uniform float dp, lien, nuit;
uniform vec3 base, pc, tel, message, casques[6];
uniform vec3 arcs[3], vives[3];
uniform vec4 teinte;
out vec4 sortie;

// Trois grandes courbes, pâles mais nettes : le fond reste calme, et le verre a des lignes à courber.
vec3 fond(vec2 p) {
  vec3 c = base;
  for (int i = 0; i < 3; i++) {
    float d = length(p - arcs[i].xy), r = arcs[i].z;
    c = mix(c, mix(base, vives[i], mix(0.06, 0.14, min(d / r, 1.0)) * (1.0 + nuit * 0.8)), clamp(r - d + 0.5, 0.0, 1.0));
  }
  return c;
}
float fondre(float x, float y, float k) {
  float h = max(k - abs(x - y), 0.0) / k;
  return min(x, y) - h * h * k * 0.25;
}
float dehors(vec2 c) {
  float d = fondre(length(c - pc.xy) - pc.z, length(c - tel.xy) - tel.z, lien);
  for (int i = 0; i < 6; i++) if (casques[i].z > 0.5) d = fondre(d, length(c - casques[i].xy) - casques[i].z, min(lien * 0.5, casques[i].z * 1.25));
  return message.z > 0.5 ? fondre(d, length(c - message.xy) - message.z, lien * 0.45) : d;
}
// c = le point, d = sa distance au bord, n = la direction du bord
vec3 verre(vec2 c, float d, vec2 n) {
  float t = clamp(1.0 - d / (25.0 * dp), 0.0, 1.0);
  float k = (0.55 * t * t + 0.45 * (1.0 - sqrt(max(1.0 - t * t, 0.0)))) * 30.0 * dp;
  vec2 u = c - n * k, e = n * k * 0.035;
  vec3 v = vec3(fond(u + e).r, fond(u).g, fond(u - e).b);
  float gris = dot(v, vec3(0.299, 0.587, 0.114));
  v = mix(clamp(gris + (v - gris) * 1.35, 0.0, 1.0), teinte.rgb, teinte.a);
  float x = d / dp, s = dot(n, vec2(-0.45, -0.89)), face = max(s, 0.0), dos = max(-s, 0.0), lum;
  if (nuit < 0.5) {
    float a = (x - 0.5) / 0.7, b = (x - 5.5) / 4.0, h = (x - 5.0) / 3.5;
    v = mix(v, vec3(0.17, 0.26, 0.38), exp(-a * a) * 0.09);
    lum = clamp(1.6 - x, 0.0, 1.0) * (0.55 + 0.45 * max(face, dos * dos)) * 0.5 + exp(-b * b) * dos * sqrt(dos) * 0.35 + exp(-h * h) * face * face * 0.25;
  } else {
    float b = (x - 2.0) / 4.0;
    lum = clamp(1.3 - x, 0.0, 1.0) * (0.13 + 0.55 * face * sqrt(face) + 0.34 * dos * dos) + exp(-b * b) * (face * face * 0.1 + dos * dos * 0.06);
  }
  return mix(v, vec3(1.0), clamp(lum, 0.0, 1.0));
}
void main() {
  vec2 c = vec2(gl_FragCoord.x, taille.y - gl_FragCoord.y);
  vec3 v = fond(c);
  if (tel.z + pc.z > 1.0) {
    float e = dehors(c), plein = clamp(0.5 - e, 0.0, 1.0), o = max(dehors(c - vec2(0.0, 9.0 * dp)), 0.0) / dp;
    v = mix(v, nuit < 0.5 ? vec3(0.106, 0.165, 0.267) : vec3(0.0), exp(-o / 11.0) * (nuit < 0.5 ? 0.15 : 0.45) + exp(-o / 2.2) * 0.04);
    if (plein > 0.0) {
      vec2 g = vec2(dehors(c + vec2(1.0, 0.0)) - dehors(c - vec2(1.0, 0.0)), dehors(c + vec2(0.0, 1.0)) - dehors(c - vec2(0.0, 1.0)));
      v = mix(v, verre(c, max(-e, 0.0), g / max(length(g), 0.0001)), plein);
    }
  }
  sortie = vec4(v + (fract(sin(dot(c, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0, 1.0); // un grain invisible, sinon les dégradés font des marches
}`;
const VIVES = ["#0b63e5", "#110be5", "#0bb3e5"];
const ARCS = [[-0.04, -0.2, 0.56], [1.03, 0.6, 0.43], [0.2, 1.42, 0.52]]; // en largeurs de fenêtre, centrés en largeur et hauteur

let u = null;
function preparer() {
  const p = gl.createProgram();
  for (const [type, texte] of [[gl.VERTEX_SHADER, "#version 300 es\nvoid main() { gl_Position = vec4(vec2(gl_VertexID % 2, gl_VertexID / 2) * 4.0 - 1.0, 0, 1); }"], [gl.FRAGMENT_SHADER, DESSIN]]) {
    const s = gl.createShader(type);
    gl.shaderSource(s, texte);
    gl.compileShader(s);
    gl.attachShader(p, s);
  }
  gl.linkProgram(p);
  gl.useProgram(p);
  u = Object.fromEntries(["taille", "dp", "lien", "nuit", "base", "pc", "tel", "message", "casques", "arcs", "vives", "teinte"].map((n) => [n, gl.getUniformLocation(p, n)]));
}
if (!gl) {
  // sans carte graphique : des ronds de verre ordinaire, sur les mêmes courbes
  document.body.style.background = ARCS.map(([x, y, r], i) => `radial-gradient(circle ${r * 100}vw at ${x * 100}vw ${y * 100}vh, color-mix(in srgb, ${VIVES[i]} 6%, var(--fond)), color-mix(in srgb, ${VIVES[i]} 14%, var(--fond)) 99.8%, transparent)`).reverse() + ", var(--fond)";
  toile.hidden = true;
  for (const e of [$("#d-pc"), $("#d-tel")]) { e.classList.add("verre"); vitrer(e); }
} else {
  preparer();
  toile.addEventListener("webglcontextlost", (e) => e.preventDefault());
  toile.addEventListener("webglcontextrestored", () => { preparer(); reveiller(); });
}

/* ---- Ce qui bouge : des ressorts, et rien d'autre */

const ressort = (x, raideur, amorti, fin = 0.0008) => ({ x, v: 0, but: x, raideur, amorti, fin });
const ecart = ressort(1, 120, 10); // 0 : réunies, 1 : séparées
const sorti = ressort(0, 95, 11); // 0 : le téléphone est encore dans le PC
const passe = ressort(1, 60, 15.5); // le trajet d'un message
const pc = { t: ressort(0, 400, 23), x: ressort(0, 190, 11, 0.2), y: ressort(0, 190, 11, 0.2), icone: $("#d-pc") };
const tel = { t: ressort(0, 400, 23), x: ressort(0, 190, 11, 0.2), y: ressort(0, 190, 11, 0.2), icone: $("#d-tel") };
const casques = new Map(); // adresse → sa goutte. x et y se comptent depuis le coin de la scène
const appareil = { pc, tel };
const siens = (g) => [g.t, g.x, g.y, g.r].filter(Boolean);
const ressorts = [ecart, sorti, passe, ...siens(pc), ...siens(tel)];

let precedente = 0, reveille = false;
function reveiller() {
  if (reveille) return;
  reveille = true;
  precedente = 0;
  requestAnimationFrame(avancer);
}
function avancer(t) {
  const dt = precedente ? Math.min(0.05, (t - precedente) / 1000) : 0.016;
  precedente = t;
  let bouge = false;
  viser();
  for (const r of [...ressorts, ...[...casques.values()].flatMap(siens)]) {
    if (reduit.matches) { r.x = r.but; r.v = 0; continue; }
    for (let i = 0; i < 8; i++) {
      r.v += (r.raideur * (r.but - r.x) - r.amorti * r.v) * (dt / 8);
      r.x += r.v * (dt / 8);
    }
    if (Math.abs(r.but - r.x) < r.fin && Math.abs(r.v) < r.fin * 8) { r.x = r.but; r.v = 0; } else bouge = true;
  }
  for (const g of [pc, tel]) if (Math.abs(g.x.x) < 3 && Math.abs(g.x.v) < 40) g.x.amorti = 11;
  for (const [a, g] of casques) if (!g.t.but && g.t.x < 0.02) { casques.delete(a); g.icone.remove(); }
  dessiner();
  if (bouge) return requestAnimationFrame(avancer);
  reveille = false;
}

/** Le PC et le téléphone dans la scène : [x, y, rayon]. k : l'échelle de la scène. */
function appareils() {
  const l = scene.offsetWidth, k = l / 760;
  const loin = (98 + 37 * ecart.x) * k, relie = ecart.but === 0;
  const suit = (a, b) => [a.x.x + (relie ? b.x.x * 0.3 : 0), a.y.x + (relie ? b.y.x * 0.3 : 0)]; // réunies, tirer l'une entraîne un peu l'autre
  const [px, py] = suit(pc, tel), [tx, ty] = suit(tel, pc);
  const x = l / 2 - 12 * k, y = scene.offsetHeight / 2;
  return { k, x, y,
    pc: [x - loin + px, y + py, 98 * k * Math.max(0, pc.t.x)],
    tel: [x - loin + 2 * loin * sorti.x + tx, y + ty, (56 + 24 * Math.min(1, sorti.x)) * k * Math.max(0, tel.t.x)] };
}
export const goutteDuPC = () => { const s = scene.getBoundingClientRect(), a = appareils(); return { x: s.x + a.pc[0], y: s.y + a.pc[1], r: 98 * a.k }; };

/** Donne à chaque casque sa place, là où en sont les deux appareils à cet instant. */
function viser() {
  const a = appareils(), { k } = a, places = Map.groupBy([...casques.values()].filter((g) => !g.tenu), (g) => g.place);
  const poser = (g, x, y, r) => { g.x.but = x; g.y.but = y; g.r.but = r; };
  for (const [cote, sens, bas] of [["pc", -1, 57], ["tel", 1, 47]]) {
    const [x, y] = a[cote], tour = ({ pc: 98, tel: 80 }[cote] + 40) * k;
    // autour, à partir de l'épaule. Quand il y en a beaucoup, ils se serrent
    const autour = places.get(cote) ?? [], pas = Math.min(0.89, 2.67 / Math.max(1, autour.length - 1));
    autour.forEach((g, i) => {
      const angle = Math.PI / 4 + i * pas;
      poser(g, x + sens * Math.sin(angle) * tour, y - Math.cos(angle) * tour, autour.length > 1 ? Math.min(50, (tour / k) * Math.sin(pas / 2) * 0.96) : 52);
    });
    const dedans = places.get("dans-" + cote) ?? [], large = Math.min(38, 84 / Math.max(1, dedans.length - 1));
    dedans.forEach((g, i) => poser(g, x + (i - (dedans.length - 1) / 2) * large * k, y + bas * k, 17));
    for (const g of places.get("sort-" + cote) ?? []) poser(g, x, y, 30);
    $("#d-" + cote).classList.toggle("garde", dedans.length > 0 || appareil[cote].t.but > 1);
  }
  (places.get("deux") ?? []).forEach((g, i, l) => poser(g, a.x + (i - (l.length - 1) / 2) * 112 * k, a.y - 98 * k, 52));
}

function dessiner() {
  const dp = Math.min(devicePixelRatio, 2), l = innerWidth, h = innerHeight, s = scene.getBoundingClientRect(), p = appareils();
  const situer = (g, x, y, t) => {
    g.icone.style.transform = `translate(-50%, -50%) translate(${x}px, ${y}px) scale(${t})`;
    g.icone.style.visibility = t > 0.01 ? "" : "hidden";
  };
  situer(pc, p.pc[0], p.pc[1], Math.max(0, pc.t.x));
  situer(tel, p.tel[0], p.tel[1], Math.max(0, tel.t.x) * Math.max(0, sorti.x));
  for (const g of casques.values()) situer(g, g.x.x, g.y.x, Math.max(0, g.t.x) * (g.icone.matches(".dans") ? Math.max(0.68, p.k) : Math.min(1, g.r.x / 44)));
  const [a, b] = [p.pc, p.tel].map(([x, y, r]) => [x + s.x, y + s.y, r]);
  if (!gl || gl.isContextLost()) return;
  if (toile.width !== Math.round(l * dp) || toile.height !== Math.round(h * dp)) { toile.width = Math.round(l * dp); toile.height = Math.round(h * dp); }
  gl.viewport(0, 0, toile.width, toile.height);
  const st = getComputedStyle(document.body), base = st.backgroundColor.match(/[\d.]+/g).slice(0, 3).map((v) => v / 255), nuit = base[0] < 0.5;
  const v = passe.x, arche = Math.sin(Math.PI * Math.min(1, v));
  gl.uniform2f(u.taille, toile.width, toile.height);
  gl.uniform1f(u.dp, dp);
  gl.uniform1f(u.nuit, nuit ? 1 : 0);
  gl.uniform3fv(u.base, base);
  gl.uniform3fv(u.arcs, ARCS.flatMap(([x, y, r]) => [x * l * dp, y * h * dp, r * l * dp]));
  gl.uniform3fv(u.vives, VIVES.flatMap((c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16) / 255)));
  gl.uniform3f(u.pc, a[0] * dp, a[1] * dp, a[2] * dp);
  gl.uniform3f(u.tel, b[0] * dp, b[1] * dp, b[2] * dp);
  gl.uniform3f(u.message, (b[0] + (a[0] - b[0]) * v) * dp, (b[1] + (a[1] - b[1]) * v - arche * 118) * dp, v < 0.99 ? arche * 24 * dp : 0);
  const eau = new Float32Array(18); // shortcut: six casques à la fois, agrandir le tableau de DESSIN si quelqu'un en connecte plus
  [...casques.values()].slice(0, 6).forEach((g, i) => eau.set([(g.x.x + s.x) * dp, (g.y.x + s.y) * dp, Math.max(0, g.r.x * g.t.x) * p.k * dp], i * 3));
  gl.uniform3fv(u.casques, eau);
  gl.uniform1f(u.lien, (56 + 74 * (1 - Math.min(1, Math.max(0, ecart.x)))) * dp);
  gl.uniform4fv(u.teinte, ecart.but === 0 ? [11 / 255, 91 / 255, 211 / 255, nuit ? 0.22 : 0.12] : nuit ? [35 / 255, 40 / 255, 50 / 255, 0.34] : [1, 1, 1, 0.24]);
  gl.drawArrays(gl.TRIANGLES, 0, 3);
}
new ResizeObserver(reveiller).observe(scene);
addEventListener("resize", reveiller);
matchMedia("(prefers-color-scheme: dark)").addEventListener("change", () => setTimeout(reveiller));
reveiller();

/* ---- Ce qu'Echo-system leur demande */

/**
 * carte : la goutte du PC vient de se former à partir de la carte du code, et le téléphone s'en détache.
 * Sinon les deux gouttes arrivent chacune par son bord de la fenêtre et se rejoignent au milieu.
 */
export function naitre(carte) {
  pc.t.x = pc.t.but = tel.t.x = tel.t.but = 1;
  if (carte) {
    pc.t.v = 2.6;
    setTimeout(() => { sorti.but = 1; reveiller(); }, 160);
  } else {
    sorti.x = sorti.but = 1;
    if (!reduit.matches) for (const [g, sens] of [[pc, -1], [tel, 1]]) {
      g.x.x = sens * innerWidth * 0.75;
      g.x.amorti = 24; // jusqu'à ce qu'elles soient en place, pour ne pas se traverser
    }
  }
  reveiller();
}
/** Le téléphone est réabsorbé. */
export function rentrer() {
  ecart.but = 1;
  sorti.but = 0;
  reveiller();
  return new Promise((fini) => setTimeout(fini, reduit.matches ? 0 : 420));
}
export function cacher() {
  for (const r of [pc.t, tel.t, sorti]) { r.x = r.but = r.v = 0; }
  for (const g of casques.values()) g.icone.remove();
  casques.clear();
  reveiller();
}
export function rapprocher(oui) { ecart.but = oui ? 0 : 1; reveiller(); }
/** Où montrer un casque : dans la bulle où on l'a glissé, contre l'appareil d'où sort le son, ou entre les deux. */
const placer = ({ fixe, ou }) => (fixe && (ou === fixe || ou === "deux") ? "dans-" + fixe : ou);
/** Il y va tout de suite. Son icône bat le temps que la connexion se fasse. */
function partirVers(g, place) {
  if (["pc", "tel"].includes(place) && ["pc", "tel"].includes(g.place) && place !== g.place && !g.lache) g.y.v -= 900 * appareils().k; // il saute par-dessus
  g.place = place;
  g.icone.classList.toggle("dans", place.startsWith("dans-"));
}
/**
 * Montre les casques connectés. faire(adresse, demande) quand on en touche un ou qu'on le glisse ; choisir(ev, casque) pour son menu.
 * Un casque sort de l'appareil où il est, et y rentre quand il se déconnecte. passe : il est en route vers l'appareil où on le montre.
 */
export function poserCasques(liste, faire, choisir) {
  const a = appareils();
  for (const c of liste) {
    let g = casques.get(c.adresse);
    const place = placer(c);
    if (!g) {
      const [x, y] = a[place.replace("dans-", "")] ?? [a.x, a.y];
      g = { t: ressort(0, 200, 15), x: ressort(x, 90, 12.5, 0.2), y: ressort(y, 90, 12.5, 0.2), r: ressort(30, 200, 17, 0.05), icone: el("button", { className: "dedans casque" }, icone("Ecouteurs"), el("strong")) };
      g.icone.oncontextmenu = (e) => choisir(e, g.c);
      g.icone.onclick = (e) => {
        if (g.glisse) return void (g.glisse = false);
        if (g.c.fixe) choisir(e, g.c);
        else if (a[g.c.ou]) {
          const vers = g.c.ou === "pc" ? "tel" : "pc";
          partirVers(g, vers);
          g.icone.classList.add("passe");
          faire(g.c.adresse, vers);
          reveiller();
        }
      };
      tirable(g, faire);
      if (!gl) { g.icone.classList.add("verre"); vitrer(g.icone); }
      casques.set(c.adresse, g);
      scene.append(g.icone);
    }
    g.c = c;
    if (!g.tenu) partirVers(g, place);
    g.icone.classList.toggle("passe", c.passe);
    g.t.but = 1;
    g.icone.querySelector("strong").textContent = c.nom;
    g.icone.title = g.icone.ariaLabel = c.nom + ({ "dans-pc": ", gardé sur ce PC", "dans-tel": ", gardé sur le téléphone", pc: ", sur ce PC", tel: ", sur le téléphone" }[place] ?? "");
  }
  for (const [adresse, g] of casques) if (!liste.some((c) => c.adresse === adresse)) {
    g.t.but = 0;
    g.tenu = false;
    if (g.place) g.place = "sort-" + (g.place.endsWith("tel") ? "tel" : "pc");
  }
  reveiller();
}
/** Une petite goutte passe du téléphone au PC, qui tremble en l'avalant. */
export function passerGoutte() {
  if (!sorti.but || reduit.matches) return;
  passe.x = passe.v = 0;
  passe.but = 1;
  tel.t.v = -1.4;
  setTimeout(() => { pc.t.v = 2.2; pc.x.v = -170; reveiller(); }, 430);
  reveiller();
}

// Un appareil suit la souris de moins en moins, puis revient en tremblant.
for (const g of [pc, tel]) {
  g.icone.onpointerdown = (e) => {
    const depart = [e.clientX - g.x.x, e.clientY - g.y.x];
    g.icone.setPointerCapture(e.pointerId);
    g.icone.onpointermove = (m) => {
      const x = m.clientX - depart[0], y = m.clientY - depart[1], n = Math.hypot(x, y) || 1, k = (110 * Math.tanh(n / 170)) / n;
      Object.assign(g.x, { x: x * k, but: x * k, v: 0 });
      Object.assign(g.y, { x: y * k, but: y * k, v: 0 });
      reveiller();
    };
    g.icone.onpointerup = g.icone.onpointercancel = () => { g.icone.onpointermove = null; g.x.but = g.y.but = 0; reveiller(); };
  };
}
// Un casque suit la souris partout. Lâché dans une bulle, il y reste ; lâché dehors, il suit de nouveau le son.
function tirable(g, faire) {
  const b = g.icone, distance = ([x, y]) => Math.hypot(g.x.x - x, g.y.x - y);
  const visee = (a) => ["pc", "tel"].find((q) => distance(a[q]) < a[q][2] + 8 * a.k);
  b.onpointerdown = (e) => {
    if (e.button) return;
    const debut = [e.clientX, e.clientY], depart = [e.clientX - g.x.x, e.clientY - g.y.x];
    g.glisse = false;
    b.setPointerCapture(e.pointerId);
    b.onpointermove = (m) => {
      if (!g.glisse && Math.hypot(m.clientX - debut[0], m.clientY - debut[1]) < 8) return;
      g.glisse = g.tenu = true;
      Object.assign(g.x, { x: m.clientX - depart[0], but: m.clientX - depart[0], v: 0 });
      Object.assign(g.y, { x: m.clientY - depart[1], but: m.clientY - depart[1], v: 0 });
      const q = visee(appareils());
      b.classList.toggle("dans", !!q); // la bulle s'ouvre pour lui, et il montre comment il y sera
      g.r.but = q ? 17 : 52;
      pc.t.but = q === "pc" ? 1.09 : 1;
      tel.t.but = q === "tel" ? 1.09 : 1;
      reveiller();
    };
    b.onpointerup = b.onpointercancel = (m) => {
      b.onpointermove = b.onpointerup = b.onpointercancel = null;
      if (!g.tenu) return;
      g.tenu = false;
      pc.t.but = tel.t.but = 1;
      const a = appareils(), q = visee(a), proche = distance(a.pc) < distance(a.tel) ? "pc" : "tel", { c } = g;
      let demande = "";
      if (m.type === "pointercancel") demande = "";
      else if (q) demande = c.fixe === q && c.ou === q ? "" : "fixer-" + q;
      else if (c.fixe) demande = "liberer";
      else if (c.ou !== proche) demande = proche;
      // sans attendre la réponse
      g.lache = true;
      partirVers(g, demande.startsWith("fixer") ? "dans-" + q : demande === "liberer" ? (a[c.ou] ? c.ou : c.fixe) : demande || g.place);
      g.lache = false;
      b.classList.toggle("passe", demande === proche || demande.startsWith("fixer") && c.ou !== q);
      if (demande) faire(c.adresse, demande);
      reveiller();
    };
  };
}
