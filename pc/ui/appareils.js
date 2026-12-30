// Ce que Fichiers et Galerie ont en commun : les fichiers des deux appareils, leur chemin d'accès, et ce qui passe de l'un à l'autre.
import { $, api, el, icone } from "./base.js";
import { DOUX, SORTIE, partir, venir } from "./mouvement.js";
import { vitrer } from "./verre.js";

export const AUTRE = { pc: "tel", tel: "pc" };
/** Un geste sur les fichiers d'un appareil, voir pc/fichiers.go. */
export const fichiers = (ou, m, p) => api(`fichiers/${ou}/${m}`, p);
export const adresse = (ou, e) => `/api/fichier/${ou}?chemin=${encodeURIComponent(e.chemin)}`;
export const vignette = (ou, e, cote = 384) => `/api/vignette/${ou}?cote=${cote}&d=${e.date}&chemin=${encodeURIComponent(e.chemin)}`;

const unites = ["Ko", "Mo", "Go", "To"];
export function poids(o) {
  if (o < 1000) return `${o} o`;
  let i = 0;
  for (o /= 1000; o >= 999.5 && i < 3; i++) o /= 1000;
  return o.toLocaleString("fr", { maximumFractionDigits: o < 10 && i ? 1 : 0 }) + " " + unites[i];
}

/** Copie vers l'autre appareil, dans ce dossier ou dans ses téléchargements. */
export const transferer = (de, chemins, dossier = "") => api("transferer", { de, vers: AUTRE[de], chemins, dossier });

let page = null;
const enRoute = new Map();
/** Une goutte de verre en bas de la fenêtre, qui se remplit à mesure que les fichiers arrivent. a : voir avance, dans pc/transfert.go. */
export function suivreTransfert(a) {
  if (a.fini) enRoute.delete(a.id);
  else enRoute.set(a.id, a);
  const t = [...enRoute.values()][0];
  if (!t) {
    const p = page;
    page = null;
    return void (p && partir(p, { translate: "0 160px" }, SORTIE, { fill: "forwards" }).then(() => p.remove()));
  }
  if (!page) {
    page = el("div", { id: "transfert", className: "verre", role: "status" }, el("i"), el("p", {}, el("b"), el("span")), el("button", { className: "touche", title: "Annuler", ariaLabel: "Annuler" }, icone("Croix")));
    document.body.append(vitrer(page));
    venir(page, { translate: "0 160px" }, DOUX);
  }
  page.querySelector("i").style.setProperty("--k", t.total ? t.fait / t.total : 0);
  page.querySelector("b").textContent = t.nom;
  page.querySelector("span").textContent = `${t.vers === "tel" ? "Vers le téléphone" : "Vers ce PC"}, ${poids(t.fait)} sur ${poids(t.total)}`;
  page.querySelector("button").onclick = () => api("annuler", t.id);
}

/** Les fichiers lâchés depuis le bureau de Windows, rangés un par un dans ce dossier. */
export async function deposer(ou, liste, dossier) {
  for (const [i, f] of [...liste].entries()) {
    const id = "depot" + i;
    suivreTransfert({ id, vers: ou, nom: f.name, fait: 0, total: f.size });
    try {
      const r = await fetch(`/api/deposer/${ou}?nom=${encodeURIComponent(f.name)}&date=${f.lastModified}&dossier=${encodeURIComponent(dossier)}`, { method: "POST", body: f });
      if (!r.ok) throw new Error((await r.json()).erreur);
    } finally {
      suivreTransfert({ id, fini: true });
    }
  }
}
