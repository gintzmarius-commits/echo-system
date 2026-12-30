import { $, el, icone } from "./base.js";
import { DOUX, venir } from "./mouvement.js";

const moteur = window.chrome?.webview, lignes = $("#lignes");
let n = 0;
const ordre = (m, p = {}) => moteur?.postMessage({ m, n, ...p });

moteur?.addEventListener("message", ({ data }) => {
  n = data.n;
  lignes.replaceChildren(...data.l.flatMap((x, i) => {
    const b = el("button", { role: "menuitem", disabled: x.eteint, className: x.rouge ? "danger" : "", onclick: () => ordre("choisi", { i }) }, icone(x.ic), el("span", { textContent: x.texte }));
    return x.trait ? [el("hr"), b] : [b];
  }));
  const b = lignes.getBoundingClientRect();
  ordre("taille", { l: Math.ceil(b.width), h: Math.ceil(b.height) });
  [...lignes.children].forEach((e, i) => venir(e, { translate: `0 ${-8 - i * 5}px` }, DOUX)); // les lignes se déplient
});
addEventListener("keydown", (e) => {
  const l = [...lignes.querySelectorAll("button:enabled")], i = l.indexOf(document.activeElement);
  if (e.key === "Escape") ordre("choisi", { i: -1 });
  else if (e.key === "ArrowDown" || e.key === "ArrowUp") l[(i + (e.key === "ArrowDown" ? 1 : l.length - 1 + (i < 0))) % l.length]?.focus();
  else return;
  e.preventDefault();
});
ordre("pret");
