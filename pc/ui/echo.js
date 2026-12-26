import { $, api, ecouter } from "./base.js";

let codes = null;
let minuteur = 0;

async function nouveauQR() {
  clearTimeout(minuteur);
  try {
    codes = await api("associer");
    $("#erreur").textContent = "";
    montrer(false);
    minuteur = setTimeout(nouveauQR, codes.secondes * 900); // avant qu'il expire
  } catch (e) {
    $("#erreur").textContent = e.message;
  }
}

function montrer(apk) {
  $("#qr").src = apk ? codes.apk : codes.qr;
  $("#etapes-apk").hidden = !apk;
  $("#etapes-scan").hidden = apk;
}

function afficher(e) {
  $("#pc").textContent = e.pc;
  $("#tel").hidden = !e.relie;
  $("#suite").hidden = !e.relie;
  document.body.classList.toggle("connecte", e.connecte);
  if (e.relie) {
    $("#tel-nom").textContent = e.nom;
    $("#tel-etat").textContent = e.connecte ? "Connecté" : "Pas joignable";
    $("#aide").textContent = e.connecte
      ? "Les messages arrivent ici en direct."
      : "Vérifie que le téléphone est sur le même Wi-Fi et que Echo-system y est actif. La connexion revient toute seule.";
    clearTimeout(minuteur);
    codes = null;
  } else if (!codes) {
    nouveauQR();
  }
  $("#associer").hidden = e.relie;
}

$("#voir-apk").onclick = () => montrer(true);
$("#voir-scan").onclick = () => montrer(false);
$("#ouvrir-messages").onclick = () => api("ouvrir").catch((e) => ($("#aide").textContent = e.message));
$("#oublier").onclick = () => {
  const d = $("#confirmer");
  d.returnValue = "non";
  d.showModal();
  d.onclose = () => d.returnValue === "oui" && api("oublier");
};

ecouter("echo-system", {
  etat: afficher,
  recu() {
    const o = $("#ondes");
    o.classList.remove("message");
    void o.offsetWidth; // relance l'animation
    o.classList.add("message");
  },
});
