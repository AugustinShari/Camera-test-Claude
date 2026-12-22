# Point d'étape du développement (à lire en premier pour reprendre)

Mis à jour à chaque étape terminée. Dernière mise à jour : 21/12/2026, version 0.8.0 (app) / 1.2.0 (ordinateur).

## Consignes permanentes de l'utilisateur
- Fiabilité d'abord, puis rapidité. Toujours comparer plusieurs façons de faire.
- Questions sous forme de QCM à 5 réponses (dont une générale), recommandation marquée.
- Économiser les quotas du modèle : pas de relecture multi-agents systématique ; points d'étape fréquents
  (ce fichier + commit + push) pour reprendre là où on en était.
- Budget nul : aucune API ni service payant. Pas de Mac (iOS plus tard, via CI GitHub).
- NAS de test : TerraMaster TOS 7, WebDAV HTTPS port 474, dossier « public », compte guest (tests).

## Priorités (QCM du 21/12/2026), dans l'ordre de travail
| # | Chantier | État |
|---|---|---|
| 1 | Compilation automatique GitHub Actions (APK + pré-version « derniere-version ») | fait (0.2.4+) |
| 2 | Double caméra : 2 fichiers séparés, repli 1 caméra / bascule, coupée en 1er à la chauffe (Q15-17) | fait (0.3.0), non testé sur appareil |
| 3 | Logiciel d'ordinateur : déchiffrer (age), vérifier empreintes + horodatage, rapport ; + stockage pair à pair | fait (module desktop, Compose Desktop) ; pair à pair = réseau local seulement |
| 4 | Profils Simple / Protégé / Créateur (Q2) | fait (0.5.0) : choix au 1er lancement, liste « à faire » dans les réglages |
| 5 | Historique local des prises et de leur état d'envoi | fait (0.6.0) |
| 6 | Direct RTMPS (YouTube, Twitch…), préréglages + automatique, reconnexion, incrustation 2 caméras (Q25-30) | à faire |
| 7 | Google Drive (OAuth, l'utilisateur doit enregistrer l'app chez Google) | à faire |
| 8 | Tests automatiques sur Android simulé (émulateur en CI) | à faire |
| 9 | C2PA (seulement si gratuit et open source : c2pa-rs, MIT/Apache) | à faire |
| 10 | Métadonnées façon ProofMode dans le manifeste | à faire |
| 11 | Mode Pro (objectifs, zoom, exposition, 4K/HDR) | à faire |
Plus tard : commande vocale, Dropbox/OneDrive, options audio, iOS, limite 4 Go du fichier complet.

## Comment reprendre
- Dépôt : github.com/AugustinShari/Camera-test-Claude (branche main).
- Environnement cloud : JDK 21, Gradle 8.14.3 (wrapper `./gradlew`), SDK Android dans /opt/android-sdk
  (à réinstaller dans une nouvelle session : cmdline-tools depuis dl.google.com, puis
  `sdkmanager "platforms;android-36" "build-tools;36.0.0"`), `echo sdk.dir=/opt/android-sdk > local.properties`.
- Vérifier : `./gradlew testDebugUnitTest lintDebug assembleDebug` (19 tests, 0 erreur lint attendus).
- Outil `age` (apt install age) utilisé par les tests d'interopérabilité.

## Architecture (app/src/main/java/org/temoin)
- `CameraRecorder` : Camera2 → encodeurs (pleine qualité HEVC/H.264 + version légère H.264 360p) + AAC.
- `SegmentMuxer` : morceaux MP4 coupés sur image clé + fichier complet de la prise.
- `RecorderService` : service au premier plan ; hachage/chiffrement des morceaux, publication du fichier complet, horodatage.
- `Uploader` / `UploadPlan` : une file par destination (WebDAV, S3), ordre légère → manifestes → morceaux → complet.
- `Age` (chiffrement), `ProofChain` (empreintes chaînées), `TimeStamp` (RFC 3161), `Tls` (épinglage certificat NAS).
- Arborescence d'une prise : `<prise>/<prise>.mp4[.age]` (ou `-partieN` après bascule), `<prise>-avant.mp4` (double caméra),
  `morceaux/`, `morceaux-avant/`, `version-legere/`, `manifest*.json`, `manifest*.tsr`.
- Modules : `core` (age, JVM partagé), `app` (Android), `desktop` (Compose Desktop : Receiver = serveur WebDAV HTTPS
  en écriture seule, Verifier = empreintes + RFC 3161 + déchiffrement + rapport HTML). Tests : `:core:test :desktop:test`.
- Demande du 22/12 : app la plus simple possible, AUCUNE adresse à taper, assistant pour chaque sauvegarde et déclencheur,
  code d'arrêt modifiable seulement avec l'empreinte digitale lue par le téléphone (BiometricPrompt système, jamais par l'app).
- Prochaine étape : n° 6, direct RTMPS (YouTube, Twitch…).
- Limites connues : racine FreeTSA à ajouter par l'utilisateur dans ~/.temoin/autorites (sinon horodatage « à confirmer ») ;
  caméra perdue définitivement : le morceau en cours est fermé et envoyé, le son seul n'est pas enregistré ensuite.
- Règle utilisateur : « retirer du téléphone » ne concerne QUE les vidéos Témoin (dossier interne sessions/), jamais le reste du téléphone. Pair à pair hors réseau local : Tailscale (choix utilisateur du 21/12) : adresses 100.64.0.0/10 et MagicDNS reconnues des deux côtés.

## Journal
- 0.8.0 / ordinateur 1.2.0 (en cours) : SetupScreen (assistant), appairage de l'ordinateur par QR code (core/PairingCode, plusieurs
  adresses), NasFinder (recherche du NAS sur le Wi-Fi + choix du dossier), BioGate (empreinte pour codes, chiffrement,
  retrait de destination ; nouvelle empreinte ajoutée → ancien code exigé), Triggers (widget, tuile, raccourci ajoutés par l'app),
  proches choisis dans les contacts, réglages simplifiés + « Avancé » replié. Captures d'écran : tâche CI « captures ».
- 0.7.0 / ordinateur 1.1.0 : Tailscale ; audit complet (29 constats confirmés, tous corrigés) : écran verrouillé limité à la prise,
  horloge son/image unique, rotation caméra avant, micro absent ou perdu, caméra perdue (reconnexion), démarrage raté nettoyé,
  prises qui se chevauchent, faux arrêt (réglages et historique), alerte avec position fraîche, S3 robuste, erreurs HTTP
  définitives mises de côté, manifestes limités à 1 envoi / 30 s pendant la prise, récepteur sans écrasement possible,
  vérificateur borné au dossier et verdict « intact » seulement si une vidéo est vérifiée, chaîne de l'autorité d'horodatage.
- 0.6.0 : historique (SessionSummary, HistoryScreen) : état par destination, lecture (FileProvider), retrait local protégé par code ;
  textes clarifiés sur le retrait des vidéos ; CI : une compilation annule la précédente.
- 0.5.0 : profils (Profile.kt, ProfileScreen.kt) ; un profil ne touche ni aux destinations ni aux protections déjà activées.
- 0.4.0 / ordinateur 1.0.0 : logiciel d'ordinateur (réception pair à pair, vérification, déchiffrement, rapport),
  destination « Ordinateur » dans l'app, installateurs .msi/.dmg/.deb générés par la CI.
- 0.3.0 : double caméra (morceaux-avant/, <prise>-avant.mp4, manifest-avant.json), bascule avant/arrière en cours de prise
  (nouvelle partie du fichier complet : <prise>-partie2.mp4), caméra avant coupée en cas de chauffe, CI GitHub.
- 0.2.4 : fichier complet unique, durée de morceau arrondie, vrai arrêt depuis le code de contrainte, corrections de revue.
- 0.2.3 : sessions caméra périmées, file d'envoi aux réglages figés.
- 0.2.2 : diagnostic WebDAV (liste des dossiers). 0.2.1 : épinglage du certificat du NAS.
- 0.2.0 : chiffrement age, version légère, S3, RFC 3161, codes, alerte SMS. 0.1.0 : prototype.
