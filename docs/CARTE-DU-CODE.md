# Carte du code

Pour toucher au bon fichier sans tout relire. Chaque fichier explique lui-même son « pourquoi » en tête. À corriger quand une pièce change de rôle.

## Le chemin d'une vidéo
```
bouton (MainActivity / QuickActivity) → TakeController → Recorder → CameraLink + VideoEncoder + Sound
  → SegmentMuxer : morceaux de 2 s dans prises/<prise>/morceaux → Listing : inscrits au manifeste
  → Sender (Outbox, Shipment, Computer) → Receiver (ordinateur) → Assembler → Videos/<prise>.mp4
fin de prise : Library.finish → OneVideo → TakeVideo → une seule vidéo sur le téléphone ; morceaux effacés une fois arrivés
```

## Téléphone (`temoin/`)
| Besoin | Fichiers |
|---|---|
| Déroulement d'une prise, états, échecs | `app/take/TakeState.kt` (transitions), `TakeController.kt` (300 lignes : rien à y ajouter sans en sortir), `TakeService.kt` |
| Vidéos, états « à l'abri », place, suppression, reprise après coupure | `app/take/Library.kt`, `OneVideo.kt` (place, plantages), `Later.kt` (réveils) |
| Départ en un geste (étape 5) | `app/quick/` : `QuickTile` (volet), `QuickActivity` (fenêtre sur écran verrouillé), `Opening` (qui a le droit de filmer), `QuickButtons` (icône), `Buzz` (vibration et son choix, D22) ; écran `ui/QuickScreen.kt` |
| Code d'arrêt (étape 6, D23, D25, D26) | `app/stop/` : `StopCode` (trace brouillée, attente qui grandit), `StopAsk` (la demande, liée à une seule prise), `OwnerAsk` (la même avant de supprimer ou de changer d'ordinateur), `TypedCode` (le code tapé, commun aux deux), `FingerErrors` (quand le lecteur ne peut pas servir ; le code du téléphone ne remplace jamais le doigt) ; écran `ui/CodeScreen.kt` |
| Premier lancement (étape 7, D24) | `app/first/FirstRun.kt` (ordre des pages, vidéo d'essai, à montrer ou non) ; écrans `ui/Welcome.kt`, `ui/WelcomePage.kt` (mise en page), `ui/HelpScreen.kt` |
| Fenêtres, autorisations, messages, empreinte | `app/CameraWindow.kt` (commun), `MainActivity.kt`, `Owner.kt` |
| Écrans et phrases | `app/ui/` : `TemoinScreens` (lequel montrer), `Phrases` (une seule phrase d'état), `FilmScreen`, `VideosScreen`, `When` (dates et durées), `SettingsScreen` ; textes dans `strings.xml` |
| Caméra | `capture/CameraLink.kt` (ouverture, panne), `Recorder.kt` (enchaînement), `VideoEncoder.kt`, `Sound.kt` |
| Copie légère | `capture/LightCopy.kt`, `SmallImage.kt`, `GlCopy.kt` (tirée de la vidéo encodée, jamais de la caméra) |
| Découpe et vidéo unique | `media/SegmentMuxer.kt`, `TakeVideo.kt` ; `core/Mp4Join.kt`, partagé avec l'ordinateur |
| Ordre et droit d'envoi | `envoi/Shipment.kt` (que faire partir), `Outbox.kt` (quelle prise), `Allowed.kt`, `Sender.kt` (boucle), `SetAside.kt` (échecs) |
| Dialogue avec l'ordinateur | `envoi/Computer.kt`, `Route.kt` (adresses), `PinnedClient.kt` (identité), `Receipts.kt` (confirmations écrites) |
| Réseau, Tailscale, avis, réveils | `app/send/` : `NetworkWatch`, `Tailscale`, `NoticeLine`, `NoticeService`, `CatchUpJob`, `Sending` (assemble le tout) |
| Diagnostic | `app/diagnostic/` ; `Scrubber` retire ce qui est personnel |

## Ordinateur (`desktop/`)
| Besoin | Fichier |
|---|---|
| Réception, mot de passe, dossiers, « toujours là ? » | `Receiver.kt`, `Gate.kt` (portier), `Journal.kt` (heure et empreinte d'arrivée) |
| Vidéo unique, quoi garder ou remplacer | `Assembler.kt` : `process` (quoi faire), `assemble`, **`publish`** (seul endroit où une vidéo peut être remplacée), `delete`, `vanished` |
| Rapport de preuve | `Verifier.kt` |
| Supprimer, corbeille | `DeleteBar.kt`, `Trash.kt` |
| Prévenir le téléphone | `Notices.kt`, `WebPush.kt` |
| Fenêtre, démarrage, un seul Témoin | `Main.kt`, `OnlyOne.kt`, `Headless.kt` |

## Règles à ne pas défaire
**Sur l'ordinateur**
- Une vidéo déjà faite n'est remplacée que si la nouvelle contient tous ses morceaux, est identique, ou prolonge morceau par morceau ce qui était annoncé (D20). Contenu inconnu : jamais. Un fichier entier envoyé seul ne prouve rien.
- Premier arrivé fait foi ; un contenu différent va à part (`autre-version`). Ne jamais deviner l'intention d'après un nom ou une heure.
- Un téléphone volé connaît le mot de passe : tout ce qu'il envoie est suspect. Il ne doit pouvoir ni lire, ni effacer, ni bloquer.

**Sur le téléphone**
- « À l'abri » seulement après 201 ou 204 pour tous les morceaux **et** la liste finie, de l'ordinateur relié **maintenant**.
- Oublier les confirmations **avant** de recréer un dossier disparu ou resté « ailleurs ».
- La liste de la haute qualité part avant la copie légère, et rien ne la double.
- Deux images de caméra au plus. Le premier départ vibre quand une image est **écrite**.
- Fermé, Témoin ne tourne que s'il reste une vidéo à envoyer (D14).
- Seul Android, ou l'application système qu'il nomme, fait filmer l'icône (S5). Prise lancée dans Témoin : pas d'arrêt téléphone verrouillé (S2).
- Code d'arrêt : l'échec est écrit avant de regarder le code, sinon tuer Témoin rendrait les essais. Un clavier ouvert pour une prise n'arrête jamais la suivante. Ni le code ni sa longueur au journal.
- Supprimer, relier, retirer l'ordinateur : toujours par `OwnerAsk` ; empreinte, sinon code d'arrêt s'il existe, sinon code du téléphone (D25, D26). Lecteur bloqué (erreur 7 ou 9) : le code du téléphone est redemandé seul. Rien d'affiché par Android (Toast) sur l'écran Filmer.
- Le premier lancement n'est jamais montré à qui a déjà filmé ou relié. La vidéo d'essai n'arrête que sa propre prise : sinon, elle arrêterait sans le code.
- Une erreur ignorée va au journal ; `OutOfMemoryError` n'est pas une `Exception`.

## Vérifier, du plus court au plus long
| Quand | Commande |
|---|---|
| Un module modifié | `./gradlew --offline -q :temoin:envoi:test` ; `:temoin:media:testReleaseUnitTest` ; `:temoin:capture:testReleaseUnitTest` ; `:temoin:contrat:test` ; `:desktop:test` (3 min) |
| Application | `./gradlew --offline -q :temoin:app:testReleaseUnitTest :temoin:app:lintRelease` |
| Écrans et fenêtres dans un Android imité | `./gradlew --offline -q -Pcaptures :temoin:app:testDebugUnitTest` ; **`-Pcaptures` seulement avec `Debug`** ; images dans `temoin/app/build/outputs/roborazzi` |
| Essais pour téléphone, compilation seule | `./gradlew --offline -q :temoin:app:compileReleaseAndroidTestKotlin` (`media` et `capture` : `compileDebugAndroidTestKotlin`) |
| Résultat, sans le journal | `python3 outils/reprise/resultats.py temoin/app/build/test-results/testDebugUnitTest` ; `python3 outils/reprise/lignes.py` |
| Téléphones virtuels, une heure | tâche « Nouvelle application », `long` ; ou `seul` = `rapide`, dix minutes. Puis `outils/reprise/essais-github.sh COMMIT DOSSIER` en arrière-plan |
| Vrai Windows | tâche « Compilation » |
| Version définitive (`org.temoin`, 1.0) | `-Pdefinitif` avec n'importe quelle commande de `:temoin:app` ; textes dans `src/definitif/res` ; `BuildConfig.DEFINITIF`. Tâche « Nouvelle application », `definitif` ; bancs : `TEMOIN_APP=org.temoin` |
| Par-dessus la 0.9.0 et la 0.9.1, fausses mises à jour | tâche « Essai sur un vrai Android », `pardessus` (`outils/banc/mise_a_jour.py`) |

Un envoi sur `main` sans `[skip ci]` dans le message lance les deux tâches et annule celle en cours. Rediriger toujours la sortie de Gradle dans un fichier et n'en lire que `grep "^e:\|wrong" -A2`.

## Quel essai pour quoi
| Sujet | Essais |
|---|---|
| Vidéo volée, falsifiée, remplacée | `desktop/…/SeizedPhoneTest` (vrai récepteur ; aides `send`, `announce`, `fakes`, `look`, `shown`) |
| Assemblage ordinaire, corbeille | `AssemblerTest`, `TrashTest`, `DesktopTest` |
| Coupures, dossiers disparus, ordinateur changé | `temoin/envoi` : `DisappearedTest`, `BadNetworkTest`, `MovedOrSlowTest`, `LightCopyTest` (`Bench` = vrai ordinateur, `Pipe` = réseau que l'on coupe) |
| Vidéo unique, place, morceaux | `OneVideoTest` |
| Départ rapide, autorisations, phrases restées fausses | `temoin/app/src/captures` : `QuickActivityTest`, `VibrationTest`, `StopCodeTest`, `StopAskTest`, `DeleteAskTest`, `LinkAskTest`, `OwnerTest`, `SecurityTest`, `StillTrueTest`, `FirstRunTest`, `DiagnosticCutTest` ; `app.impose(état)` remplace la caméra, `app.known()` passe le premier lancement |
| Vrai système Android | `temoin/app/src/androidTest` : `StageOneTest`, `StageTwoTest`, `StageFiveTest`, `StageSixTest`, `StageSevenTest`, conduits par `outils/banc/temoin.py` et `envoi.py` |

Écrire l'essai d'abord, le voir échouer pour la bonne raison, puis corriger.

## GitHub depuis une session
`gh api` seulement (REST). Refusés : GraphQL, `gh release download`, téléchargement des artefacts. Lisibles : journaux d'une tâche (`actions/jobs/ID/logs`), page de publication, attestations (`attestations/sha256:SOMME`).

## Machine neuve
Java 21. SDK Android dans `/opt/android-sdk`, à réinstaller (`ancienne-base/AVANCEMENT.md`, « Comment reprendre »). `ffmpeg` et `age`, sans lesquels des essais d'assemblage sont sautés en silence : regarder le nombre de « sautés » (4 sous Linux pour l'ordinateur, ceux de Windows).
