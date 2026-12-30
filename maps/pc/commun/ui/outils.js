// Ce que toutes les fenêtres ont en commun, au-delà de base.js : l'heure, les numéros, la phrase du bas.
import { $ } from "./base.js";
import { basculer } from "./mouvement.js";

export const heure = new Intl.DateTimeFormat("fr", { hour: "2-digit", minute: "2-digit" });
export const joliNumero = (n) => {
  const d = n.replace(/[^\d+]/g, "").replace(/^\+33/, "0");
  return /^0\d{9}$/.test(d) ? d.match(/../g).join(" ") : n;
};

let minuterie = 0, fond = "";
/** Une phrase en bas de la fenêtre. duree : en ms, sinon elle reste. */
export function bandeau(t, duree = 0) {
  clearTimeout(minuterie);
  if (t) $("#bandeau").textContent = t;
  basculer($("#bandeau"), !!t, { translate: "0 180px" });
  if (t && duree) minuterie = setTimeout(() => bandeau(fond), duree);
}
/** Celle qui revient quand il n'y a rien d'autre à dire. */
export function bandeauFixe(t) { bandeau((fond = t)); }
