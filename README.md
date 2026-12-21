# Témoin

Application mobile **open source** (MPL-2.0) pour filmer en une seconde et mettre la vidéo
à l'abri **pendant** la prise : chaque morceau de 2 s est envoyé vers votre NAS ou votre cloud,
avec une chaîne d'empreintes qui prouve qu'aucun morceau n'a été modifié ou retiré.
Inspirée de l'esprit de [Haven](https://guardianproject.github.io/haven/) : protection des personnes,
vie privée, aucun compte, aucune télémétrie, aucune API payante.

## État : prototype Android 0.2 (étapes 1 et 2 en partie)

| Fonction | État |
|---|---|
| Déclenchement : tuile Réglages rapides « Filmer », widget, raccourci (appui long sur l'icône), écran verrouillé | ✅ |
| Enregistrement immédiat dès le déclenchement, continue écran éteint (service au premier plan) | ✅ |
| Capture Camera2, 1080p 30 i/s, HEVC (H.264 si absent), son AAC 48 kHz | ✅ |
| Morceaux MP4 autonomes de 1 à 6 s (2 s par défaut), coupés sur image clé, sans trou | ✅ |
| **Version légère** 360p (≈0,7 Mb/s) envoyée en priorité ; pleine qualité ensuite, en Wi-Fi par défaut (Q22) | ✅ |
| Destinations **WebDAV** (NAS, Nextcloud) et **S3 compatible** (MinIO, Garage, B2, R2…), une file indépendante par destination (Q19) | ✅ |
| **Chiffrement de bout en bout age** : clé de secours affichée une seule fois (texte + QR), seules les clés publiques restent sur le téléphone (Q23) | ✅ |
| Preuve : SHA-256 par morceau + empreinte chaînée + **horodatage RFC 3161** gratuit du manifeste final (Q24) | ✅ |
| Arrêt par appui long, **code d'arrêt**, **code de contrainte** (faux arrêt, l'envoi continue ; appui long pour le vrai arrêt) (Q10) | ✅ |
| **Fichier unique de la prise entière** publié à l'arrêt, vérifié (durée, intégrité, espace disque) avant de remplacer les morceaux | ✅ |
| **Alerte SMS** aux proches, avec position (Q11) ; écran assombri avec indicateur REC visible | ✅ |
| Reprise après plantage : un segment resté en clair est chiffré avant tout envoi | ✅ |

Vérifié : compilation, lint (0 erreur), 12 tests JVM dont l'interopérabilité avec l'outil officiel `age`
dans les deux sens et la signature S3 comparée à botocore (AWS). **Pas encore testé sur un vrai téléphone.**

### Reste à faire pour finir l'étape 2
- Google Drive, Dropbox, OneDrive : gratuits, mais chacun demande d'enregistrer l'app chez le fournisseur (identifiant OAuth)
- Commande vocale : assistants du système + mot-clé hors ligne Vosk sur Android (Q8)
- Profils Simple / Protégé / Créateur (Q2), mode Pro (Q13), options audio (Q18), C2PA et métadonnées ProofMode (Q24)
- Récupération automatique par le NAS des fichiers déposés sur un cloud (Q21)

## Compiler

```
# JDK 17+, Android SDK (platform 36)
gradle assembleDebug
# APK : app/build/outputs/apk/debug/app-debug.apk
```

## Configurer le NAS

Si le NAS utilise son propre certificat (cas par défaut), « Tester l'envoi » affiche son empreinte : comparez-la avec celle du NAS puis approuvez-la. L'app ne fera confiance qu'à ce certificat-là.

Créez un compte réservé à l'app avec un **droit d'écriture seul** sur un dossier partagé, activez
WebDAV (HTTPS), puis saisissez l'adresse dans Réglages → « Tester l'envoi ». Les vidéos arrivent
dans `Temoin/<date_heure>/` :
- `<date_heure>.mp4` (ou `.mp4.age` si chiffré) : **la vidéo entière en un seul fichier**, envoyée à l'arrêt ;
- `morceaux/` : les morceaux pleine qualité envoyés pendant la prise (la sécurité si le téléphone est perdu) ;
- `version-legere/` : la version légère envoyée en priorité ;
- `manifest.json` (empreintes et durée de chaque morceau, empreinte du fichier complet) et `manifest.tsr` (horodatage certifié).

Vérifier l'horodatage : `openssl ts -verify -data manifest.json -in manifest.tsr -CAfile cacert.pem -untrusted tsa.crt`
(certificats publiés par l'autorité, par exemple freetsa.org).

## Relier le téléphone et l'ordinateur partout (Tailscale)

Le logiciel d'ordinateur reçoit les vidéos directement du téléphone. Pour que cela marche aussi quand le
téléphone est en 4G ou sur un autre Wi-Fi :
1. Installez **Tailscale** (gratuit) sur l'ordinateur (tailscale.com/download) et sur le téléphone (Google Play ou F-Droid),
   et connectez-vous avec **le même compte** sur les deux.
2. Dans le logiciel Témoin, onglet « Recevoir du téléphone », démarrez la réception et recopiez l'adresse
   « Partout (Tailscale) » (`https://100.x.y.z:8443`) dans l'app : Réglages › Ordinateur.
3. Touchez « Tester l'envoi vers l'ordinateur » et approuvez l'empreinte si elle est identique.

Tailscale chiffre le trafic de bout en bout (WireGuard), en plus du HTTPS épinglé et du chiffrement age de Témoin.
Variante entièrement auto-hébergée : serveur Headscale (open source) et le même client Tailscale.

## Licence

[MPL-2.0](LICENSE). Contributions sous DCO (`git commit -s`).
