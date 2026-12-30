# Echo-system

Une suite pour relier ses appareils, quelle que soit leur marque.

| Dossier | Contenu |
|---|---|
| `android/` | Echo-system, Messages, Téléphone, Contacts, Echo-pay et Echo-maps pour Android (Kotlin, Jetpack Compose), dans un seul APK |
| `pc/` | Echo-system, Messages, Téléphone et Contacts for Windows, et Echo-maps (Go, WebView2) ; l'interface est dans `pc/ui/`. `pc/mainslibres/` (Rust) fait du PC le kit mains libres du téléphone, et lui fait prendre ou lâcher les casques, et joue dans plusieurs à la fois |
| `carte/` | Les couleurs de la carte d'Echo-maps et le nom français des genres de lieux, avec le programme qui les range dans les deux applis |
| `logos/` | Les logos et les icônes, avec les programmes qui les produisent |
| `scripts/` | Essais automatiques sur un vrai Windows et un Android émulé |

Chaque envoi sur `main` lance les essais. La version est ensuite signée hors de GitHub, puis publiée depuis la branche `publication`, si elle s'installe bien par-dessus la précédente.

Les appareils se relient en Bluetooth ; le Wi-Fi prend le relais ou accélère les photos. La liaison est chiffrée de bout en bout (AES-256-GCM) avec une clé qui ne circule que dans le QR code. Le PC ne garde aucun message sur son disque.

Echo-pay range des codes de fidélité et de billets, dans le téléphone seulement. Il refuse les numéros de carte bancaire : son écran « Payer » est une façade, et c'est l'appli de paiement par défaut du téléphone (Google Wallet…) qui répond au terminal.

Echo-maps dessine les données d'OpenStreetMap. Les morceaux de carte et la recherche viennent de VersaTiles, les itinéraires du serveur Valhalla de FOSSGIS, les horaires et les numéros d'Overpass (`Plan.kt`, `pc/carte.go`). Aucun ne demande de compte ni de clé. Ils reçoivent l'endroit regardé, le texte cherché et les deux bouts d'un trajet, jamais le nom de l'utilisateur. Les essais automatiques les remplacent par `scripts/faux_carte.py`.

Android ne donne pas accès aux RCS de Google. Echo-system les lit dans leurs notifications et y répond avec leur bouton « Répondre » ; il ne voit donc ni ceux d'avant son installation, ni ceux envoyés depuis Google Messages. Quand il peut afficher ses gouttes par-dessus les autres applis, ses notifications remplacent celles des messageries.

Pour les autres applis, Echo-system laisse leur notification en place et coupe seulement la bulle d'Android (`Bulles.kt`) ou la bannière de Windows (`pc/notifs.go`), que sa goutte remplace. Chaque réglage changé est noté et peut être rendu. Rien de ces notifications n'est gardé ni envoyé.
