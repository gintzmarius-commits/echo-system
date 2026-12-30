// Bus, trams et trains : les réponses de Transitous, lues et dites comme sur Android (Transports.kt).
import { el, icone } from "./base.js";
import { heure } from "./outils.js";

const VEHICULES = { TRAM: "Tram", FUNICULAR: "Tram", CABLE_CAR: "Tram", SUBWAY: "Metro", METRO: "Metro", FERRY: "Bateau", RAIL: "Train", HIGHSPEED_RAIL: "Train", LONG_DISTANCE: "Train", NIGHT_RAIL: "Train", REGIONAL_FAST_RAIL: "Train", REGIONAL_RAIL: "Train", SUBURBAN: "Train" };
const GENRES = { Bus: "Arrêt de bus", Tram: "Arrêt de tram", Metro: "Arrêt de métro", Train: "Gare", Bateau: "Embarcadère" };
const ORDRE = Object.keys(GENRES);
const signe = (v) => (v === "Metro" ? "Train" : v);
export const SOURCES = "https://transitous.org/sources/";

const ARRETS = ["highway:bus_stop", "railway:station", "railway:halt", "railway:tram_stop", "railway:subway_entrance", "amenity:bus_station", "amenity:ferry_terminal"];
export const estArret = (l) => l.cle.startsWith("arret:") || l.cle === "public_transport" || ARRETS.includes(`${l.cle}:${l.valeur}`);
/** Un arrêt touché sur la carte. genre : celui des carreaux. */
export const arretDeCarte = (nom, place, kind) => ({ nom, place, adresse: "", ...{ bus_stop: { cle: "highway", valeur: "bus_stop", genre: GENRES.Bus }, tram_stop: { cle: "railway", valeur: "tram_stop", genre: GENRES.Tram } }[kind] ?? { cle: "railway", valeur: "station", genre: GENRES.Train } });

export function lireArrets(l, metres) {
  const vus = [];
  for (const o of l) {
    const v = (o.modes ?? []).map((m) => VEHICULES[m] ?? "Bus").sort((a, b) => ORDRE.indexOf(b) - ORDRE.indexOf(a))[0] ?? "Bus"; // une gare où passent aussi des bus reste une gare
    const x = { nom: o.name, place: [o.lon, o.lat], genre: GENRES[v], adresse: "", cle: "arret:" + signe(v), valeur: "", arret: o.id };
    if (!vus.some((y) => y.nom === x.nom && metres(y.place, x.place) < 200)) vus.push(x); // un arrêt a souvent deux poteaux, un par trottoir
  }
  return vus;
}

const clarte = (c) => [0.299, 0.587, 0.114].reduce((s, k, i) => s + (k * parseInt(c.substr(i * 2, 2), 16)) / 255, 0);
const couleur = (c) => (/^[\da-f]{6}$/i.test(c ?? "") ? c : null);
export function lireLigne(o) {
  const fond = couleur(o.routeColor), encre = couleur(o.routeTextColor);
  return {
    nom: o.displayName || o.routeShortName || o.routeLongName || o.agencyName || "", vehicule: VEHICULES[o.mode] ?? "Bus", fond: fond && "#" + fond,
    encre: !fond ? "#ffffff" : encre && Math.abs(clarte(encre) - clarte(fond)) > 0.35 ? "#" + encre : clarte(fond) > 0.6 ? "#000000" : "#ffffff",
  };
}
// la SNCF écrit le numéro du train à la place de sa destination
const vers = (o) => (/\p{L}/u.test(o.headsign ?? "") ? o.headsign : o.tripTo?.name ?? "");

export const lirePassages = (r) => r.stopTimes.flatMap((o) => {
  const supprime = o.cancelled || o.tripCancelled, p = o.place;
  if (!p.departure || (!supprime && o.pickupDropoffType === "NOT_ALLOWED")) return []; // un terminus, ou un arrêt où l'on ne fait que descendre
  return [{ ligne: lireLigne(o), vers: vers(o), heure: Date.parse(p.departure), prevu: Date.parse(p.scheduledDeparture ?? p.departure), direct: o.realTime, supprime, quai: p.track ?? "" }];
});

/** derouler : de quoi lire un tracé (maps.js). */
export const lireVoyages = (r, derouler) => r.itineraries.map((i) => ({
  depart: Date.parse(i.startTime), arrivee: Date.parse(i.endTime),
  troncons: i.legs.map((o) => ({
    ligne: o.mode === "WALK" ? null : lireLigne(o), vers: vers(o), de: o.from.name, a: o.to.name, depart: Date.parse(o.startTime), arrivee: Date.parse(o.endTime), prevu: Date.parse(o.scheduledStartTime),
    direct: o.realTime, supprime: !!o.cancelled, quai: o.from.track ?? "", km: (o.distance ?? 0) / 1000, arrets: (o.intermediateStops?.length ?? 0) + 1, trace: derouler(o.legGeometry.points, 10 ** o.legGeometry.precision),
  })),
})).filter((v) => v.troncons.some((t) => t.ligne));

export const bientot = (h, maintenant = Date.now()) => { const m = Math.floor((h - maintenant) / 6e4); return m < 1 ? "Maintenant" : m < 60 ? `${m} min` : heure.format(h); };
/** À l'heure, en retard, en avance. Vide quand on n'en sait pas plus que la fiche horaire. */
export function ponctualite({ heure: h, prevu, direct, supprime }) {
  const m = Math.trunc((h - prevu) / 6e4);
  return supprime ? "Supprimé" : !direct ? "" : m >= 1 ? `${m} min de retard` : m <= -1 ? `${-m} min d'avance` : "À l'heure";
}

/* ---- Les montrer */
const pastille = (l) => el("b", { className: "ligne", style: `--fond:${l.fond ?? "var(--accent)"};--encre:${l.encre}`, title: l.vehicule === "Metro" ? "Métro" : l.vehicule }, icone(signe(l.vehicule)), l.nom);
const etat = (p) => { const t = ponctualite(p); return t && el("em", { className: t === "À l'heure" ? "juste" : "retard", textContent: t }); };

export const passage = (p) => el("div", { className: "passage" }, pastille(p.ligne), el("span", {}, el("strong", { textContent: p.vers }), p.quai && el("small", { textContent: "Voie " + p.quai })),
  el("span", {}, el("strong", { textContent: p.supprime ? heure.format(p.prevu) : bientot(p.heure) }), etat(p)));

export function voyage(v, duree, clic) {
  const t = v.troncons.find((x) => x.ligne);
  return el("button", { className: "voyage touche", onclick: clic },
    el("header", {}, el("strong", { textContent: `${heure.format(v.depart)} à ${heure.format(v.arrivee)}` }), el("span", { textContent: duree((v.arrivee - v.depart) / 1000) })),
    el("div", { className: "lignes" }, ...v.troncons.map((x) => (x.ligne ? pastille(x.ligne) : x.arrivee - x.depart >= 6e4 && el("small", { title: "À pied" }, icone("Pied"), `${Math.floor((x.arrivee - x.depart) / 6e4)} min`)))),
    el("footer", {}, el("small", { textContent: `${heure.format(t.depart)}, ${t.de}` }), etat({ ...t, heure: t.depart })));
}

export const troncon = (t, but, duree, distance, clic) => {
  const d = duree((t.arrivee - t.depart) / 1000);
  return el("li", {}, el("button", { className: "troncon touche", onclick: clic }, el("time", { textContent: heure.format(t.depart) }), t.ligne
    ? el("span", {}, el("strong", { textContent: t.de + (t.quai && ", voie " + t.quai) }), el("div", { className: "lignes" }, pastille(t.ligne), el("small", { textContent: "vers " + t.vers })), etat({ ...t, heure: t.depart }),
      el("p", { textContent: `Descends à ${t.a} à ${heure.format(t.arrivee)}. ${t.arrets} arrêt${t.arrets > 1 ? "s" : ""}, ${d}.` }))
    : el("span", {}, el("strong", { textContent: "Marche jusqu'à " + (but ?? t.a) }), el("small", { textContent: `${d}, ${distance(t.km)}` }))));
};
