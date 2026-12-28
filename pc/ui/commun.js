// Ce que les fenêtres Messages, Contacts et Téléphone ont en commun.
import { $, api } from "./base.js";
import { NET, SORTIE, venir, partir, glisser, cadre, basculer } from "./mouvement.js";

export const tel = (m, p) => api("tel/" + m, p);
export const heure = new Intl.DateTimeFormat("fr", { hour: "2-digit", minute: "2-digit" });
const jourSemaine = new Intl.DateTimeFormat("fr", { weekday: "long" });
const jourMois = new Intl.DateTimeFormat("fr", { day: "numeric", month: "short" });
const jourAn = new Intl.DateTimeFormat("fr", { day: "numeric", month: "short", year: "numeric" });
export const etroit = matchMedia("(max-width: 720px)");
export const minuit = (d) => new Date(d).setHours(0, 0, 0, 0);
export const sansAccent = (s) => s.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
export const chiffres = (s) => s.replace(/\D/g, "");
export const SUR_PLACE = { preventScroll: true }; // ce qui arrive en glissant est encore hors de l'écran : ne pas faire défiler la page vers lui
export const estNumero = (s) => /^\+?[\d\s().-]{3,}$/.test(s);
export const joliNumero = (n) => {
  const d = n.replace(/[^\d+]/g, "").replace(/^\+33/, "0");
  return /^0\d{9}$/.test(d) ? d.match(/../g).join(" ") : n;
};
// +33 6 12… et 06 12… sont le même numéro
export const memeNumero = (a, b) => {
  const [x, y] = [chiffres(a), chiffres(b)];
  return x === y ? x !== "" || a === b : x.length >= 9 && y.length >= 9 && x.slice(-9) === y.slice(-9);
};
/** Un tri par nom ou par numéro : « mar » trouve Inès Martin, « 0639 » trouve 06 39 98 12 01. */
export function correspond(saisie) {
  const q = sansAccent(saisie.trim()), c = chiffres(q).replace(/^0+/, "");
  return (p) => !q || (" " + sansAccent(p.nom)).includes(" " + q) || (c.length > 2 && p.nums.some((n) => chiffres(n).includes(c)));
}

function jour(d) {
  const n = Math.round((minuit(Date.now()) - minuit(d)) / 864e5);
  if (n <= 0) return "";
  if (n === 1) return "Hier";
  if (n < 7) return jourSemaine.format(d);
  return (new Date(d).getFullYear() === new Date().getFullYear() ? jourMois : jourAn).format(d);
}
export const dateCourte = (d) => { const j = jour(d); return !j ? heure.format(d) : /^\p{L}+$/u.test(j) && j !== "Hier" ? j.slice(0, 3) + "." : j; };
export const moment = (d) => { const j = jour(d) || "Aujourd'hui"; return `${j[0].toUpperCase()}${j.slice(1)} ${heure.format(d)}`; };

// Une seule bulle suit la ligne choisie. Elle vient du bord de la liste, et y retourne quand rien n'est choisi.
export const DE_GAUCHE = { translate: "-115% 0" };
const choisie = () => $("nav li > [aria-current=true]")?.parentElement;
export function deplacerChoix() {
  const c = $("#choisi"), li = choisie();
  if (!li) return void (c.hidden || partir(c, DE_GAUCHE, SORTIE).then(() => (c.hidden = !choisie())));
  const nouvelle = c.hidden;
  c.hidden = false;
  const avant = cadre(c);
  c.style.height = li.offsetHeight + "px";
  c.style.transform = `translateY(${li.parentElement.offsetTop + li.offsetTop}px)`;
  if (nouvelle) return void venir(c, DE_GAUCHE);
  if (Math.abs(avant.y - cadre(c).y) < 1) return;
  glisser(c, avant, NET);
}

let minuterie = 0, horsLigne = "";
/** Une phrase en bas de la fenêtre. duree : en ms, sinon elle reste. */
export function bandeau(t, duree = 0) {
  clearTimeout(minuterie);
  if (t) $("#bandeau").textContent = t;
  basculer($("#bandeau"), !!t, { translate: "0 180px" });
  if (t && duree) minuterie = setTimeout(() => bandeau(horsLigne), duree);
}
/** Dit ce qui manque quand le téléphone n'est pas là. e : l'état envoyé par le noyau. */
export function direEtat(e) {
  horsLigne = e.connecte ? "" : e.relie ? `${e.nom} n'est pas joignable. ${e.bt ? "Bluetooth allumé, et à côté ?" : "Même Wi-Fi que le PC ?"}` : "Relie un téléphone dans Echo-system.";
  bandeau(horsLigne);
}

/** Le téléphone lance l'appel ; Téléphone for Windows montre où il en est. */
export async function appeler(num) {
  bandeau("Appel en cours de lancement…");
  try {
    await tel("appeler", { num });
    const page = $("#appel"); // dans Téléphone, l'appel s'affiche déjà
    bandeau(page && !page.hidden ? "" : `Le téléphone appelle ${joliNumero(num)}`, 5000);
    if (!page) await api("ouvrir", { app: "telephone" });
  } catch (e) {
    bandeau(e.message, 6000);
  }
}
