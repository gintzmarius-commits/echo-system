// La photo en grand : elle part de sa place dans la conversation et y retourne.
import { $ } from "./base.js";
import { DOUX, REBOND, venir, partir } from "./mouvement.js";

const boite = $("#photo"), grande = boite.querySelector("img"), lien = boite.querySelector("a");
let origine = null, base = null, zoom = 1, x = 0, y = 0;

const poser = () => (grande.style.transform = `translate(${x}px, ${y}px) scale(${zoom})`);
function mesurer() {
  const k = Math.min(innerWidth / grande.naturalWidth, innerHeight / grande.naturalHeight, 1.5);
  const [l, h] = [grande.naturalWidth * k, grande.naturalHeight * k];
  base = { x: (innerWidth - l) / 2, y: (innerHeight - h) / 2, l, h };
  grande.style.cssText = `left:${base.x}px;top:${base.y}px;width:${l}px;height:${h}px`;
  zoom = 1; x = y = 0;
}
// La même photo, recadrée dans sa vignette.
function reduite() {
  const v = origine.getBoundingClientRect();
  const k = Math.max(v.width / base.l, v.height / base.h);
  return {
    fond: { clipPath: `inset(${v.y}px ${innerWidth - v.right}px ${innerHeight - v.bottom}px ${v.x}px round 20px)` },
    image: { transform: `translate(${v.x + v.width / 2 - (base.l * k) / 2 - base.x}px, ${v.y + v.height / 2 - (base.h * k) / 2 - base.y}px) scale(${k})` },
  };
}
const PLEIN = { clipPath: "inset(0 round 0)" };

export function ouvrirPhoto(img, nom) {
  origine = img;
  grande.src = lien.href = img.src;
  lien.download = nom;
  boite.hidden = false;
  mesurer();
  const r = reduite();
  boite.animate([r.fond, PLEIN], DOUX);
  venir(grande, r.image, DOUX);
  for (const b of boite.querySelectorAll(".rond")) venir(b, { translate: "0 -80px" }, REBOND, { delay: 180 });
  boite.querySelector("button").focus({ preventScroll: true });
}
async function fermer() {
  if (!origine || boite.hidden) return;
  if (!origine.isConnected) return void (boite.hidden = true);
  const r = reduite();
  origine = null;
  boite.animate([PLEIN, r.fond], { ...DOUX, fill: "forwards" });
  await partir(grande, r.image, DOUX, { fill: "forwards" });
  boite.hidden = true;
  for (const e of [boite, grande]) for (const a of e.getAnimations()) a.cancel();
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
grande.onpointerdown = (e) => { depart = [e.clientX - x, e.clientY - y]; bouge = false; grande.setPointerCapture(e.pointerId); };
grande.onpointermove = (e) => {
  if (!depart || zoom === 1) return;
  [x, y] = [e.clientX - depart[0], e.clientY - depart[1]];
  bouge = true;
  poser();
};
grande.onpointerup = () => (depart = null);
boite.onclick = (e) => e.target.closest("a") || bouge || (zoom > 1 && e.target === grande) || fermer();
addEventListener("keydown", (e) => { if (e.key === "Escape" && !boite.hidden) { e.stopImmediatePropagation(); fermer(); } }, true);
addEventListener("resize", () => boite.hidden || mesurer());
