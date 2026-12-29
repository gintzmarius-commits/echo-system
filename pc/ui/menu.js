// Le menu d'un clic droit : une goutte de verre sort de la souris, et y retourne quand on choisit ou qu'on clique ailleurs.
import { el, icone } from "./base.js";
import { NET, REBOND, SORTIE, cascade, partir, venir } from "./mouvement.js";
import { vitrer } from "./verre.js";

let fermer = () => {}, change = 0;
/** lignes : [icône, texte, action, rouge]. Une action peut renvoyer { titre, texte, lignes } : le menu devient cette question. texte : sous le titre, en haut du menu. */
export function menu(ev, titre, lignes, texte) {
  ev.preventDefault();
  fermer();
  const source = ev.currentTarget, s = source.getBoundingClientRect();
  const [sx, sy] = ev.clientX || ev.clientY ? [ev.clientX, ev.clientY] : [s.x + 60, s.y + s.height / 2]; // ouvert au clavier
  const e = el("div", { id: "menu", className: "verre", role: "menu", ariaLabel: titre });
  const placer = () => {
    const x = Math.max(8, Math.min(sx, innerWidth - e.offsetWidth - 8)), y = Math.max(8, Math.min(sy, innerHeight - e.offsetHeight - 8));
    Object.assign(e.style, { left: x + "px", top: y + "px", transformOrigin: `${sx - x}px ${sy - y}px` });
  };
  const remplir = (l, question) => e.replaceChildren(...[
    question && el("p", {}, el("b", { textContent: question.titre }), question.texte),
    ...l.filter(Boolean).map(([ic, texte, action, rouge]) => el("button", { role: "menuitem", className: rouge ? "danger" : "", onclick: () => {
      if (performance.now() - change < 350) return; // le deuxième clic d'un double clic ne répond pas à la question
      const suite = action();
      if (!suite?.lignes) return fermer();
      const avant = [e.offsetWidth, e.offsetHeight];
      change = performance.now();
      remplir(suite.lignes, suite);
      placer();
      venir(e, { width: avant[0] + "px", height: avant[1] + "px" }, NET);
      cascade([...e.children], { translate: "100% 0" }, 24, NET);
      e.querySelector("button:last-child").focus({ focusVisible: false });
    } }, icone(ic), texte)),
  ].filter(Boolean));
  const ailleurs = (x) => e.contains(x.target) || fermer();
  const touche = (x) => {
    const l = [...e.querySelectorAll("button")], i = l.indexOf(document.activeElement);
    if (x.key === "Escape" || x.key === "Tab") { x.preventDefault(); x.stopPropagation(); fermer(); }
    else if (x.key === "ArrowDown" || x.key === "ArrowUp") { x.preventDefault(); l[(i + (x.key === "ArrowDown" ? 1 : -1) + l.length) % l.length].focus(); }
  };
  const quitter = (x) => x.target === window && fermer(); // pas le blur d'un bouton du menu
  fermer = () => {
    fermer = () => {};
    source.classList.remove("tenu");
    for (const [n, f] of [["pointerdown", ailleurs], ["keydown", touche], ["wheel", ailleurs], ["blur", quitter], ["resize", quitter]]) removeEventListener(n, f, true);
    if (e.contains(document.activeElement)) source.focus({ preventScroll: true, focusVisible: false });
    partir(e, { scale: "0" }, SORTIE, { fill: "forwards" }).then(() => e.remove());
  };
  for (const [n, f] of [["pointerdown", ailleurs], ["keydown", touche], ["wheel", ailleurs], ["blur", quitter], ["resize", quitter]]) addEventListener(n, f, true);
  document.querySelector("#menu")?.remove();
  remplir(lignes, texte && { titre, texte });
  document.body.append(vitrer(e));
  placer();
  source.classList.add("tenu");
  venir(e, { scale: "0" }, REBOND);
  e.querySelector("button").focus({ focusVisible: false });
}
