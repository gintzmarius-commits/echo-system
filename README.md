# Echo-system

Une suite pour relier ses appareils, quelle que soit leur marque.

Seul le dossier `maps/` est sous licence libre. Le reste du code est visible, mais tous droits réservés.

| Dossier | Contenu |
|---|---|
| `maps/` | **Echo-maps**, une appli à part, libre et gratuite (licence MIT, voir [maps/README.md](maps/README.md)), pour Android et Windows, et ce qu'elle partage avec le reste : le verre, les boutons, les icônes, la fenêtre |
| `android/` | Echo-system, Messages, Téléphone, Contacts, Echo-pay, Fichiers, Galerie et Navigateur pour Android (Kotlin, Jetpack Compose), dans un seul APK |
| `pc/` | Echo-system, Messages, Téléphone, Contacts, Fichiers, Galerie et Navigateur for Windows (Go, WebView2) ; l'interface est dans `pc/ui/`. `pc/mainslibres/` (Rust) fait du PC le kit mains libres du téléphone, et lui fait prendre ou lâcher les casques, et joue dans plusieurs à la fois |
| `logos/` | Les logos, avec le programme qui les produit |
| `scripts/` | Essais automatiques sur un vrai Windows et un Android émulé |

Chaque envoi sur `main` lance les essais. La version est ensuite signée hors de GitHub, puis publiée depuis la branche `publication`, si elle s'installe bien par-dessus la précédente.

Les appareils se relient en Bluetooth ; le Wi-Fi prend le relais ou accélère les photos. La liaison est chiffrée de bout en bout (AES-256-GCM) avec une clé qui ne circule que dans le QR code. Le PC ne garde aucun message sur son disque.

Fichiers et Galerie font les mêmes gestes des deux côtés (`pc/fichiers.go`, `Fichiers.kt`), et le PC porte les copies (`pc/transfert.go`). Le PC voit la mémoire du téléphone une fois l'accès donné dans Android. Le téléphone, lui, peut toujours envoyer un fichier dans les téléchargements du PC, mais il ne voit les dossiers de l'utilisateur (Bureau, Documents, Images…) que si on l'a permis sur le PC, et jamais le reste du disque. Une page web ou un programme venu de l'autre appareil ne s'ouvre pas dans nos fenêtres.

Navigateur montre les pages avec le moteur du système : WebView sur Android (`Toile.kt`), WebView2 sur Windows (`pc/navigateur_windows.go`), tous deux tenus à jour sans nous. Sur le PC, les pages et l'interface partagent un seul moteur mais pas leur profil : aucun site ne peut approcher le jeton du noyau. Rien de l'interface ne peut passer devant une page ; c'est donc la page qui descend, comme un store, pour laisser voir la recherche. Sur Android, les régies de `regies.txt` ne sont pas chargées ; sur Windows, c'est la protection d'Edge, réglée au plus fort. Téléchargements, questions des pages, autorisations et clic droit passent par notre interface (`pc/navigateur_demandes_windows.go`, `Arrivages.kt`) ; restent à Edge l'aperçu avant impression et la proposition de retenir un mot de passe. Une extension vient du magasin d'Edge ou de Chrome, et n'est dépliée que si le paquet est signé par la clé dont elle tire son nom (`pc/extensions.go`) ; WebView2 ne la met pas à jour, et le moteur d'Android n'en accepte aucune. La barre de l'écran d'accueil (`BarreAccueil.kt`, `ui/Recherche.kt`) est un widget dont le verre est peint d'avance avec le fond d'écran, si l'utilisateur a permis de le voir ; il reste sur le téléphone. Les pages de résultats de Google perdent leur barre de recherche avant d'être dessinées, et rien d'autre n'y est changé. Favoris et onglets ouverts passent d'un appareil à l'autre par la liaison chiffrée (`Carnet.kt`, `pc/navigation.go`) ; l'historique ne quitte pas l'appareil, et les onglets du téléphone ne sont jamais écrits sur le disque du PC. Un appareil ne peut faire ouvrir à l'autre qu'une adresse « http » ou « https ».

Echo-pay range des codes de fidélité et de billets, dans le téléphone seulement. Il refuse les numéros de carte bancaire : son écran « Payer » est une façade, et c'est l'appli de paiement par défaut du téléphone (Google Wallet…) qui répond au terminal.

Echo-system ne contient rien d'Echo-maps. Sur le téléphone, il ouvre un lieu par un lien « geo: », dans Echo-maps ou dans une autre appli de cartes (`Cartes.kt`). Sur le PC, c'est Echo-maps qui lui demande où est le téléphone, ou de lui montrer un lieu.

Android ne donne pas accès aux RCS de Google. Echo-system les lit dans leurs notifications et y répond avec leur bouton « Répondre » ; il ne voit donc ni ceux d'avant son installation, ni ceux envoyés depuis Google Messages. Quand il peut afficher ses gouttes par-dessus les autres applis, ses notifications remplacent celles des messageries.

Pour les autres applis, Echo-system laisse leur notification en place et coupe seulement la bulle d'Android (`Bulles.kt`) ou la bannière de Windows (`pc/notifs.go`), que sa goutte remplace. Chaque réglage changé est noté et peut être rendu. Rien de ces notifications n'est gardé ni envoyé.
