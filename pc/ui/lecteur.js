// Lire sans quitter la conversation : les sons dans leur bulle, les vidéos en grand, les PDF et les textes dans une page qui sort de leur bulle.
import { $, el, icone, image, signe } from "./base.js";
import { DOUX, REBOND, SORTIE, venir, partir, cascade, cadre } from "./mouvement.js";
import { minutes, ouvrirPhoto } from "./photo.js";
import { tel } from "./commun.js";

export const media = (p) => p.url ?? "/api/media/" + encodeURIComponent(p.id);
const BARRES = 34;
let enCours = null; // un seul à la fois

/** Un message vocal ou une musique. L'onde gonfle là où on en est, et on la touche pour avancer. sinon() : ce qu'on montre s'il n'est pas lisible. */
export function son(p, sinon) {
  const a = new Audio(media(p)), bouton = el("button", { className: "jouer touche", title: "Lire", ariaLabel: "Lire" }, signe());
  const onde = el("canvas", { width: 300, height: 72 }), temps = el("time"), e = el("div", { className: "son" }, bouton, onde, temps);
  a.preload = "metadata";
  let hauteurs = null, duree = 0, pousse = 0, vague = 0;
  const x = onde.getContext("2d");
  function dessiner() {
    if (!hauteurs) return;
    const pas = onde.width / BARRES, large = pas * .56, t = (a.currentTime / (duree || 1)) * BARRES;
    x.clearRect(0, 0, onde.width, onde.height);
    x.fillStyle = getComputedStyle(e).color;
    hauteurs.forEach((h, i) => {
      const bosse = Math.exp(-((i + .5 - t) ** 2) / 5) * vague, haut = Math.min(onde.height, Math.max(large, onde.height * (.1 + .72 * h) * pousse * (1 + .55 * bosse)));
      x.globalAlpha = i + .5 < t ? 1 : .36;
      x.beginPath();
      x.roundRect(i * pas + (pas - large) / 2, (onde.height - haut) / 2, large, haut, large / 2);
      x.fill();
    });
    temps.textContent = minutes(a.currentTime > 0 ? a.currentTime : duree);
  }
  let anime = 0;
  function image() {
    const joue = !a.paused, [p0, v0] = [pousse, vague];
    pousse += (1 - pousse) * .16;
    vague += ((joue ? 1 : 0) - vague) * .14;
    dessiner();
    anime = joue || Math.abs(pousse - p0) > .001 || Math.abs(vague - v0) > .001 ? requestAnimationFrame(image) : 0;
  }
  const animer = () => (anime ||= requestAnimationFrame(image));
  // l'onde vient du son lui-même
  fetch(media(p)).then((r) => (r.ok ? r.arrayBuffer() : Promise.reject())).then((b) => new OfflineAudioContext(1, 1, 8000).decodeAudioData(b)).then((s) => {
    const v = s.getChannelData(0), bloc = 160, pics = [];
    for (let i = 0; i < v.length; i += bloc) { let m = 0; for (let j = i; j < Math.min(v.length, i + bloc); j++) m = Math.max(m, Math.abs(v[j])); pics.push(m); }
    const haut = pics.reduce((m, p) => Math.max(m, p), .02);
    duree = s.duration;
    hauteurs = Array.from({ length: BARRES }, (_, b) => {
      const l = pics.slice(Math.floor((pics.length * b) / BARRES), Math.floor((pics.length * (b + 1)) / BARRES));
      return l.length ? Math.min(1, Math.max(.08, Math.sqrt(l.reduce((s, x) => s + x, 0) / l.length / haut))) : .08;
    });
    animer();
  }).catch(() => e.isConnected && e.replaceWith(sinon()));
  a.onplay = a.onpause = () => {
    e.classList.toggle("joue", !a.paused);
    bouton.title = bouton.ariaLabel = a.paused ? "Lire" : "Pause";
    animer();
  };
  a.onended = () => { a.currentTime = 0; animer(); };
  bouton.onclick = () => {
    if (!a.paused) return a.pause();
    if (enCours !== a) enCours?.pause();
    enCours = a;
    a.play().catch(() => {});
  };
  const aller = (ev) => { const b = cadre(onde); if (duree) a.currentTime = Math.min(.999, Math.max(0, (ev.clientX - b.x) / b.width)) * duree; animer(); };
  onde.onpointerdown = (ev) => { onde.setPointerCapture(ev.pointerId); aller(ev); };
  onde.onpointermove = (ev) => onde.hasPointerCapture(ev.pointerId) && aller(ev);
  return e;
}
export const silence = () => enCours?.pause();

/** Une vidéo dans sa bulle : sa première image, et un bouton de verre qui la courbe. */
export function film(p, style, sinon) {
  const v = el("video", { src: media(p) + "#t=0.01", muted: true, preload: "metadata", playsInline: true });
  const b = el("button", { className: "image film touche", style, title: "Regarder", ariaLabel: "Regarder la vidéo", onclick: () => { silence(); ouvrirPhoto(v, p.nom || "video.mp4"); } }, v, el("span", { className: "rond verre" }, signe()));
  v.onerror = () => b.replaceWith(sinon());
  return b;
}

/* ---- PDF et textes */

const boite = $("#document"), page = boite.querySelector("div");
let origine = null, ouvert = null;
const depuisLaBulle = () => { const v = cadre(origine); return { clipPath: `inset(${v.y}px ${innerWidth - v.right}px ${innerHeight - v.bottom}px ${v.x}px round 20px)` }; };
/** p : la pièce. bulle : ce qu'on vient de toucher, d'où la page s'ouvre. */
export async function ouvrirDocument(p, bulle, lien) {
  origine = bulle;
  ouvert = p.id;
  page.replaceChildren();
  boite.querySelector("p").textContent = p.nom || "Document";
  Object.assign(boite.querySelector("a"), { href: lien.href, download: lien.download });
  boite.hidden = false;
  boite.animate([depuisLaBulle(), { clipPath: "inset(0 round 0)" }], DOUX);
  for (const e of boite.querySelectorAll(":scope > .verre")) venir(e, { translate: "0 -90px" }, REBOND, { delay: 160 });
  boite.querySelector("button").focus({ preventScroll: true });
  try {
    if (p.type.includes("pdf")) {
      const l = await tel("feuilles", { id: p.id });
      if (ouvert !== p.id) return;
      page.replaceChildren(...l.map(([l, h], i) => {
        const img = el("img", { src: image(`${p.id}#${i}`), width: l, height: h, loading: "lazy", alt: `Page ${i + 1}`, draggable: false });
        img.onclick = () => img.naturalWidth && ouvrirPhoto(img, `${p.nom || "document"}-${i + 1}.jpg`);
        return img;
      }));
      if (!l.length) throw new Error("Ce PDF ne contient aucune page.");
    } else if (p.url && /^audio|ogg$/.test(p.type)) {
      const s = son(p, () => el("p", { className: "discret", textContent: "Ce son ne se lit pas ici." }));
      page.replaceChildren(s);
      s.querySelector("button")?.click();
    } else {
      const t = p.url ? await (await fetch(p.url, { headers: { Range: "bytes=0-400000" } })).text() : await tel("texte", { id: p.id });
      if (ouvert !== p.id) return;
      page.replaceChildren(el("pre", { textContent: t }));
    }
    cascade([...page.children].slice(0, 3), { translate: "0 60vh" }, 50);
  } catch (e) {
    if (ouvert === p.id) page.replaceChildren(el("p", { className: "discret", textContent: e.message }));
  }
}
async function fermer() {
  if (!ouvert) return;
  ouvert = null;
  silence();
  if (origine.isConnected) await partir(boite, depuisLaBulle(), { ...DOUX, duration: 380 });
  else await partir(boite, { translate: "0 100%" }, SORTIE);
  if (!ouvert) boite.hidden = true;
}
boite.querySelector("button").onclick = fermer;
addEventListener("keydown", (e) => { if (e.key === "Escape" && ouvert) { e.stopImmediatePropagation(); fermer(); } }, true);
