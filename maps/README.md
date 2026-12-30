# Echo-maps

La carte, la recherche, les itinéraires, le guidage, les transports en commun et les points relais, pour Android et Windows. Sans compte, sans publicité, sans rien à payer.

Echo-maps est un logiciel libre, sous [licence MIT](LICENSE). Cette licence couvre tout ce dossier, et de quoi le construire et l'essayer : `VERSION`, `.github/`, `android/*.kts`, `android/gradle.properties`, `scripts/faux_carte.py`, `scripts/essai_maps.py` et `scripts/android.py`. Elle ne couvre pas le reste du dépôt.

| Dossier | Contenu |
|---|---|
| `android/` | L'appli du téléphone (Kotlin, Jetpack Compose). `cd ../android && gradle :maps:assembleRelease` |
| `pc/` | L'appli de Windows (Go, WebView2). `pc/fabriquer.sh` fait le programme et l'installateur |
| `commun/` et `pc/commun/` | Le verre, les boutons, les icônes et la fenêtre, qu'Echo-system utilise aussi |
| `carte/` | Les couleurs de la carte et le nom français des genres de lieux, avec le programme qui les range dans les deux applis |

Elle marche seule. Si [Echo-system](../README.md) est installé sur le PC, il lui dit où est le téléphone et lui envoie un lieu.

## D'où viennent les réponses

| Quoi | Source | Conditions |
|---|---|---|
| Carte et recherche | [VersaTiles](https://versatiles.org), données [OpenStreetMap](https://www.openstreetmap.org/copyright) | ODbL |
| Itinéraires en voiture, à vélo, à pied | Le serveur Valhalla de [FOSSGIS](https://valhalla.openstreetmap.de) | Une demande par seconde |
| Transports : arrêts, prochains départs, trajets | [Transitous](https://transitous.org), qui réunit les horaires et le temps réel que [publient les réseaux](https://transitous.org/sources/) | Applis libres, gratuites et sans publicité seulement ; un lien vers ses sources ; se présenter ; les prévenir au-delà d'environ 720 trajets par jour |
| Bureaux et relais de La Poste | [data.laposte.fr](https://data.laposte.fr/datasets/laposte-poincont2) | Licence Ouverte 2.0 |
| Points et casiers Mondial Relay | La liste publique d'InPost, sa maison mère | Demandée au fur et à mesure, jamais recopiée |
| Autres points relais, horaires et numéros des lieux | OpenStreetMap, par [Overpass](https://overpass-api.de) | ODbL |

Ces services reçoivent l'endroit regardé, le texte cherché et les deux bouts d'un trajet, jamais le nom de l'utilisateur. Pickup, Vinted Go, Amazon, UPS et Relais Colis ne publient pas leur liste : on ne montre que ceux que des bénévoles ont notés dans OpenStreetMap. Les essais automatiques remplacent tous ces services par `scripts/faux_carte.py`.

## Éléments d'autres auteurs

- **OpenStreetMap** (les données de la carte), © les contributeurs d'OpenStreetMap, licence ODbL : https://www.openstreetmap.org/copyright
- **VersaTiles** (les couleurs de la carte, d'après son style « colorful », licence MIT, et ses icônes, CC0) : https://github.com/versatiles-org/versatiles-style
- **MapLibre GL JS** (la carte sur le PC), licence BSD à 3 clauses, et **MapLibre Native** (la carte sur le téléphone), licence BSD à 2 clauses : https://maplibre.org
- **Noto Sans** (les noms écrits sur la carte), SIL Open Font License 1.1 : https://notofonts.github.io
- **Figtree** (police), SIL Open Font License 1.1 : https://github.com/erikdkennedy/figtree
- **Lucide** (icônes de l'interface), licence ISC, Copyright (c) Lucide Icons and Contributors : https://lucide.dev
- **L'effet de verre** d'Android suit la méthode de Backdrop de Kyant, licence Apache 2.0 : https://github.com/Kyant0/AndroidLiquidGlass
- **OkHttp**, licence Apache 2.0
