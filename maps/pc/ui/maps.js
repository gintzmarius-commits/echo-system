// Echo-maps : la carte, la recherche, les itinéraires, les transports et les points relais. Les réponses viennent de services libres, par carte.go et relais.go.
// La position vient du téléphone si Echo-system le relie à ce PC, sinon de Windows.
import { $, api, el, icone } from "./base.js";
import { DOUX, NET, REBOND, basculer, cascade, venir } from "./mouvement.js";
import { bandeau, heure, joliNumero } from "./outils.js";
import { menu } from "./menu.js";
import { vitrer } from "./verre.js";
import { SOURCES, arretDeCarte, estArret, lireArrets, lirePassages, lireVoyages, passage, troncon, voyage } from "./transports.js";
import { LngLatBounds, Map as Carte, Marker, setWorkerUrl } from "./carte/maplibre-gl.js";

const TYPES = await (await fetch("carte/types.json")).json();
const RAPIDES = [["Restaurant", "Restaurants", "amenity:restaurant"], ["Cafe", "Cafés", "amenity:cafe"], ["Courses", "Courses", "shop:supermarket"], ["Bus", "Arrêts", "arrets"], ["Colis", "Points relais", "colis"], ["Essence", "Essence", "amenity:fuel"], ["Pharmacie", "Pharmacies", "amenity:pharmacy"], ["Parking", "Parkings", "amenity:parking"]];
const ICONES = { "amenity:restaurant": "Restaurant", "amenity:fast_food": "Restaurant", "amenity:cafe": "Cafe", "amenity:bar": "Cafe", "amenity:pub": "Cafe", "shop:supermarket": "Courses", shop: "Courses", "amenity:fuel": "Essence", "amenity:pharmacy": "Pharmacie", "amenity:hospital": "Pharmacie", "amenity:doctors": "Pharmacie", "amenity:parking": "Parking", "tourism:hotel": "Hotel", colis: "Colis", "arret:Bus": "Bus", "arret:Tram": "Tram", "arret:Train": "Train", "arret:Bateau": "Bateau", "highway:bus_stop": "Bus", "amenity:bus_station": "Bus", "railway:tram_stop": "Tram", railway: "Train" };
const MODES = [["voiture", "Voiture", "En voiture"], ["transports", "Bus", "En transports"], ["velo", "Velo", "À vélo"], ["pied", "Pied", "À pied"]];
const nuit = matchMedia("(prefers-color-scheme: dark)");

/* ---- Echo-system, s'il est sur ce PC, parle au téléphone pour nous */
const { echo } = await api("etat");
const tel = (m, p) => api("echo/tel/" + m, p);
const ICI = echo ? "Là où est ton téléphone" : "Ma position";
$("#ici").title = $("#ici").ariaLabel = ICI;
async function appeler(num) {
  if (!echo) return void navigator.clipboard.writeText(num).then(() => bandeau("Numéro copié", 3000));
  try {
    bandeau("Appel en cours de lancement…");
    await tel("appeler", { num });
    bandeau(`Le téléphone appelle ${joliNumero(num)}`, 5000);
    await api("echo/ouvrir", { app: "telephone" });
  } catch (e) {
    bandeau(e.message, 6000);
  }
}
const naviguer = (u) => api("naviguer", u).catch((e) => bandeau(e.message, 6000));

/* ---- La carte */
if (!document.createElement("canvas").getContext("webgl2")) {
  bandeau("La carte a besoin de la carte graphique de ce PC. Mets à jour son pilote dans Windows Update, puis rouvre Echo-maps.");
  throw new Error("pas de WebGL 2");
}
setWorkerUrl(new URL("carte/maplibre-gl-worker.js", import.meta.url).href);
const garde = JSON.parse(localStorage.getItem("vue") ?? "null") ?? { center: [2.6, 46.6], zoom: 5 }; // la France, la première fois
const habit = async () => ({ ...(await (await fetch(`carte/${nuit.matches ? "nuit" : "jour"}.json`)).json()), sprite: new URL("carte/icones", location).href });
const carte = new Carte({ container: "carte", style: await habit(), ...garde, attributionControl: false, dragRotate: true, maxZoom: 19.5 });
carte.on("moveend", () => localStorage.setItem("vue", JSON.stringify({ center: carte.getCenter().toArray(), zoom: carte.getZoom() })));
nuit.onchange = async () => carte.setStyle(await habit());
carte.on("style.load", tracer);
/** La place prise par la colonne de gauche : ce qu'on montre se centre dans le reste. */
const marges = () => (innerWidth > 720 ? { left: 420, right: 90, top: 60, bottom: 60 } : { left: 50, right: 50, top: $("#cote").offsetHeight + 60, bottom: 60 });

/* ---- Les lieux */
const genre = (cle, valeur) => TYPES[`${cle}:${valeur}`] ?? TYPES[cle] ?? "Lieu";
const signeDe = (l) => ICONES[`${l.cle}:${l.valeur}`] ?? ICONES[l.cle] ?? "Lieu";
function lieu({ geometry, properties: p }) {
  const rue = [p.housenumber, p.street].filter(Boolean).join(" ") || (p.osm_key === "highway" ? "" : p.locality ?? ""), ville = [p.postcode, p.city].filter(Boolean).join(" ");
  const nom = p.name ?? (rue || ville || "Lieu sans nom");
  return {
    nom, cle: p.osm_key, valeur: p.osm_value, genre: p.name ? genre(p.osm_key, p.osm_value) : "Adresse", place: geometry.coordinates, cadre: p.extent, type: p.osm_type, id: p.osm_id,
    adresse: [rue, ville, p.countrycode === "FR" ? "" : p.country].filter((x) => x && x !== nom).join(", "),
  };
}
const demander = (quoi, corps) => api("carte/" + quoi, corps);
const autourDe = () => { const c = carte.getCenter(); return { place: { lon: c.lng, lat: c.lat }, zoom: carte.getZoom() }; };
const enPlace = ([lon, lat]) => ({ lon, lat });
const metres = (a, b) => Math.hypot((a[0] - b[0]) * Math.cos((a[1] * Math.PI) / 180), a[1] - b[1]) * 111195;

/* ---- La feuille de verre : des résultats, un lieu, ou un trajet */
const feuille = $("#feuille");
function montrer(sens, ...contenu) {
  const vieux = feuille.firstElementChild, neuf = el("div", {}, ...contenu);
  if (feuille.hidden || feuille.voulu === false) {
    feuille.replaceChildren(neuf);
    basculer(feuille, true, { translate: "-120% 0" }, DOUX);
    cascade([...neuf.querySelectorAll(".lieu, .fiche > *")].slice(0, 9), { translate: "-60px 0" }, 22);
    return;
  }
  vieux.replaceWith(neuf);
  if (sens) venir(neuf, { translate: `${sens * 60}px 0` }, NET);
}
const cacherFeuille = () => basculer(feuille, false, { translate: "-120% 0" });

let reperes = [];
function poserReperes(l, seul) {
  for (const r of reperes) r.remove();
  reperes = l.map((x, i) => {
    const e = seul ? el("div", { className: "repere" }, el("i")) : el("button", { className: "point", title: x.nom, ariaLabel: x.nom, onclick: (ev) => { ev.stopPropagation(); ouvrirLieu(x); } }, el("i", {}, icone(signeDe(x))));
    venir(e.firstChild, seul ? { translate: "0 -70vh" } : { scale: "0" }, REBOND, { delay: seul ? 0 : i * 22 });
    return new Marker({ element: e }).setLngLat(x.place).addTo(carte);
  });
}
function cadrer(points, r = {}) {
  const b = points.reduce((b, p) => b.extend(p), new LngLatBounds(points[0], points[0]));
  carte.fitBounds(b, { padding: marges(), maxZoom: 16, duration: 900, ...r });
}

/* ---- Chercher */
let resultats = null, demande = 0, attente = 0, depart = null, choisirDepart = null;
const ligne = (l, plus) => el("button", { className: "lieu touche", onclick: () => choisir(l) }, el("i", {}, icone(signeDe(l))), el("span", {}, el("b", { textContent: l.nom }), el("small", { textContent: [l.genre, l.adresse].filter(Boolean).join(", ") })), plus && el("em", { textContent: plus }));
function lister(l, vide) {
  montrer(0, ...(l.length ? l.map((x) => ligne(x, x.loin == null ? null : distance(x.loin))) : [el("p", { className: "phrase", textContent: vide })]));
}
async function chercher() {
  const q = $("#chercher").value.trim(), n = ++demande;
  basculer($("#effacer"), !!q || !!choisirDepart, { scale: "0" }, REBOND);
  if (q.length < 2) return void (q || choisirDepart || accueil());
  try {
    const { features } = await demander("chercher", { q, ...autourDe() });
    if (n !== demande) return; // la suite a déjà été tapée
    resultats = { titre: q, l: features.map(lieu) };
    lister(resultats.l, `Rien trouvé pour « ${q} ».`);
  } catch (e) {
    if (n === demande) montrer(0, el("p", { className: "phrase", textContent: e.message }));
  }
}
const lieuxAutour = async (tag) => {
  if (tag === "arrets") return lireArrets(await demander("arrets", autourDe()), metres);
  if (tag === "colis") return demander("relais", autourDe());
  return (await demander("autour", { tag, ...autourDe() })).features.map(lieu);
};
async function autour(nom, tag) {
  const n = ++demande, ici = carte.getCenter().toArray();
  $("#chercher").value = nom;
  basculer($("#effacer"), true, { scale: "0" }, REBOND);
  try {
    const tous = await lieuxAutour(tag);
    if (n !== demande) return;
    const l = tous.map((x) => ({ ...x, loin: metres(ici, x.place) / 1000 })).sort((a, b) => a.loin - b.loin);
    resultats = { titre: nom, l };
    fermerTrajet();
    poserReperes(l);
    if (l.length) cadrer(l.slice(0, 12).map((x) => x.place));
    lister(l, "Rien de ce genre à moins de 15 km.");
    if (tag === "colis" && l.length) feuille.firstElementChild.append(el("p", { className: "source", textContent: "Sources : La Poste, Mondial Relay et OpenStreetMap" }));
  } catch (e) {
    bandeau(e.message, 6000);
  }
}
function choisir(l) {
  if (!choisirDepart) return ouvrirLieu(l);
  const vers = choisirDepart;
  depart = l;
  finirDepart();
  ouvrirTrajet(vers);
}
function finirDepart() {
  choisirDepart = null;
  $("#chercher").placeholder = "Chercher un lieu ou une adresse";
  $("#chercher").value = "";
}
/** Rien d'ouvert : la carte seule. */
function accueil() {
  resultats = null;
  demande++;
  fermerTrajet();
  poserReperes([]);
  cacherFeuille();
  basculer($("#rapides"), true, { translate: "-120% 0" });
}
$("#rapides").append(...RAPIDES.map(([ic, nom, tag]) => vitrer(el("button", { className: "rapide verre touche", onclick: () => autour(nom, tag) }, icone(ic), nom))));
$("#chercher").oninput = () => { clearTimeout(attente); attente = setTimeout(chercher, 220); };
$("#chercher").onkeydown = (e) => {
  if (e.key === "Escape") $("#effacer").click();
  if (e.key === "Enter") feuille.querySelector(".lieu")?.click();
};
$("#effacer").onclick = (e) => {
  e.preventDefault();
  const vers = choisirDepart;
  finirDepart();
  basculer($("#effacer"), false, { scale: "0" });
  vers ? ouvrirTrajet(vers) : accueil();
};
addEventListener("keydown", (e) => { if (e.ctrlKey && e.key === "f") { e.preventDefault(); $("#chercher").select(); } });

/* ---- Un lieu */
const donnee = (ic, texte, clic) => el(clic ? "button" : "div", { className: "donnee" + (clic ? " touche" : ""), onclick: clic ?? null }, icone(ic), el("span", { textContent: texte }));
const JOURS = { Mo: "lun.", Tu: "mar.", We: "mer.", Th: "jeu.", Fr: "ven.", Sa: "sam.", Su: "dim.", PH: "jours fériés", SH: "vacances scolaires" };
/** « Mo-Fr 08:00-19:00; Su off » devient « lun. à ven. 08:00 à 19:00 », puis « dim. fermé ». */
export const horaires = (h) => h === "24/7" ? "Ouvert jour et nuit" : h.replace(/\b(Mo|Tu|We|Th|Fr|Sa|Su|PH|SH)\b/g, (j) => JOURS[j]).replace(/\b(off|closed)\b/g, "fermé").replace(/([.\d])\s*-\s*(?=[a-z\d])/g, "$1 à ").replace(/\s*;\s*/g, "\n").replace(/,(?=\S)/g, ", ");
const lien = (s) => (/^https?:\/\//.test(s) ? s : "https://" + s);

async function ouvrirLieu(l) {
  fermerTrajet();
  poserReperes([l], true);
  if (l.cadre) carte.fitBounds([[l.cadre[0], l.cadre[3]], [l.cadre[2], l.cadre[1]]], { padding: marges(), maxZoom: 16.5, duration: 900 });
  else carte.easeTo({ center: l.place, zoom: Math.max(carte.getZoom(), 16), padding: marges(), duration: 900 });
  basculer($("#rapides"), false, { translate: "-120% 0" });
  basculer($("#effacer"), true, { scale: "0" }, REBOND);
  $("#chercher").value = l.nom;
  const plus = el("div");
  montrer(1, el("div", { className: "fiche" },
    el("header", {}, el("div", {}, el("h2", { textContent: l.nom }), el("p", { className: "discret", textContent: l.genre })),
      el("button", { className: "touche", ariaLabel: "Fermer", onclick: revenir }, icone("Croix"))),
    el("div", { className: "actions" }, vitrer(el("button", { className: "bouton bleu verre touche", onclick: () => ouvrirTrajet(l) }, icone("Itineraire"), "Itinéraire")), echo && vitrer(el("button", { className: "bouton verre touche", style: "background:var(--verre);color:var(--texte)", title: "Ouvrir ce lieu sur ton téléphone", onclick: () => envoyer(l) }, icone("Telephone"), "Envoyer"))),
    l.adresse && donnee("Lieu", l.adresse), l.horaires && donnee("Horloge", l.horaires), plus));
  if (estArret(l)) suivrePassages(l, plus);
  if (!l.id) return;
  l.tags ??= await demander("fiche", { type: l.type, id: l.id }).then((r) => r.elements?.[0]?.tags ?? {}, () => ({}));
  const t = l.tags, num = t.phone ?? t["contact:phone"], site = t.website ?? t["contact:website"];
  plus.prepend(...[
    t.opening_hours && !l.horaires && donnee("Horloge", horaires(t.opening_hours)),
    num && donnee("Appeler", joliNumero(num.split(";")[0]), () => appeler(num.split(";")[0].trim())),
    site && donnee("Site", lien(site).replace(/^https?:\/\/(www\.)?|\/$/g, ""), () => naviguer(lien(site))),
  ].filter(Boolean));
  cascade([...plus.querySelectorAll(".donnee")], { translate: "0 26px" }, 30);
}
const source = () => el("button", { className: "source touche", textContent: "Horaires : Transitous et ses sources", onclick: () => naviguer(SOURCES) });
/** Les prochains départs d'un arrêt, redemandés chaque minute tant que sa fiche est ouverte. */
async function suivrePassages(l, ou) {
  const boite = el("div", { className: "passages" }, el("p", { className: "phrase", textContent: "Recherche des prochains départs…" }));
  let lus = null, demandes = 0;
  ou.append(boite);
  while (boite.isConnected) {
    if (demandes++ % 4 === 0 && !document.hidden) {
      try {
        const neufs = lirePassages(await demander("passages", { place: enPlace(l.place), arret: l.arret })), premiers = !lus;
        lus = neufs;
        if (premiers) setTimeout(() => cascade([...boite.children].slice(0, 9), { translate: "0 40px" }, 24));
      } catch (e) {
        if (!lus) boite.replaceChildren(el("p", { className: "phrase", textContent: e.message })); // une panne d'un instant n'efface pas ce qu'on lisait
      }
    }
    if (lus) {
      const prochains = lus.filter((p) => p.heure > Date.now() - 3e4);
      boite.replaceChildren(...(prochains.length ? prochains.map(passage) : [el("p", { className: "phrase", textContent: "Aucun départ prévu ici." })]), source());
    }
    await new Promise((f) => setTimeout(f, 15000));
  }
}
function revenir() {
  if (!resultats) return $("#effacer").click();
  $("#chercher").value = resultats.titre;
  poserReperes(resultats.l);
  if (resultats.l.length) cadrer(resultats.l.slice(0, 12).map((x) => x.place));
  basculer($("#rapides"), true, { translate: "-120% 0" });
  lister(resultats.l);
}
async function envoyer(l) {
  try {
    await tel("carte", { nom: l.nom, lon: l.place[0], lat: l.place[1], adresse: l.adresse });
    bandeau(`« ${l.nom} » est sur ton téléphone.`, 5000);
  } catch (e) {
    bandeau(e.message, 6000);
  }
}

// Un clic sur le nom d'un lieu l'ouvre ; un clic droit, n'importe où, dit ce qu'il y a là.
const nommes = (p) => carte.queryRenderedFeatures([[p.x - 5, p.y - 5], [p.x + 5, p.y + 5]]).filter((f) => f.properties.name && /^(poi-|symbol-transit|label-place)/.test(f.layer.id));
carte.on("click", async (e) => {
  const f = nommes(e.point)[0];
  if (!f || $("#chercher").matches(":focus") && !$("#chercher").blur() && choisirDepart) return;
  const place = f.geometry.type === "Point" ? f.geometry.coordinates : e.lngLat.toArray(), nom = f.properties.name;
  if (/^symbol-transit-(bus|tram|station)$/.test(f.layer.id)) return choisir(arretDeCarte(nom, place, f.properties.kind));
  const { features } = await demander("chercher", { q: nom, place: enPlace(place), zoom: 17 }).catch(() => ({ features: [] }));
  const l = features.map(lieu).filter((x) => x.nom === nom && metres(x.place, place) < (/^label-place/.test(f.layer.id) ? 2e4 : 250))[0];
  choisir(l ?? { nom, genre: "Lieu", place, adresse: "" });
});
carte.on("mousemove", (e) => (carte.getCanvasContainer().style.cursor = nommes(e.point).length ? "pointer" : ""));
carte.on("contextmenu", (e) => menu(Object.assign(e.originalEvent, {}), "Cet endroit", [
  ["Lieu", "Qu'y a-t-il ici ?", () => quoi(e.lngLat.toArray(), ouvrirLieu)],
  ["Itineraire", "Aller ici", () => quoi(e.lngLat.toArray(), ouvrirTrajet)],
]));
async function quoi(place, suite) {
  const { features } = await demander("ici", { place: enPlace(place) }).catch(() => ({ features: [] }));
  const l = features[0] && lieu(features[0]);
  suite(l && metres(l.place, place) < 60 ? { ...l, place, cadre: null } : { nom: "Point sur la carte", genre: place.map((x) => x.toFixed(5)).reverse().join(", "), place, adresse: l ? "Près de " + l.nom : "" });
}

/* ---- Où l'on est */
let moi = null;
const parWindows = () => new Promise((f, non) => navigator.geolocation.getCurrentPosition(({ coords: c }) => f({ lon: c.longitude, lat: c.latitude }), () => non(new Error("Ce PC ne sait pas où il est. Allume la localisation dans les réglages de Windows.")), { timeout: 12000, maximumAge: 60000 }));
async function situer() {
  const p = await (echo ? tel("position", {}).catch((e) => parWindows().catch(() => { throw e; })) : parWindows());
  if (!moi) moi = new Marker({ element: el("div", { className: "moi" }, el("i")) }).setLngLat([p.lon, p.lat]).addTo(carte);
  moi.setLngLat([p.lon, p.lat]);
  return [p.lon, p.lat];
}
$("#ici").onclick = () => situer().then((c) => carte.easeTo({ center: c, zoom: Math.max(carte.getZoom(), 15.5), duration: 900 }), (e) => bandeau(e.message, 7000));
$("#plus").onclick = () => carte.zoomIn();
$("#moins").onclick = () => carte.zoomOut();

/* ---- L'itinéraire */
let mode = localStorage.getItem("mode") ?? "voiture", trajet = null, tour = 0;
/** Un tracé de Valhalla : des différences, à six décimales. */
export function derouler(s, precision = 1e6) {
  const l = [], xy = [0, 0];
  for (let i = 0, k = 0; i < s.length; k ^= 1) {
    let v = 0, pas = 0, c;
    do { c = s.charCodeAt(i++) - 63; v |= (c & 31) << pas; pas += 5; } while (c >= 32);
    xy[k] += v & 1 ? ~(v >> 1) : v >> 1;
    if (k) l.push([xy[1] / precision, xy[0] / precision]);
  }
  return l;
}
export const distance = (km) => (km < 0.95 ? `${Math.max(10, Math.round(km * 100) * 10)} m` : `${(km < 10 ? km.toFixed(1) : Math.round(km)).toString().replace(".", ",")} km`);
export const duree = (s) => { const m = Math.max(1, Math.round(s / 60)); return m < 60 ? `${m} min` : `${Math.floor(m / 60)} h ${String(m % 60).padStart(2, "0")}`; };
const VIRAGES = { 4: "Drapeau", 5: "Drapeau", 6: "Drapeau", 9: "LegerDroite", 10: "Droite", 11: "Droite", 12: "DemiTour", 13: "DemiTour", 14: "Gauche", 15: "Gauche", 16: "LegerGauche", 18: "LegerDroite", 19: "LegerGauche", 20: "LegerDroite", 21: "LegerGauche", 23: "LegerDroite", 24: "LegerGauche", 26: "RondPoint", 27: "RondPoint" };

function tracer() {
  // un trajet en transports a un trait par ligne, dans sa couleur ; la marche est en gris
  const donnees = { type: "FeatureCollection", features: (trajet?.traits ?? (trajet ? [{ trace: trajet.ligne }] : [])).map(({ trace, couleur }) => ({ type: "Feature", properties: couleur ? { couleur } : {}, geometry: { type: "LineString", coordinates: trace } })) };
  if (carte.getSource("trajet")) return void carte.getSource("trajet").setData(donnees);
  carte.addSource("trajet", { type: "geojson", data: donnees });
  const large = (k) => ["interpolate", ["linear"], ["zoom"], 8, 4 * k, 14, 7 * k, 18, 15 * k];
  for (const [id, couleur, k] of [["trajet-bord", nuit.matches ? "#0b0d11" : "#ffffff", 1.55], ["trajet-ligne", nuit.matches ? "#8f6bff" : "#7438f6", 1]])
    carte.addLayer({ id, type: "line", source: "trajet", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": id === "trajet-ligne" ? ["coalesce", ["get", "couleur"], couleur] : couleur, "line-width": large(k) } }, "slot-below-symbols");
}
function fermerTrajet() {
  tour++;
  if (!trajet) return;
  trajet = null;
  if (carte.isStyleLoaded()) tracer();
}
async function ouvrirTrajet(vers) {
  const n = ++tour;
  trajet = null;
  if (carte.getSource("trajet")) tracer();
  poserReperes([vers], true);
  basculer($("#rapides"), false, { translate: "-120% 0" });
  $("#chercher").value = "";
  const dit = el("div", { className: "resume" }, el("p", { className: "discret", textContent: "Recherche du chemin…" })), etapes = el("ol", { className: "etapes" });
  const rang = MODES.findIndex((m) => m[0] === mode), choix = el("div", { className: "modes" }, el("i"), ...MODES.map(([m, ic, nom]) => el("button", { title: nom, ariaLabel: nom, ariaPressed: String(m === mode), onclick: () => {
    if (m === mode) return;
    localStorage.setItem("mode", (mode = m));
    choix.style.setProperty("--rang", MODES.findIndex((x) => x[0] === m));
    for (const [i, b] of [...choix.querySelectorAll("button")].entries()) b.ariaPressed = String(MODES[i][0] === m);
    calculer(++tour);
  } }, icone(ic))));
  choix.style.setProperty("--rang", rang);
  montrer(1, el("div", { className: "fiche" },
    el("header", {}, el("div", {}, el("h2", { textContent: "Itinéraire" })), el("button", { className: "touche", ariaLabel: "Fermer", onclick: () => ouvrirLieu(vers) }, icone("Croix"))),
    el("div", { className: "bouts" }, icone("Position"), el("button", { className: "touche", title: "Changer le départ", textContent: depart?.nom ?? ICI, onclick: () => demanderDepart(vers) }), icone("Lieu"), el("span", { textContent: vers.nom })),
    choix, dit, etapes));
  async function calculer(n) {
    try {
      dit.replaceChildren(el("p", { className: "discret", textContent: mode === "transports" ? "Recherche des horaires…" : "Recherche du chemin…" }));
      etapes.replaceChildren();
      const de = depart?.place ?? (await situer());
      if (n !== tour) return;
      if (mode === "transports") return await voyager(n, { de: enPlace(de), vers: enPlace(vers.place), mode });
      const { trip } = await demander("trajet", { de: enPlace(de), vers: enPlace(vers.place), mode });
      if (n !== tour) return;
      const { summary: s, legs: [{ maneuvers, shape }] } = trip;
      trajet = { ligne: derouler(shape) };
      tracer();
      cadrer(trajet.ligne);
      dit.replaceChildren(el("strong", { textContent: duree(s.time) }), el("p", { className: "discret", textContent: `${distance(s.length)}. Arrivée vers ${heure.format(Date.now() + s.time * 1000)} si tu pars maintenant.` }),
        el("div", { className: "actions" }, echo && vitrer(el("button", { className: "bouton bleu verre touche", onclick: () => envoyer(vers) }, icone("Telephone"), "Envoyer au téléphone"))));
      etapes.replaceChildren(...maneuvers.map((m) => el("li", {}, el("button", { className: "etape touche", onclick: () => carte.easeTo({ center: trajet.ligne[m.begin_shape_index], zoom: 17, padding: marges(), duration: 700 }) },
        icone(VIRAGES[m.type] ?? "ToutDroit"), el("span", {}, m.instruction, m.length > 0 && el("small", { textContent: distance(m.length) }))))));
      cascade([...dit.children, ...[...etapes.children].slice(0, 8)], { translate: "0 40px" }, 24);
    } catch (e) {
      if (n === tour) dit.replaceChildren(el("p", { className: "discret", textContent: depart ? e.message : `${e.message} Tu peux aussi choisir un autre départ.` }));
    }
  }
  /** Les trajets possibles, puis le détail de celui qu'on choisit. */
  async function voyager(n, corps) {
    const r = await demander("voyages", corps);
    if (n !== tour) return;
    let l = lireVoyages(r, derouler), suite = r.nextPageCursor;
    if (!l.length) throw new Error(r.direct?.length ? "Pas de transports utiles pour ce trajet : c'est plus court à pied." : "Aucun trajet en transports entre ces deux endroits.");
    const tracerVoyage = (v) => {
      const traits = v.troncons.filter((t) => t.trace.length > 1).map((t) => ({ trace: t.trace, couleur: t.ligne ? t.ligne.fond : "#8c94a6" }));
      trajet = { ligne: traits.flatMap((t) => t.trace), traits };
      tracer();
      if (trajet.ligne.length) cadrer(trajet.ligne);
    };
    const liste = (sens) => {
      etapes.replaceChildren();
      dit.replaceChildren(...l.map((v) => voyage(v, duree, () => detail(v))), suite && el("button", { className: "source suite touche", textContent: "Partir plus tard", onclick: plusTard }), source());
      tracerVoyage(l[0]);
      sens ? venir(dit, { translate: "-60px 0" }, NET) : cascade([...dit.children].slice(0, 8), { translate: "0 40px" }, 24);
    };
    const detail = (v) => {
      dit.replaceChildren(el("button", { className: "retour touche", onclick: () => liste(true) }, icone("Retour"), el("strong", { textContent: `${heure.format(v.depart)} à ${heure.format(v.arrivee)}` }), el("span", { textContent: duree((v.arrivee - v.depart) / 1000) })));
      etapes.replaceChildren(...v.troncons.map((t, i) => troncon(t, i === v.troncons.length - 1 ? vers.nom : null, duree, distance, () => t.trace.length > 1 && cadrer(t.trace))), el("li", {}, source()));
      tracerVoyage(v);
      cascade([...dit.children, ...etapes.children], { translate: "60px 0" }, 24);
    };
    const plusTard = async () => {
      try {
        const p = await demander("voyages", { ...corps, suite });
        if (n !== tour) return;
        suite = p.nextPageCursor;
        l = l.concat(lireVoyages(p, derouler));
        const haut = feuille.firstElementChild.scrollTop;
        liste(true);
        feuille.firstElementChild.scrollTop = haut;
      } catch (e) {
        bandeau(e.message, 6000);
      }
    };
    liste();
  }
  calculer(n);
}
function demanderDepart(vers) {
  choisirDepart = vers;
  $("#chercher").value = "";
  $("#chercher").placeholder = "D'où pars-tu ?";
  $("#chercher").focus();
  basculer($("#effacer"), true, { scale: "0" }, REBOND);
  montrer(1, el("button", { className: "lieu touche", onclick: () => { depart = null; finirDepart(); ouvrirTrajet(vers); } }, el("i", {}, icone("Position")), el("span", {}, el("b", { textContent: ICI }), echo && el("small", { textContent: "Sa position GPS" }))));
}

window.carte = carte; // pour les essais automatiques
