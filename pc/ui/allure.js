// La couleur et le fond d'une conversation, choisis ici ou sur le téléphone. Mêmes noms, mêmes teintes et mêmes dessins que sur Android (Allure.kt).
import { $, TEINTES, el, icone, image } from "./base.js";
import { DOUX, NET, partir, venir, cadre } from "./mouvement.js";
import { bandeau, tel } from "./messages.js";

const FONDS = [["", "Uni"], ["courbes", "Courbes"], ["degrade", "Dégradé"], ["gouttes", "Gouttes"], ["vagues", "Vagues"]];
const vive = (i) => (i ? TEINTES[i][1] : "#0b63e5"); // 0 : le bleu de l'appli

// La même couleur, un peu plus loin sur le cercle des teintes.
function tourner(hexa, degres) {
  const [r, v, b] = hexa.match(/\w\w/g).map((x) => parseInt(x, 16)), M = Math.max(r, v, b), e = M - Math.min(r, v, b) || 1;
  const t = (60 * (M === r ? (v - b) / e : M === v ? 2 + (b - r) / e : 4 + (r - v) / e) + degres + 720) % 360;
  const f = (n) => { const k = (n + t / 60) % 6; return Math.round(M - e * Math.max(0, Math.min(k, 4 - k, 1))); };
  return `rgb(${f(5)} ${f(3)} ${f(1)})`;
}
const PLUIE = [.16, .1, .085, .62, .06, .035, .84, .16, .11, .4, .2, .05, .08, .3, .04, .7, .33, .06, .28, .4, .12, .92, .44, .045, .58, .5, .085,
  .1, .56, .06, .8, .62, .125, .36, .66, .04, .18, .76, .1, .6, .79, .055, .9, .86, .07, .42, .92, .09, .06, .95, .045];
let numero = 0;
/** Le dessin d'un fond pour une zone de l sur h, dans la couleur vif. */
function motif(nom, vif, l, h) {
  const pale = (jour, d = 0, nuit = jour * 1.5) => { const t = tourner(vif, d); return `light-dark(color-mix(in srgb, ${t} ${jour * 100}%, var(--fond)), color-mix(in srgb, ${t} ${nuit * 100}%, var(--fond)))`; };
  const no = "m" + numero++, arrets = (a, b) => `<stop style="stop-color:${a}"/><stop offset="1" style="stop-color:${b}"/>`;
  const rond = (i, x, y, r, a, b, cx = x, cy = y, cr = r) => `<radialGradient id="${no + i}" gradientUnits="userSpaceOnUse" cx="${cx}" cy="${cy}" r="${cr}">${arrets(a, b)}</radialGradient><circle cx="${x}" cy="${y}" r="${r}" fill="url(#${no + i})"/>`;
  const plein = (couleur) => `<rect width="${l}" height="${h}" style="fill:${couleur}"/>`;
  let s = "";
  if (nom === "courbes") {
    const g = Math.max(l, h * .45);
    s = plein(pale(.05)); // teinté partout : les bulles blanches se voient aussi entre deux courbes
    [[-.1, -.066, .8, 0], [1.046, .61, .73, 26], [.146, 1.07, .8, -22]].forEach(([x, y, r, d], i) => (s += rond(i, x * l, y * h, r * g, pale(.06, d, .13), pale(.14, d, .24))));
  } else if (nom === "degrade") {
    s = `<linearGradient id="${no}" gradientUnits="userSpaceOnUse" x1="0" y1="0" x2="${l * .7}" y2="${h}">${arrets(pale(.26, -16), pale(.1, 26))}</linearGradient>${plein(`url(#${no})`)}`;
  } else if (nom === "gouttes") {
    s = plein(pale(.05));
    // une fenêtre plus large qu'un téléphone : la pluie se répète, retournée une fois sur deux
    const large = Math.min(l, h * .46);
    for (let n = 0; n * large < l; n++) for (let i = 0; i < PLUIE.length; i += 3) {
      const x = (PLUIE[i] + n) * large, y = (n % 2 ? 1 - PLUIE[i + 1] : PLUIE[i + 1]) * h, r = PLUIE[i + 2] * large;
      s += rond(`${n}-${i}`, x, y, r, pale(.05), pale(.22, i % 2 ? -12 : 14), x - r * .34, y - r * .4, r * 1.55) + `<circle cx="${x - r * .4}" cy="${y - r * .44}" r="${r * .13}" style="fill:light-dark(#ffffffe6, #ffffff29)"/>`;
    }
  } else if (nom === "vagues") {
    s = plein(pale(.04));
    for (let i = 0; i < 4; i++) {
      const pts = Array.from({ length: 33 }, (_, p) => `${(l * p) / 32} ${h * (.46 + .15 * i) + Math.sin((p / 32 / (1.5 - .2 * i)) * 2 * Math.PI + 1.9 * i) * h * .035}`);
      s += `<path d="M0 ${h}L${pts.join("L")}L${l} ${h}Z" style="fill:${pale(.09 + .055 * i, i * 9)}"/>`;
    }
  }
  return `<svg viewBox="0 0 ${l} ${h}" preserveAspectRatio="none" aria-hidden="true">${s}</svg>`;
}
const photoDe = (fond) => fond.startsWith("photo:") && image(fond.slice(6));
function dessiner(e, { couleur = 0, fond = "" }, l, h) {
  const photo = photoDe(fond);
  if (photo) e.style.background = `url("${photo}") center / cover`;
  else e.innerHTML = motif(fond, vive(couleur), Math.max(1, l), Math.max(1, h));
  return e;
}

// Le nouveau fond s'étale comme une goutte depuis l'endroit qu'on vient de toucher.
let doigt = { clientX: innerWidth, clientY: 0 }, affiche = "0|";
addEventListener("pointerdown", (e) => (doigt = e), { capture: true, passive: true });
/** Donne à la conversation affichée ses couleurs et son fond. sens : quand on change de conversation, 1 ou -1, et le fond glisse avec elle ; 0, il est déjà en place. */
export async function habiller(f, sens) {
  const a = { couleur: f?.couleur ?? 0, fond: f?.fond ?? "" }, zone = $("main"), [pale, vif] = TEINTES[a.couleur] ?? TEINTES[0];
  const avant = getComputedStyle(zone).getPropertyValue("--accent");
  zone.classList.toggle("motif", !!a.fond);
  zone.classList.toggle("photo", a.fond.startsWith("photo:"));
  zone.classList.toggle("sombre", a.fond.endsWith(".1")); // le téléphone note ainsi les photos sombres
  for (const [nom, v] of [["--accent", vif], ["--lien", `light-dark(${vif}, ${pale})`], ["--carte", `light-dark(color-mix(in srgb, ${vif} 7%, #f1f3f7), color-mix(in srgb, ${vif} 12%, #1a1d24))`]])
    a.couleur ? zone.style.setProperty(nom, v) : zone.style.removeProperty(nom);
  if (sens === undefined) venir(zone, { "--accent": avant }, { duration: 350, easing: "ease-out" });
  const cle = a.couleur + "|" + a.fond;
  if (cle !== affiche) $(".allure")?.marquer();
  if (cle === affiche || (!a.fond && affiche.endsWith("|"))) return void (affiche = cle);
  affiche = cle;
  const fond = $("#fond"), b = cadre(fond), neuf = dessiner(el("i"), a, b.width, b.height);
  const photo = photoDe(a.fond);
  if (photo) await Object.assign(new Image(), { src: photo }).decode().catch(() => {});
  if (cle !== affiche) return;
  const vieux = [...fond.children];
  if (sens !== undefined) {
    fond.append(neuf);
    for (const e of vieux) sens ? partir(e, { translate: `0 ${-100 * sens}%` }, NET, { fill: "forwards" }).then(() => e.remove()) : e.remove();
    return void (sens && venir(neuf, { translate: `0 ${100 * sens}%` }, NET));
  }
  const x = Math.min(b.width, Math.max(0, doigt.clientX - b.x)), y = Math.min(b.height, Math.max(0, doigt.clientY - b.y));
  const loin = Math.hypot(Math.max(x, b.width - x), Math.max(y, b.height - y));
  fond.append(neuf);
  await neuf.animate([{ clipPath: `circle(0px at ${x}px ${y}px)` }, { clipPath: `circle(${loin}px at ${x}px ${y}px)` }], { duration: 520, easing: "cubic-bezier(.3,.05,.2,1)" }).finished;
  for (const e of vieux) e.remove();
}
new ResizeObserver(([x]) => {
  const e = $("#fond").lastElementChild, [couleur, fond] = affiche.split("|");
  if (e && fond && !photoDe(fond)) dessiner(e, { couleur: +couleur, fond }, x.contentRect.width, x.contentRect.height);
}).observe($("#fond"));

/** Les couleurs et les fonds, à poser dans le volet. f : la conversation affichée. */
export function choixAllure(f) {
  const carte = el("div", { className: "carte allure" });
  async function regler(x, b) {
    const avant = { couleur: f.couleur, fond: f.fond };
    Object.assign(f, x);
    if (!b) habiller(f);
    try {
      await tel("apparence", { fil: f.id, couleur: f.couleur ?? 0, fond: f.fond ?? "", ...(b && { b }) });
    } catch (e) {
      Object.assign(f, avant);
      habiller(f);
      bandeau(e.message, 5000);
    }
  }
  const choix = (nom, contenu, clic) => el("button", { type: "button", className: "touche", title: nom, ariaLabel: nom, onclick: clic }, contenu);
  const teintes = el("div", { className: "teintes" }, el("i"), ...TEINTES.map((_, i) => choix(`Couleur ${i + 1}`, el("span", { style: `background:${vive(i)}` }), () => regler({ couleur: i }))));
  const fichier = el("input", { type: "file", accept: "image/*", hidden: true, onchange: async () => {
    const i = await createImageBitmap(fichier.files[0]).catch(() => bandeau("Cette image n'est pas lisible.", 4000));
    fichier.value = "";
    if (!i) return;
    // réduite ici : inutile d'envoyer dix mégaoctets au téléphone
    const k = Math.min(1, 2400 / Math.max(i.width, i.height)), c = el("canvas", { width: i.width * k, height: i.height * k });
    c.getContext("2d").drawImage(i, 0, 0, c.width, c.height);
    regler({}, c.toDataURL("image/jpeg", .9).split(",")[1]);
  } });
  const fonds = el("div", { className: "fonds" }, el("i"));
  carte.append(teintes, fonds, fichier);
  function marquer() {
    const photo = photoDe(f.fond ?? "");
    [...fonds.children].slice(1).forEach((e) => e.remove());
    for (const [nom, titre] of [...FONDS, ["photo", "Ta photo"]]) {
      const v = el("span", { className: "vignette" + (nom ? " motif" : "") });
      if (nom !== "photo") dessiner(v, { couleur: f.couleur, fond: nom }, 100, 74);
      else if (photo) dessiner(v, f);
      else v.append(icone("Image"));
      if (nom !== "photo" || photo) v.append(el("b"), el("b", { style: `background:${vive(f.couleur ?? 0)}` }));
      fonds.append(choix(titre, v, () => (nom === "photo" ? fichier.click() : regler({ fond: nom }))));
      fonds.lastChild.append(titre);
    }
    // les anneaux glissent d'un choix à l'autre
    const place = (l, i) => {
      const a = l.firstChild, b = l.children[i + 1], de = a.dataset.la && cadre(a);
      [...l.children].slice(1).forEach((e) => (e.ariaPressed = String(e === b)));
      const c = b.firstChild;
      a.style.cssText = `left:${c.offsetLeft - 4}px;top:${c.offsetTop - 4}px;width:${c.offsetWidth + 8}px;height:${c.offsetHeight + 8}px`;
      a.dataset.la = 1;
      if (de) venir(a, { translate: `${de.x - cadre(a).x}px ${de.y - cadre(a).y}px` }, DOUX);
    };
    place(teintes, f.couleur ?? 0);
    place(fonds, photo ? FONDS.length : Math.max(0, FONDS.findIndex(([n]) => n === (f.fond ?? ""))));
  }
  carte.marquer = marquer;
  requestAnimationFrame(marquer); // les anneaux ont besoin de la mise en page
  return carte;
}
