# Echo-system

Une suite pour relier ses appareils, quelle que soit leur marque.

| Dossier | Contenu |
|---|---|
| `pc/` | Echo-system et Messages for Windows (Go, WebView2) |
| `pc/ui/` | L'interface, partagée par le PC et Android |
| `android/` | Echo-system et Messages pour Android (Kotlin) |
| `scripts/` | Essais automatiques sur un vrai Windows et un Android émulé |

Chaque envoi sur `main` lance les essais. La version est ensuite signée hors de GitHub, puis publiée depuis la branche `publication`.

La liaison est chiffrée de bout en bout (AES-256-GCM) avec une clé qui ne circule que dans le QR code. Le PC ne garde aucun message sur son disque.
