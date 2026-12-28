// La photo ou la vidéo en grand : elle part de sa place dans la conversation et y retourne.
import { $, garnir, signe } from "./base.js";
import { DOUX, REBOND, venir, partir } from "./mouvement.js";
import { vitrer } from "./verre.js";

document.body.insertAdjacentHTML("beforeend", `<div id="photo" role="dialog" aria-label="En grand" hidden><img alt=""><video playsinline hidden></video>
  <button class="rond verre touche" data-ic="Croix" aria-label="Fermer"></button><a class="rond verre touche" data-ic="Enregistrer" title="Enregistrer" aria-label="Enregistrer"></a>
  <div id="lecture" class="verre" hidden><button aria-label="Lire"></button><input type="range" min="0" max="1" step="any" value="0" aria-label="Avancer dans la vidéo"><span></span><button data-ic="HautParleur" title="Couper le son" aria-label="Couper le son"></button></div></div>`);
garnir($("#photo"));
$("#photo").querySelectorAll(".verre").forEach(vitrer);
const boite = $("#photo"), lien = boite.querySelector("a"), film = boite.querySelector("video"), barre = $("#lecture"), temps = barre.querySelector("input");
barre.querySelector("button").append(signe());
let grande = null, origine = null, base = null, zoom = 1, x = 0, y = 0;

const poser = () => (grande.style.transform = `translate(${x}px, ${y}px) scale(${zoom})`);
function mesurer() {
  const [L, H] = [origine.naturalWidth || origine.videoWidth, origine.naturalHeight || origine.videoHeight];
  const k = Math.min(innerWidth / L, innerHeight / H, grande === film ? 4 : 1.5);
  const [l, h] = [L * k, H * k];
  base = { x: (innerWidth - l) / 2, y: (innerHeight - h) / 2, l, h };
  grande.style.cssText = `left:${base.x}px;top:${base.y}px;width:${l}px;height:${h}px`;
  zoom = 1; x = y = 0;
}
// La même image, recadrée dans sa vignette.
function reduite() {
  const v = origine.getBoundingClientRect();
  const k = Math.max(v.width / base.l, v.height / base.h);
  return {
    fond: { clipPath: `inset(${v.y}px ${innerWidth - v.right}px ${innerHeight - v.bottom}px ${v.x}px round 20px)` },
    image: { transform: `translate(${v.x + v.width / 2 - (base.l * k) / 2 - base.x}px, ${v.y + v.height / 2 - (base.h * k) / 2 - base.y}px) scale(${k})` },
  };
}
const PLEIN = { clipPath: "inset(0 round 0)" };

/** vignette : l'image ou la vidéo de la conversation d'où elle part. */
export function ouvrirPhoto(vignette, nom) {
  origine = vignette;
  const video = vignette.tagName === "VIDEO";
  grande = video ? film : boite.querySelector("img");
  for (const e of [film, boite.querySelector("img")]) e.hidden = e !== grande;
  if (video) {
    // l'image de la bulle fait le lien, le temps que la vidéo soit prête
    const c = Object.assign(document.createElement("canvas"), { width: vignette.videoWidth, height: vignette.videoHeight });
    c.getContext("2d").drawImage(vignette, 0, 0);
    film.poster = c.toDataURL("image/jpeg");
  }
  grande.src = lien.href = vignette.src.split("#")[0];
  lien.download = nom;
  boite.hidden = false;
  boite.classList.remove("calme");
  barre.hidden = !video;
  mesurer();
  const r = reduite();
  boite.animate([r.fond, PLEIN], DOUX);
  venir(grande, r.image, DOUX);
  for (const b of boite.querySelectorAll(".rond")) venir(b, { translate: "0 -80px" }, REBOND, { delay: 180 });
  if (video) { venir(barre, { translate: "0 120px" }, REBOND, { delay: 180 }); film.play().catch(() => {}); }
  boite.querySelector("button").focus({ preventScroll: true });
}
async function fermer() {
  if (!origine || boite.hidden) return;
  film.pause();
  const o = origine;
  origine = null;
  if (o.isConnected) {
    if (grande === film && film.readyState > 1) o.currentTime = film.currentTime; // la bulle garde la dernière image vue
    origine = o;
    const r = reduite();
    origine = null;
    boite.animate([PLEIN, r.fond], { ...DOUX, fill: "forwards" });
    partir(barre, { translate: "0 140px" }, { duration: 200, easing: "ease-in" }, { fill: "forwards" });
    await partir(grande, r.image, DOUX, { fill: "forwards" });
  }
  boite.hidden = true;
  film.removeAttribute("src");
  film.load();
  for (const e of [boite, grande, barre]) for (const a of e.getAnimations()) a.cancel();
}

boite.onwheel = (e) => {
  const n = Math.min(8, Math.max(1, zoom * Math.exp(-e.deltaY / 400)));
  const [px, py] = [e.clientX - base.x, e.clientY - base.y]; // le point sous la souris ne bouge pas
  x = px - ((px - x) * n) / zoom;
  y = py - ((py - y) * n) / zoom;
  zoom = n;
  if (zoom === 1) x = y = 0;
  poser();
};
let depart = null, bouge = false;
for (const g of boite.querySelectorAll("img, video")) {
  g.onpointerdown = (e) => { depart = [e.clientX - x, e.clientY - y]; bouge = false; g.setPointerCapture(e.pointerId); };
  g.onpointermove = (e) => {
    if (!depart || zoom === 1) return;
    [x, y] = [e.clientX - depart[0], e.clientY - depart[1]];
    bouge = true;
    poser();
  };
  g.onpointerup = () => (depart = null);
}
const basculer = () => (film.paused ? film.play().catch(() => {}) : film.pause());
boite.onclick = (e) => {
  if (e.target === film) return void (bouge || basculer());
  if (!e.target.closest("a, #lecture") && !bouge && !(zoom > 1 && e.target === grande)) fermer();
};
addEventListener("keydown", (e) => {
  if (boite.hidden) return;
  const pas = { ArrowLeft: -5, ArrowRight: 5 }[e.key];
  if (e.key === "Escape") fermer();
  else if (grande === film && e.key === " ") basculer();
  else if (grande === film && pas) film.currentTime += pas;
  else return;
  e.preventDefault();
  e.stopImmediatePropagation();
}, true);
addEventListener("resize", () => boite.hidden || !origine || mesurer());

/* ---- La barre de lecture. Elle se retire pendant la vidéo quand la souris ne bouge plus. */

const [jouer, muet] = barre.querySelectorAll("button"), compte = barre.querySelector("span");
const minutes = (s) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, "0")}`;
function avancer() {
  const d = film.duration || 0;
  if (!temps.matches(":active")) temps.value = d ? film.currentTime / d : 0;
  temps.style.setProperty("--k", temps.value * 100 + "%");
  compte.textContent = `${minutes(film.currentTime)} / ${minutes(d)}`;
  if (!film.paused) requestAnimationFrame(avancer);
}
film.onplay = film.onpause = () => { barre.classList.toggle("joue", !film.paused); jouer.title = jouer.ariaLabel = film.paused ? "Lire" : "Pause"; bouger(); avancer(); };
film.onloadedmetadata = film.onseeked = avancer;
film.onended = () => { film.currentTime = 0; };
jouer.onclick = basculer;
temps.oninput = () => { film.currentTime = temps.value * (film.duration || 0); avancer(); };
muet.onclick = () => { film.muted = !film.muted; barre.classList.toggle("muet", film.muted); muet.title = muet.ariaLabel = film.muted ? "Remettre le son" : "Couper le son"; };
let minuterie = 0;
function bouger() {
  clearTimeout(minuterie);
  boite.classList.remove("calme");
  if (!barre.hidden) minuterie = setTimeout(() => film.paused || barre.matches(":hover") || boite.classList.add("calme"), 2600);
}
boite.onpointermove = bouger;
