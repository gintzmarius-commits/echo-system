// Le verre liquide en mouvement. Toutes les gouttes sont une seule matière : elles s'étirent, se coupent et se rejoignent.
// À chaque image on calcule, tous les 4 px, la distance au bord de la matière ; un filtre en tire la lentille, la lumière et l'ombre.
// Même optique que les pièces de verre au repos (verre.js), qui reprennent leur place dès que tout est posé.
import { el } from "./base.js";
import { courbure, devier, irise, niveau, svg } from "./verre.js";

const PAS = 4, FORCE = 30, BORD = 25;

/* ---- La matière. x et y sont les centres ; les distances sont positives dedans. */

function boite(x, y, g) {
  const r = Math.min(g.r, g.l / 2, g.h / 2), qx = Math.abs(x - g.x) - g.l / 2 + r, qy = Math.abs(y - g.y) - g.h / 2 + r;
  return r - Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) - Math.min(Math.max(qx, qy), 0);
}
// Un filet entre deux points. fin : son épaisseur au milieu ; sans elle, il va en s'effilant.
function filet(x, y, c) {
  const ux = c.x2 - c.x1, uy = c.y2 - c.y1, u = Math.min(1, Math.max(0, ((x - c.x1) * ux + (y - c.y1) * uy) / (ux * ux + uy * uy || 1)));
  const r = c.fin === undefined ? c.r1 + (c.r2 - c.r1) * u : c.fin + ((u < 0.5 ? c.r1 : c.r2) - c.fin) * Math.abs(2 * u - 1) ** 1.7;
  return r - Math.hypot(x - c.x1 - ux * u, y - c.y1 - uy * u);
}
// Deux bords proches s'attirent et se rejoignent en arrondi, sur k px.
function unir(a, b, k) {
  const h = Math.max(k - Math.abs(a - b), 0) / (k || 1);
  return Math.max(a, b) + (h * h * k) / 4;
}

let l = 0, h = 0, distances, forces, fichier, vide, ligne; // l'image de la matière, un point tous les PAS px
function dimensionner(L, H) {
  l = Math.ceil(L / PAS); h = Math.ceil(H / PAS); ligne = (l * 3 + 3) & ~3;
  distances = new Float32Array((l + 2) * (h + 2));
  forces = new Float32Array(l * h);
  // un BMP : rien à calculer pour l'écrire ni pour le lire
  vide = new Uint8Array(54 + ligne * h);
  const v = new DataView(vide.buffer);
  vide.set([66, 77]);
  for (const [i, x] of [[2, vide.length], [10, 54], [14, 40], [18, l], [22, -h], [26, 1 | (24 << 16)]]) v.setInt32(i, x, true);
  for (let j = 0; j < h; j++) for (let i = 0, p = 54 + j * ligne; i < l; i++, p += 3) vide[p + 1] = vide[p + 2] = 128;
  fichier = vide.slice();
}
/** L'image de la matière : bleu, la distance au bord ; rouge et vert, où aller chercher ce qu'on voit au travers. */
function mouler(gouttes, filets) {
  distances.fill(-99);
  fichier.set(vide);
  let [i0, i1, j0, j1] = [l, 0, h, 0];
  const ajouter = (x0, x1, y0, y1, d, k, force) => {
    const a = Math.max(0, Math.floor(x0 / PAS)), b = Math.min(l, Math.ceil(x1 / PAS)), c = Math.max(0, Math.floor(y0 / PAS)), e = Math.min(h, Math.ceil(y1 / PAS));
    if (a >= b || c >= e) return;
    i0 = Math.min(i0, a); i1 = Math.max(i1, b); j0 = Math.min(j0, c); j1 = Math.max(j1, e);
    for (let j = c; j < e; j++) for (let i = a, n = (j + 1) * (l + 2) + a + 1; i < b; i++, n++) {
      const x = d((i + 0.5) * PAS, (j + 0.5) * PAS);
      if (x > distances[n]) forces[j * l + i] = force;
      distances[n] = unir(distances[n], x, k);
    }
  };
  for (const g of gouttes) ajouter(g.x - g.l / 2 - 32, g.x + g.l / 2 + 32, g.y - g.h / 2 - 32, g.y + g.h / 2 + 32, (x, y) => boite(x, y, g), g.k, g.force);
  for (const c of filets) {
    const r = Math.max(c.r1, c.r2) + 24;
    ajouter(Math.min(c.x1, c.x2) - r, Math.max(c.x1, c.x2) + r, Math.min(c.y1, c.y2) - r, Math.max(c.y1, c.y2) + r, (x, y) => filet(x, y, c), 16, 1);
  }
  for (let j = j0; j < j1; j++) for (let i = i0; i < i1; i++) {
    const n = (j + 1) * (l + 2) + i + 1, d = distances[n], p = 54 + j * ligne + i * 3;
    if (d < -30) continue;
    const gx = distances[n + 1] - distances[n - 1], gy = distances[n + l + 2] - distances[n - l - 2];
    const e = (courbure(Math.max(0, 1 - Math.max(d, 0) / BORD)) * 127.5 * forces[j * l + i]) / (Math.hypot(gx, gy) || 1);
    fichier[p] = Math.min(255, Math.max(0, 127.5 + d * 8));
    fichier[p + 1] = 127.5 + gy * e;
    fichier[p + 2] = 127.5 + gx * e;
  }
  return "data:image/bmp;base64," + (fichier.toBase64?.() ?? btoa(Array.from(fichier, (c) => String.fromCharCode(c)).join("")));
}

/* ---- Le filtre : la lentille, la teinte, un creux sombre près du bord, deux arêtes claires et l'ombre portée */

const voile = el("div", { id: "liquide", hidden: true });
voile.dataset.verre = "matiere";
voile.style.backdropFilter = "url(#matiere)";
document.body.append(voile);
const tirerDe = (rvb, nom) => `<feColorMatrix in="c" values="0 0 0 0 1 0 0 0 0 1 0 0 0 0 1 ${rvb}" result="${nom}"/>`;
const encre = (couleur, forme, nom) => `<feFlood style="flood-color:${couleur}"/><feComposite in2="${forme}" operator="in" result="${nom}"/>`;
let pour = "";
function preparer(L, H, couleur = "") {
  if (pour === [L, H, niveau, couleur].join()) return;
  pour = [L, H, niveau, couleur].join();
  dimensionner(L, H);
  voile.style.width = L + "px"; voile.style.height = H + "px";
  svg.querySelector("#matiere")?.remove();
  svg.insertAdjacentHTML("beforeend", `<filter id="matiere" x="0" y="0" width="${L}" height="${H}" filterUnits="userSpaceOnUse" primitiveUnits="userSpaceOnUse" color-interpolation-filters="sRGB">
    <feImage x="0" y="0" width="${l * PAS}" height="${h * PAS}" preserveAspectRatio="none" result="c"/>
    <feFlood style="flood-color:var(--fond)"/><feComposite in="SourceGraphic" result="s"/>
    ${niveau > 1 ? irise(2 * FORCE) : devier("s", 2 * FORCE, "v")}<feMerge result="v"><feMergeNode/></feMerge>
    ${tirerDe("0 0 31.9 0 -15.45", "plein")}${tirerDe("0 0 31.9 0 -17", "dedans")}
    <feFlood flood-color="#fff" flood-opacity="0" result="a"/><feFlood flood-color="#fff" flood-opacity="0" result="b"/><feMerge result="corps"><feMergeNode in="a"/><feMergeNode in="b"/></feMerge>
    ${encre("var(--verre)", "corps", "teinte")}
    ${tirerDe("0 0 -4.55 0 3.27", "x")}<feComposite in2="corps" operator="in" result="x"/>${encre("var(--creux)", "x", "creux")}
    ${tirerDe("1.6 1.6 0 0 -1.75", "x")}<feComposite in2="dedans" operator="out" result="x"/>${encre("var(--reflet)", "x", "haut")}
    ${tirerDe("-1.6 -1.6 0 0 1.45", "x")}<feComposite in2="dedans" operator="out" result="x"/>${encre("var(--reflet-2)", "x", "bas")}
    ${couleur && `<feFlood style="flood-color:${couleur}" flood-opacity="0" result="encre"/>`}<feMerge><feMergeNode in="v"/>${couleur && '<feMergeNode in="encre"/>'}<feMergeNode in="teinte"/><feMergeNode in="creux"/><feMergeNode in="haut"/><feMergeNode in="bas"/></feMerge><feComposite in2="plein" operator="in" result="g"/>
    ${tirerDe("0 0 1.1 0 -.2", "x")}<feOffset dy="6" result="x"/>${encre("var(--ombre)", "x", "ombre")}
    <feMerge><feMergeNode in="ombre"/><feMergeNode in="g"/></feMerge></filter>`);
}
function montrer(gouttes, filets, corps) {
  const f = svg.querySelector("#matiere"), poser = (e, o) => { for (const k in o) e.setAttribute(k, o[k]); };
  poser(f.querySelector("feImage"), { href: mouler(gouttes, filets) });
  const zones = f.querySelectorAll("feFlood[flood-opacity]");
  corps.slice(0, zones.length).forEach(([g, opacite, y2 = 0], i) => poser(zones[i], g ? { x: g.x - g.l / 2 - 24, y: g.y - g.h / 2 - 24, width: g.l + 48, height: Math.max(g.h + 48, y2 - g.y + g.h / 2 + 24), "flood-opacity": opacite } : { "flood-opacity": 0 }));
  voile.hidden = false;
}

/* ---- Le vol : des ressorts, et la matière qui retient la goutte avant de la laisser partir */

const TENUE = 85; // le filet entre les deux gouttes s'étire jusque-là, puis se rompt
const COTES = ["x", "y", "l", "h"];
const milieu = (b) => ({ x: b.x + b.width / 2, y: b.y + b.height / 2, l: b.width, h: b.height });
const goutte = (o, r) => ({ ...o, r, k: 0, force: 1, v: { x: 0, y: 0, l: 0, h: 0 } });
function tirer(g, but, raideur, amorti, s) {
  for (const c of COTES) { g.v[c] += (raideur * (but[c] - g[c]) - amorti * g.v[c]) * s; g[c] += g.v[c] * s; }
}
const posee = (g, but) => COTES.every((c) => Math.abs(g.v[c]) < 9 && Math.abs(but[c] - g[c]) < 0.5);
const borner = (x, a, b) => Math.min(b, Math.max(a, x));
// Une goutte qui file s'allonge dans le sens de sa course.
function elancee(g, r = g.h / 2) {
  const x = Math.min(26, Math.abs(g.v.x) * 0.013), y = Math.min(16, Math.abs(g.v.y) * 0.011);
  return { ...g, l: g.l + x - y * 0.5, h: Math.max(12, g.h + y - x * 0.35), r };
}

let vol = null;
/**
 * Une goutte se détache d'une pièce de verre, file jusqu'à `but` et s'y pose. S'il y en a déjà une là-bas, elles se rejoignent.
 * base() : la place de la pièce qui reste ; de : d'où elle arrive ; bout(b) : la partie qui s'en va. Sans base, la goutte tombe du haut.
 * vieille : la goutte déjà posée. encre : la couleur que la goutte perd en route. nom : la pièce d'où elle part.
 * suivre({ base, goutte, libre, rompu }) : à chaque image, pour déplacer ce que les gouttes portent.
 * Répond vrai une fois tout posé, faux si un autre vol a pris la suite.
 */
export function detacher({ nom, base, de, rayon, bout, but, vieille, encre, suivre }) {
  const f = { ...milieu(but), r: but.height / 2 }, avant = vol;
  // un clic en plein vol : la goutte déjà partie continue vers le même endroit
  const vieilles = avant ? [...avant.vieilles, ...(avant.libre ? [Object.assign(avant.F, { enVol: true })] : [])] : [];
  if (vieille && !avant) vieilles.push(goutte(milieu(vieille), but.height / 2));
  const lieu = base && (() => milieu(base())), B = base && ((avant?.nom === nom && avant.B) || goutte(milieu(de), rayon));
  const F = goutte(base ? bout(lieu()) : { x: f.x - f.l / 2 + f.h / 2, y: -f.h, l: f.h, h: f.h }, f.r);
  avant?.finir(false);
  let age = 0, libre = base ? 0 : 1, rompu = base ? 0 : 1, touche = 0, precedente = 0, sens = null, attache = null, finir;
  const fini = new Promise((r) => (finir = r));
  const moi = (vol = { B, F, vieilles, nom, get libre() { return libre; }, finir });

  const [L, H] = [Math.max(but.right, base ? Math.max(de.right, base().right) : 0) + 40, Math.max(but.bottom, base ? Math.max(de.bottom, base().bottom) : 0) + 40];
  preparer(Math.min(innerWidth, Math.ceil(L / 40) * 40), Math.min(innerHeight, Math.ceil(H / 40) * 40), encre);

  const rond = { x: f.x - f.l / 2 + f.h / 2, y: f.y, l: f.h, h: f.h }; // elle arrive ronde, puis s'ouvre
  function pas(s) {
    const b = lieu?.();
    if (B) tirer(B, b, 520, rompu ? 21 : 32, s);
    const reste = Math.hypot(rond.x - F.x, rond.y - F.y) || 1;
    if (!libre) {
      Object.assign(F, bout(B));
      if (age > 60 && Math.abs(B.x - b.x) + Math.abs(B.y - b.y) < 14) { libre = age; Object.assign(F, bout(b)); }
    } else if (!rompu) {
      // elle sort par le haut s'il y a la place, sinon par le côté, puis tourne vers son but
      const ecart = -boite(F.x, F.y, B) - F.h / 2, u = borner(ecart / 24 + 1, 0, 1), q = 1 - Math.exp(-s / 0.035);
      const parHaut = B.y - B.h / 2 - F.h - 60 > f.y, ux = (rond.x - F.x) / reste + (parHaut ? 0 : 0.6), uy = (rond.y - F.y) / reste - (parHaut ? 0.9 : 0), n = Math.hypot(ux, uy) || 1;
      const vite = 2600 + (620 - 2600) * u;
      F.v.x += ((ux / n) * vite - F.v.x) * q;
      F.v.y += ((uy / n) * vite - F.v.y) * q;
      F.x += F.v.x * s; F.y += F.v.y * s;
      if (ecart > TENUE || reste < 60) {
        rompu = age;
        sens = [F.v.x, F.v.y].map((x) => x / (Math.hypot(F.v.x, F.v.y) || 1));
        B.v.l -= 330; B.v.h += 150; // ce qui reste se referme d'un coup
      }
    } else {
      const c = reste < 110 || touche ? f : rond;
      tirer(F, c, 90 + 230 * borner((age - rompu) / 90, 0, 1), 25, s);
    }
    if (libre && reste < f.h * 1.6 && !touche) {
      touche = age;
      for (const v of vieilles) v.v.x += F.v.x * 0.2; // elle est poussée par celle qui arrive
    }
    for (const v of vieilles) if (touche || v.enVol) tirer(v, f, 300, 21, s);
  }
  // là où la goutte tient encore à la pièce
  const lien = () => [borner(F.x, B.x - B.l / 2 + 24, B.x + B.l / 2 - 24), borner(F.y, B.y - B.h / 2 + 24, B.y + B.h / 2 - 24)];
  function dessiner() {
    if (B) B.force = 0.45 * (rompu ? borner(1 - (age - rompu) / 170, 0, 1) : Math.min(1, age / 70)); // on lit encore la ligne au travers
    const g = [], c = [], b = B && elancee(B, rayon), n = elancee(F);
    if (B && B.force > 0) g.push({ ...b, k: 0, force: B.force });
    if (B && libre && !rompu) {
      const e = borner((-boite(F.x, F.y, B) - F.h / 2) / TENUE, 0, 1);
      attache = lien();
      c.push({ x1: attache[0], y1: attache[1], r1: 22, x2: F.x, y2: F.y, r2: F.h * 0.4, fin: 15 * (1 - e) ** 1.3 + 1.3 });
    } else if (sens && age - rompu < 150) {
      const q = (1 - (age - rompu) / 150) ** 2, [x, y] = attache;
      if (B.force > 0) c.push({ x1: x, y1: y, r1: 20 * q, x2: x + sens[0] * (24 + 44 * q), y2: y + sens[1] * (24 + 44 * q), r2: 1 });
      c.push({ x1: F.x, y1: F.y, r1: F.h * 0.4, x2: F.x - sens[0] * (F.h * 0.4 + 50 * q), y2: F.y - sens[1] * (F.h * 0.4 + 50 * q), r2: 1 });
    }
    if (libre || !B) g.push({ ...n, k: rompu ? 26 : 24 * Math.min(1, (age - libre) / 60) });
    for (const v of vieilles) g.push({ ...elancee(v), k: 26 * borner((Math.abs(v.x - F.x) + Math.abs(v.l - F.l)) / 60, 0, 1) });
    const pose = borner(1 - Math.hypot(f.x - F.x, f.y - F.y) / (Math.hypot(f.x - (B?.x ?? f.x), f.y - (B?.y ?? -90)) || 1), 0, 1);
    montrer(g, c, [[libre ? n : null, pose], [vieilles[0], 1], [libre ? n : null, 0.84 * Math.max(0, 1 - pose * 1.2) ** 1.5, rompu ? 0 : B?.y + B?.h]]);
    suivre({ base: b, plate: !B?.force, goutte: F, libre: !!libre, rompu: !!rompu });
  }
  function image(t) {
    if (vol !== moi) return;
    const dt = precedente ? Math.min(50, t - precedente) : 16;
    precedente = t; age += dt;
    for (let r = dt; r > 0; r -= 4) pas(Math.min(r, 4) / 1000);
    if (age > 1800 || (rompu && !B?.force && posee(F, f) && (!B || posee(B, lieu())) && vieilles.every((v) => posee(v, f)))) {
      vol = null;
      voile.hidden = true;
      return finir(true);
    }
    dessiner();
    requestAnimationFrame(image);
  }
  dessiner();
  requestAnimationFrame(image);
  return fini;
}
// La première goutte ne doit pas attendre que le navigateur ait appris à calculer vite.
requestIdleCallback(() => {
  preparer(640, 400);
  for (let i = 0; i < 12; i++) mouler([{ x: 200, y: 200 + i, l: 300, h: 68, r: 22, k: 20, force: 1 }, { x: 400, y: 90, l: 58, h: 58, r: 29, k: 20, force: 1 }], [{ x1: 200, y1: 200, r1: 20, x2: 400, y2: 90, r2: 20, fin: 4 }]);
});
