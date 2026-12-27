import { $, el, api, ecouter, synchroniser } from "./base.js";
import { REBOND, venir, cascade, glisser, cadre } from "./mouvement.js";

let e = null;

const ETAPES = [
  { k: "sms", titre: "Lire et envoyer tes SMS", texte: "Pour les afficher ici et sur ton PC, avec les noms de tes contacts." },
  { k: "fiche", titre: "Débloquer l'autorisation", texte: "Android la bloque pour les applis installées à la main. Dans la fiche : les trois points en haut, puis « Autoriser les paramètres restreints »." },
  { k: "rcs", titre: "Recevoir aussi les RCS", texte: "Dans la liste, active « Echo-system : messages RCS ». Google ne les donne que par les notifications." },
  { k: "fond", titre: "Rester relié en arrière-plan", texte: "Sinon Android coupe la liaison quand l'écran s'éteint." },
];
const aFaire = (k) => (k === "fiche" ? e.refus && !e.sms : !e[k]);

function dessiner() {
  const ul = $("#etapes");
  const avant = new Map([...ul.children].map((x) => [x, cadre(x)]));
  const premiere = !ul.connus;
  const neufs = synchroniser(ul, ETAPES.filter((x) => aFaire(x.k)), (x) =>
    el("li", {}, el("button", { className: "touche", onclick: () => api(x.k) }, el("strong", { textContent: x.titre }), el("span", { className: "discret", textContent: x.texte + (x.k === "fond" && e.xiaomi ? " Sur Xiaomi, active aussi « Démarrage automatique » dans la fiche de l'appli." : "") }), el("i", { textContent: "Activer" }))), () => {});
  if (premiere) cascade(neufs, { translate: "-110vw 0" }, 50);
  else {
    for (const [x, b] of avant) if (x.isConnected) glisser(x, b);
    for (const x of neufs) venir(x, { translate: "-110vw 0" });
  }
  document.body.classList.toggle("relie", e.connecte);
  $("#nom").textContent = e.pc || "Aucun PC relié";
  $("#etat").textContent = !e.pc ? "" : e.connecte ? "Relié" : "En attente du PC";
  $("#principal").textContent = e.pc ? "Ouvrir Messages" : "Scanner le QR code";
  $("#principal").disabled = !e.sms;
  $("#oublier").hidden = !e.pc;
}
async function rafraichir() {
  const avant = e;
  e = await api("etat");
  dessiner();
  if (!avant) venir($("#goutte"), { scale: "0" }, REBOND);
  else if (avant.pc !== e.pc || avant.connecte !== e.connecte) venir($("#goutte"), { scale: "1.14 .86" }, REBOND);
}

$("#principal").onclick = () => api(e.pc ? "messages" : "scanner");
$("#oublier").onclick = () => demander(`Retirer ${e.pc} ?`, "Ce PC n'aura plus accès à tes messages.", "Retirer", "oublier");

function demander(titre, texte, oui, action) {
  $("#fiche-titre").textContent = titre;
  $("#fiche-texte").textContent = texte;
  $("#fiche-oui").textContent = oui;
  $("#fiche-oui").hidden = !action;
  const d = $("#fiche");
  d.returnValue = "non";
  if (!d.open) d.showModal();
  venir(d, { scale: "0" }, REBOND);
  d.onclose = () => d.returnValue === "oui" && api(action);
}

ecouter("telephone", {
  etat: rafraichir,
  telephone: rafraichir,
  scan(pc) {
    if (pc) demander(`Relier « ${pc} » ?`, "Ce PC pourra lire et envoyer tous tes messages. Accepte seulement si c'est le tien.", "Relier", "relier");
    else demander("Ce n'est pas le bon code", "Scanne celui qu'affiche Echo-system sur ton PC.", "", "");
  },
});
