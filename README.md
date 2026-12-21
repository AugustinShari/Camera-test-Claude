# Témoin

Application mobile **open source** (MPL-2.0) pour filmer en une seconde et mettre la vidéo
à l'abri **pendant** la prise : chaque morceau de 2 s est envoyé vers votre NAS ou votre cloud,
avec une chaîne d'empreintes qui prouve qu'aucun morceau n'a été modifié ou retiré.
Inspirée de l'esprit de [Haven](https://guardianproject.github.io/haven/) : protection des personnes,
vie privée, aucun compte, aucune télémétrie, aucune API payante.

## État : prototype Android 0.1 (étape 1)

| Fonction | État |
|---|---|
| Déclenchement : tuile Réglages rapides « Filmer », widget, raccourci (appui long sur l'icône), écran verrouillé | ✅ |
| Enregistrement immédiat dès le déclenchement, continue écran éteint (service au premier plan) | ✅ |
| Capture Camera2, 1080p 30 i/s, HEVC (H.264 si absent), son AAC 48 kHz | ✅ |
| Morceaux MP4 autonomes de 1 à 6 s (2 s par défaut), coupés sur image clé, sans trou | ✅ |
| File d'envoi WebDAV persistante (NAS Synology/QNAP/TrueNAS, Nextcloud) : reprise après coupure ou redémarrage | ✅ |
| Preuve : SHA-256 par morceau + empreinte chaînée, manifeste renvoyé à chaque morceau | ✅ |
| Arrêt par appui long, écran assombri avec indicateur REC visible | ✅ |
| Mot de passe du stockage chiffré par le Keystore Android | ✅ |

Compilé et vérifié par lint (0 erreur). **Pas encore testé sur un vrai téléphone.**

## Feuille de route (d'après le questionnaire de cadrage)

**Étape 2 — protection et stockage**
- Chiffrement de bout en bout au format age + clé de secours imprimable / QR (Q23)
- Version légère envoyée tout de suite, pleine qualité ensuite (Q22)
- Google Drive, Dropbox, OneDrive, S3 compatible (Q19), cloud relu par le NAS (Q21)
- Suppression protégée par code, code de contrainte (Q10), alerte SMS aux proches (Q11)
- Commande vocale : assistants du système + mot-clé hors ligne Vosk sur Android (Q8)
- Profils Simple / Protégé / Créateur (Q2), mode Pro (Q13), options audio (Q18)
- Horodatage RFC 3161 (serveurs gratuits), C2PA, métadonnées façon ProofMode (Q24)

**Étape 3 — direct et double caméra**
- Direct RTMPS vers YouTube, Twitch, Facebook, Kick (Q25-26), préréglages + débit adaptatif (Q27), délai 2-5 s (Q28)
- Double caméra : deux fichiers séparés (Q15), repli caméra unique / bascule (Q16), coupée en premier en cas de chauffe (Q17)
- Incrustation des deux caméras dans le direct sur les appareils capables (Q29), bascule Wi-Fi ↔ 4G (Q30)

**Étape 4 — iOS** (Swift/AVFoundation, logique partagée en Kotlin Multiplatform)

## Compiler

```
# JDK 17+, Android SDK (platform 36)
gradle assembleDebug
# APK : app/build/outputs/apk/debug/app-debug.apk
```

## Configurer le NAS

Créez un compte réservé à l'app avec un **droit d'écriture seul** sur un dossier partagé, activez
WebDAV (HTTPS), puis saisissez l'adresse dans Réglages → « Tester l'envoi ». Les vidéos arrivent
dans `Temoin/<date_heure>/seg_000001.mp4`, avec `manifest.json`.

## Licence

[MPL-2.0](LICENSE). Contributions sous DCO (`git commit -s`).
