# Point d'étape du développement (à lire en premier pour reprendre)

Mis à jour à chaque étape terminée. Dernière mise à jour : 22/12/2026, version 0.9.1 (app) / 1.3.1 (ordinateur).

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
| 3 | Logiciel d'ordinateur : déchiffrer (age), vérifier empreintes + horodatage, rapport ; + stockage pair à pair | fait (module desktop, Compose Desktop) |
| 3 bis | Demande du 22/12 : failles corrigées, pair à pair entre réseaux différents (Tailscale) testé en fiabilité et sécurité, une seule vidéo par enregistrement sur l'ordinateur | fait (0.9.0 / 1.3.0), éprouvé sur banc simulé (outils/banc), pas encore sur de vrais appareils |
| 3 ter | Demande du 22/12 : clé de signature privée, et application durcie contre les attaques | fait (0.9.1 / 1.3.1). Reste à l'utilisateur : créer sa clé (`outils/signature/LISEZMOI.md`) |
| 4 | Profils Simple / Protégé / Créateur (Q2) | fait (0.5.0) : choix au 1er lancement, liste « à faire » dans les réglages |
| 5 | Historique local des prises et de leur état d'envoi | fait (0.6.0) |
| 6 | Direct RTMPS (YouTube, Twitch…), préréglages + automatique, reconnexion, incrustation 2 caméras (Q25-30) | à faire |
| 7 | Google Drive (OAuth, l'utilisateur doit enregistrer l'app chez Google) | à faire |
| 8 | Tests automatiques sur Android simulé (émulateur en CI) | fait (`android.yml`, `outils/banc/android.py`) : Android 11 et 16, de la prise à la vidéo assemblée, coupures, empreinte et code d'arrêt |
| 9 | C2PA (seulement si gratuit et open source : c2pa-rs, MIT/Apache) | à faire |
| 10 | Métadonnées façon ProofMode dans le manifeste | à faire |
| 11 | Mode Pro (objectifs, zoom, exposition, 4K/HDR) | à faire |
Plus tard : commande vocale, Dropbox/OneDrive, options audio, iOS, limite 4 Go du fichier complet.

## Comment reprendre
- Dépôt : github.com/AugustinShari/Camera-test-Claude (branche main).
- Environnement cloud : JDK 21, Gradle 8.14.3 (wrapper `./gradlew`), SDK Android dans /opt/android-sdk
  (à réinstaller dans une nouvelle session : cmdline-tools depuis dl.google.com, puis
  `sdkmanager "platforms;android-36" "build-tools;36.0.0"`), `echo sdk.dir=/opt/android-sdk > local.properties`.
- Vérifier : `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :core:test :desktop:test` (0 échec, 0 erreur lint attendus).
  L'APK livré est `app/build/outputs/apk/release/app-release.apk` (non débogable, signé avec la clé de test publique, jamais distribué).
- Signature : `outils/signature/LISEZMOI.md`. L'APK publié est signé par la tâche `publication` avec le secret `CLE_SIGNATURE` ; sans lui, rien n'est
  publié. Ne JAMAIS manipuler la vraie clé ici (ni conversation, ni conteneur, ni dépôt). Quand l'utilisateur donne l'empreinte, l'écrire dans
  `outils/signature/empreinte.txt`.
- Changer une bibliothèque : mettre à jour les empreintes avec `./gradlew --write-verification-metadata sha256 <tâches habituelles>`, relire la
  différence, garder `verify-metadata` à false.
  **Toujours lancer lint avant de pousser** (une erreur lint a bloqué la compilation en ligne de 84c4215 à 6cb4a77), puis regarder
  `gh run list` jusqu'au bout, Mac compris. Ne pas pousser deux fois de suite : la nouvelle compilation annule la précédente.
- Banc d'essai réseau : `outils/banc/LISEZMOI.md` (installer.sh, puis banc.py et securite.py ; /opt/banc disparaît avec le conteneur).
- Écrans : `./gradlew :desktop:captures` (ordinateur) ; `./gradlew -Pcaptures :app:testDebugUnitTest --tests org.temoin.ScreensTest` (app).
- Outil `age` (apt install age) utilisé par les tests d'interopérabilité.

## Architecture (app/src/main/java/org/temoin)
- `CameraRecorder` : Camera2 → encodeurs (pleine qualité HEVC/H.264 + version légère H.264 360p) + AAC.
- `SegmentMuxer` : morceaux MP4 coupés sur image clé + fichier complet de la prise.
- `RecorderService` : service au premier plan ; hachage/chiffrement des morceaux, publication du fichier complet, horodatage.
- `Uploader` (accroche Android) / `UploadLoop` (moteur, deux voies : petits et gros fichiers) / `UploadPlan` (ordre légère → manifestes →
  morceaux → complet) : une file par destination. `WebDavClient` : toutes les adresses de l'ordinateur essayées ensemble, la première
  qui répond avec le bon certificat gagne. `Tls.WatchedSockets` : une connexion muette est abandonnée en 7 s (25 s pour les gros fichiers).
- `Age` (chiffrement), `ProofChain` (empreintes chaînées), `TimeStamp` (RFC 3161), `Tls` (épinglage certificat NAS).
- Arborescence d'une prise : `<prise>/<prise>.mp4[.age]` (ou `-partieN` après bascule), `<prise>-avant.mp4` (double caméra),
  `morceaux/`, `morceaux-avant/`, `version-legere/`, `manifest*.json`, `manifest*.tsr`.
- Modules : `core` (age, code d'appairage, `Mp4Join` = recollage MP4 sans perte), `app` (Android), `desktop` (Compose Desktop).
- Ordinateur : `Gate` (portier, seul port ouvert, limite les connexions par appareil) → `Receiver` (serveur WebDAV HTTPS en écriture
  seule, sur la boucle locale) → `Assembler` (une vidéo par prise dans `Videos/`, état dans `Videos/.temoin/<prise>.json`) ;
  `Verifier` (empreintes, RFC 3161, déchiffrement, rapport) ; `Tailscale` (état) ; `Headless` (--sans-fenetre) ;
  `NoReverseLookup` (pas de DNS inversé : 5 s perdues par connexion avec certaines box).
- Règle de confiance (téléphone saisi, qui connaît le mot de passe) : **le premier arrivé fait foi**. Rien n'est remplacé ; seul un
  manifeste non terminé peut être prolongé. Le reste est rangé en `.autre-version-<date>`. `journal-reception.txt`, tenu par
  l'ordinateur, départage. Une bonne vidéo n'est jamais remplacée par une moins bonne.
- Demande du 22/12 : app la plus simple possible, AUCUNE adresse à taper, assistant pour chaque sauvegarde et déclencheur,
  code d'arrêt modifiable seulement avec l'empreinte digitale lue par le téléphone (BiometricPrompt système, jamais par l'app).
- Prochaine étape : essais sur de vrais appareils par l'utilisateur, puis n° 6, direct RTMPS (YouTube, Twitch…).
- Limites connues : par relais Tailscale, reprise en une quinzaine de secondes au pire après une coupure (cause mesurée : le relais) ;
  bascule avant/arrière = deuxième partie de vidéo ; installateurs non signés ; racine FreeTSA à ajouter par l'utilisateur dans ~/.temoin/autorites (sinon horodatage « à confirmer ») ;
  caméra perdue définitivement : le morceau en cours est fermé et envoyé, le son seul n'est pas enregistré ensuite.
- Règle utilisateur : « retirer du téléphone » ne concerne QUE les vidéos Témoin (dossier interne sessions/), jamais le reste du téléphone. Pair à pair hors réseau local : Tailscale (choix utilisateur du 21/12) : adresses 100.64.0.0/10 et MagicDNS reconnues des deux côtés.

## Relecture indépendante du 22/12 (quatre domaines, chaque constat contre-vérifié par exécution)
- Envoi, capture, secrets, ordinateur : une quarantaine de constats confirmés, tous corrigés, avec un test pour chacun quand c'est possible
  (`UploadPlanTest`, `UploadLoopTest`, `UpkeepTest`, `WebDavAddressesTest`, `SeizedPhoneTest`).
- Ordinateur : noms de morceaux exacts seulement ; à numéro égal, le premier arrivé ; un manifeste ne peut plus changer ce qui y est
  déjà inscrit ; pistes ajoutées après la fin mises à part ; manifeste géant refusé pendant l'envoi ; serveur relancé s'il ne répond plus.

## Seconde et troisième relectures (22/12), sur le code corrigé
- La seconde a été interrompue par la limite d'utilisation : seul le domaine « secrets » a été rendu. Les expériences des trois autres ont été
  reprises une par une et rejouées. La troisième, courte, n'a porté que sur les corrections : dix points, dont un grave introduit par l'une d'elles.
- Règles à ne pas défaire :
  - noms de fichiers toujours en chiffres 0-9 (`SegmentMuxer.pieceName`, `Locale.ROOT`) : un téléphone en arabe n'envoyait rien ;
  - un manifeste part d'un seul tenant (`FileBody` le lit à la création) ; l'ordinateur refuse un manifeste mal formé (400) ;
  - un manifeste qui a son `.tsr` ne change plus jamais ;
  - un fichier en échec laisse passer les autres (`last`), mais après une coupure l'ordre normal revient (`streak`, `retried`) ;
  - le fichier complet du téléphone ne sert que si aucun morceau n'est là. Ne pas l'accepter sous prétexte qu'il est absent du journal ;
  - chiffrement activé : plus aucun `.mp4` lisible, y compris les fichiers complets déjà envoyés ;
  - pendant un faux arrêt, l'historique montre la prise terminée (`SessionSummary.disguised`) ; aucun code n'efface la prise en cours ;
  - service caméra d'Android redémarré : l'entrée des encodeurs reste branchée sur l'ancien, il en faut des neufs (`renewEncoders`) ;
  - à l'arrêt, aucun appel à Android n'est attendu sans limite (`quickly`) : service du son mort, `AudioRecord.stop()` ne revient jamais ;
  - son : 1 s de réserve pour le micro, heure de chaque bloc dans `SoundClock` (testée), et un morceau coupé attend la fin de son son
    (`SegmentMuxer.waiting`, 3 s au plus), blocs de 100 ms (de petits blocs saturaient l'encodeur : jusqu'à 52 s perdues sur 135), écriture des
    fichiers dans un fil à part (« audio-write »). Tout va ensemble. L'app écrit dans son journal « son : … reçues du micro, … de trous » ;
  - le compteur « en attente » est recalculé quand l'envoi se termine (`Uploader.drain`, `UploadJob`) : le service s'arrête aussitôt après ;
  - le certificat de l'ordinateur n'est recréé que si son contenu est vraiment abîmé, jamais parce qu'il est bloqué un instant.
- Une prise = une vidéo principale, celle qui montre le plus. Si la HD a des trous que la version légère n'a pas, la légère est la principale et
  les passages HD sont rangés à côté.
- Android : essais automatiques sur Android 11 et 16 (`android.py`, `android_reseaux.py`), voir `outils/banc/LISEZMOI.md`.

## Durcissement du 22/12 (0.9.1 / 1.3.1)
Audit par cinq agents : « preuve » et « réseau » terminés, trois arrêtés avant la fin (téléphone, ordinateur, saisie), domaines revus à partir de
leurs traces. Règles à ne pas défaire :
- le rapport ne dit « complet » que si tout est contrôlé, nomme ce que personne ne garantit, et rien d'envoyé après coup ne rend suspecte une vraie prise ;
- nom d'une prise : date + `_` + 8 caractères au hasard (dossier impossible à deviner). L'ordinateur n'accepte que ce format et l'ancien ;
- aucune autorisation propre à l'app dans le manifeste (elle bloquerait la mise à jour vers la clé privée) ;
- filmer depuis l'extérieur : seul `QuickRecordActivity` (non exporté) y mène, avec un jeton (`Settings.triggerToken`) ;
- identité d'un serveur changée = aucun bouton pour l'accepter d'un geste ;
- `CodeGuard` : le code de contrainte ne remet pas le compteur à zéro ; prises « retirées » sous la contrainte gardées cachées (`RecorderState.hide`) ;
- certificat épinglé : exclusif pour l'ordinateur ; pour le NAS, aussi un certificat public à ce nom exact (il se renouvelle tous les 60 à 90 jours) ;
- journal de l'ordinateur : écrit et forcé sur le disque AVANT que le fichier ne prenne son nom ; une ligne perdue est une réserve, pas une anomalie ;
- `manifest.json` annonce dès le premier morceau les autres vidéos de la prise (`tracks`) : l'ordinateur ne se fie plus à l'ordre d'arrivée. Le carnet
  les garde aussi : un manifeste final sans cette liste serait refusé ;
- changement de réseau : les adresses sont remises en course, puis essayées une à une avec toute la patience (4G saturée) ;
- signature : la publication refuse une autre clé que celle de la version en ligne ; le secret est dans l'environnement `publication` ;
- un `.tsr` n'est gardé que si sa signature est juste (il n'est jamais redemandé) ; réponses des serveurs lues avec une limite de taille ;
- `Gate` : la place d'un inconnu qui traîne est donnée au nouveau venu ; IPv6 publique refusée, un réseau IPv6 = un appareil ;
- QR code : adresse Tailscale 100.x, le nom seulement à défaut (il peut être redonné à une autre machine, et le chercher le révèle au Wi-Fi) ;
- `Assembler.joinable` : un morceau piégé est écarté, jamais toute la prise bloquée.

## Journal
- 0.9.1 / ordinateur 1.3.1 : clé de signature privée (rotation v3), bibliothèques à empreinte contrôlée, publication attestée, et le durcissement ci-dessus.
- 0.9.0 / ordinateur 1.3.0 : assemblage automatique sur l'ordinateur (HD, comblée par la version légère), onglet « Mes enregistrements »,
  règles de confiance contre un téléphone saisi, portier, disque plein annoncé, envoi à deux voies, adresses essayées ensemble,
  connexions muettes détectées, aide Tailscale des deux côtés, liaison directe ou relayée affichée, banc d'essai réseau et attaques,
  failles de la 0.8.0 corrigées (destinations et clé derrière l'empreinte, faux arrêt), compilation en ligne et installateur Mac réparés.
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
