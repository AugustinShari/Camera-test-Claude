# Ce que l'on reprend de l'ancienne application

Référence : dossiers `app/`, `core/` et `desktop/`, version 0.9.1 / ordinateur 1.3.1, commit `d71c0a8`. `app/` est gelé.
Ces pièces réussissent leurs 181 tests automatiques. Prise de vue, liaison, rattrapage après coupure et assemblage ont aussi réussi un essai réel le 24/12/2026 (voir `ETAPES.md`, étape 0).
**Jamais vus en vrai :** extinction forcée, Tailscale en 4G, tuile, code d'arrêt.

## Quoi, et à quelle étape

| Étape | Pièce de l'ancien code | Décision | À savoir |
|---|---|---|---|
| 1 | `CameraRecorder` | alléger, puis découper | Retirer la double caméra et le changement de caméra pendant la prise. Corriger `orientationFor`, qui ignore le téléphone couché, et l'aperçu étiré : défauts vus en vrai. Vérifier aussi que l'assemblage de l'ordinateur garde l'orientation. Aucun test rapide. |
| 1 | `SegmentMuxer`, `SoundClock` | reprendre, nettoyer | Découpage sans perte, son calé. |
| 2 | `PairingCode` (core) | repris tel quel | Code de liaison du QR code, partagé par `contrat`. |
| 2 | `ProofChain` | repris : `contrat/Manifest` | Format écrit dans `ECHANGE.md`. Sans chiffrement ni fichier complet, qui ne servent pas en V1. |
| 2 | `Destination`, `WebDavClient`, `Tls` | repris : module `envoi` | Chaque réponse est un `Answer`, jamais un texte. Un seul client, pour un seul ordinateur. |
| 2 | `QrScanner` | repris : `ScanScreen`, `QrReader` | |
| 2 | Logiciel d'ordinateur 1.3.1 (Windows) | garder sans y toucher | On ne modifie pas les deux côtés en même temps. |
| 2 et 3 | `UploadPlan`, `UploadLoop` | repris : `Outbox`, `Shipment`, `Sender` | L'ordre et la reprise sont là. La copie légère est dans `Shipment`. |
| 3 | `Uploader`, `UploadJob`, `Upkeep` | réécrire | S'appuyer sur `UpkeepTest`. |
| 4 | `Net`, aide Tailscale | repris : `Tailscale`, `OutsideCard` | |
| 5 | `QuickRecordTile`, `RecordWidget`, `Triggers` | reprendre, nettoyer | Le bouton du téléphone conseillé ouvre l'app **sans filmer** : à corriger ou à ne pas proposer. |
| 6 | `BioGate`, `CodeGuard` | reprendre, nettoyer | Retirer tout ce qui sert au faux arrêt. L'ancienne version n'offre aucune sortie pendant la prise si le code est oublié. |
| 7 | Tous les écrans, `Settings`, `RecorderState`, `RecorderService` | réécrire | État global partagé partout : c'est l'erreur principale de l'ancienne base. |
| fin | `outils/signature`, tâche `publication` | reprendre | Même clé, déjà en place dans les secrets du dépôt. La publication se lance à la main. |

Le réglage, le service et l'état nécessaires à l'étape 1 sont écrits à neuf dès l'étape 1, au minimum.
En attente avec leur fonction : `Age`, `S3Client`, `TimeStamp`, `NasFinder`, `Alert`, `Mp4Join` (déjà utilisé par l'ordinateur), `Verifier`.

## Pièges déjà payés

À transformer en tests nommés au moment où la pièce entre. La liste complète est dans `docs/ancienne-base/AVANCEMENT.md`, sections « Règles à ne pas défaire » et « Durcissement ».

**Capture**
- Service caméra d'Android redémarré : les encodeurs restent branchés sur l'ancien, il en faut des neufs.
- À l'arrêt, `AudioRecord.stop()` peut ne jamais revenir : aucun appel à Android n'est attendu sans limite.
- Micro lu par blocs de 100 ms, écriture des fichiers dans un fil à part, un morceau attend la fin de son son (3 s au plus). Les trois vont ensemble.
- Noms de fichiers toujours en chiffres 0-9 : un téléphone réglé en arabe n'envoyait rien.
- Téléphone figé pendant la première lecture du micro : l'horloge du son partait en avance, et le son restait en retard sur l'image jusqu'à la fin. Présent aussi dans la 0.9.1. Corrigé dans `temoin/` le 24/12/2026.
- Durée de la dernière image de chaque morceau : à écrire soi-même, sinon Android la devine et la vidéo assemblée s'allonge.
- Aperçu : le composant de Google attend le sens de l'image par rapport à l'écran, pas le montage du capteur.

- Un encodeur ne se ferme qu'une fois sa dernière image écrite : elle se lit dans sa propre mémoire, et la fermeture en plein travail fait planter toute l'application, sans message (trace du 27/12/2026, Android 11 virtuel saturé). Danger présent depuis l'étape 1. Essais : `BoundedTest`, `LightCopyDeviceTest.stoppedInTheMiddleOfItsWork`.

**Samsung (S25 Ultra)**
- **Jamais plus de deux images à la fois demandées à la caméra** (écran et vidéo). Une troisième est annoncée possible, acceptée, puis plus aucune image n'arrive et rien n'est filmé (essai réel du 27/12/2026). L'ancienne application fait cette demande : ne pas la reprendre. Essais : `LightCopyDeviceTest`, et `rue` dans `envoi.py`.
- One UI met en veille les applications peu utilisées : à surveiller aux étapes 1 et 3, avec le diagnostic. L'ancienne version n'a jamais été essayée sur ce point.

**Départ en un geste (étape 5)**
- Ouvrir une icône ne prouve pas que c'est la personne : toute application le peut, et même téléphone verrouillé si elle a le droit de s'afficher par-dessus les autres. Seule l'origine donnée par Android compte. Essais : `OpeningTest`, `AnotherAppTest`.
- « Ouvrir », touché après une mise à jour, prend la première icône de l'application : « Filmer » a une priorité plus basse, sinon une mise à jour ferait filmer. Essai : `StageFiveTest.makeIcon`.
- La tuile ne doit pas servir à arrêter, téléphone verrouillé, une prise lancée dans Témoin (relecture du 28/12/2026). Essais : `QuickActivityTest`, `StageFiveTest.aTakeStartedInTemoinKeepsItsLock`.
- Ce qu'une autre application joint à sa demande n'est jamais lu : piégé, il ferait tomber Témoin en pleine prise. La demande est remplacée par une vide (`CameraWindow.demand`).
- À son ouverture, une fenêtre n'est pas encore visible : « je ne suis pas visible, je me ferme » la fermait avant de filmer. Essai : `QuickActivityTest.theWindowStaysAndFilms`.
- La fenêtre rapide fermée, celle du dessous ne réannonce pas son image : sans mémoire, l'écran resterait noir. Essai : `ScreenSlotTest`.
- Android (16 et 17 au moins, pas 11) ne nomme l'application qui ouvre l'icône que si elle est du système, ou déclarée dans `<queries>` (l'écran d'accueil). Sans nom : refusée. Une touche confiée à une application ajoutée par la personne ne filmera donc pas, elle demandera le code. Vu sur téléphone virtuel, 28/12/2026.
- Écran éteint juste après l'appui : ne pas attendre son retour, sinon la prise partirait à l'allumage suivant.

**Sécurité, relecture du 28/12/2026** (chaque point a son essai : `SecurityTest`, `DisappearedTest`, `SeizedPhoneTest`)
- Oublier ce que l'ordinateur avait confirmé AVANT de recréer un dossier disparu, jamais après : une coupure entre les deux, et une vidéo sans son début passait pour entière.
- « À l'abri » se dit de l'ordinateur relié, pas de celui d'avant.
- Un refus répété du dossier lui-même (disque débranché) n'est pas « tout va bien, ce fichier-là ne lui plaît pas ».
- Une longueur lue dans un fichier vidéo se vérifie avant de s'en servir : un seul fichier piégé bloquait l'assemblage de tous les autres.
- Une vidéo déjà faite n'est jamais remplacée d'après sa seule durée : un faux plus long prenait sa place.
- Windows ouvre un dossier par son nom court (« 2026-1~1 ») ou avec d'autres majuscules : comparer le nom obtenu au nom demandé.
- `setHideOverlayWindows` n'efface pas une autre fenêtre transparente posée devant : refuser aussi les touchers quand Témoin n'est pas au premier plan.
- Un incident réparé ne répare que lui-même.
- `OutOfMemoryError` n'est pas une `Exception` : une prise très longue faisait tomber Témoin à chaque ouverture.

**Sécurité, deuxième relecture, 28/12/2026** (essais : `OneVideoTest`, `MovedOrSlowTest`, `SecurityTest`, `BoundedTest`, `SeizedPhoneTest`, `DesktopTest`, `TrashTest`). Un tiers des défauts venait des corrections de la première.
- Réserver sur le disque la taille **annoncée** d'un envoi bloque tous les autres pour quelques octets reçus. Regarder la vraie place, pendant l'écriture.
- « Changer le mot de passe » doit aussi arrêter l'envoi déjà commencé par le téléphone volé.
- Fermer la fenêtre du logiciel ne le quitte pas : deux Témoin ouverts ne partagent pas le même mot de passe. Un seul à la fois (`OnlyOne`).
- Windows efface pour de bon, sans le dire, ce que sa corbeille ne peut pas garder.
- Un dossier retenu comme « déjà créé » peut avoir disparu : au premier refus, tout oublier et recréer, dossier parent compris.
- Une question posée avant un envoi doit avoir la même patience que lui, sinon plus rien ne part sur un réseau lent.
- Ce qui est effacé au fil de l'eau doit être dit même si le travail est interrompu.
- Un fichier inachevé se supprime **avant** de mesurer la place libre, sinon il s'interdit lui-même.
- Compter les essais d'un travail avant de le faire compte aussi les fermetures ordinaires : demander à Android s'il y a vraiment eu un plantage.
- Une caméra liée à la fenêtre se rouvre avant que l'écran ne change : la lâcher en partant, et regarder la prise avant de la reprendre.
- Un drapeau « déjà dit » appartient à une prise, pas à l'application.

**Sécurité, troisième relecture, 28/12/2026**
- Ne pas deviner après coup ce que contient une vidéo : la fiche complétée d'après les morceaux présents attribuait à la vraie vidéo le contenu des faux, puis la laissait remplacer. Contenu inconnu : jamais remplacée.
- « Empreinte impossible » ne veut pas dire « pas de verrouillage » : lecteur bloqué ou protection contre le vol, Android répond pareil. Demander à `isDeviceSecure`.
- Android retire la caméra à une application jamais ouverte pendant des mois (`isAutoRevokeWhitelisted`).
- Rien ne double la première liste de la haute qualité, même ratée une fois.
- Une marge de place se règle sur la taille de la vidéo : 1 Go pour toutes empêchait de finir quatorze secondes de film.
- GitHub reprend le code du dernier programme d'un script PowerShell : finir par `exit 0` quand un échec était prévu.

**Sécurité, quatrième relecture, 28/12/2026** (essais : `StillTrueTest`, `OneVideoTest`, `DisappearedTest`, `SeizedPhoneTest`, `AssemblerTest`)
- Une liste de morceaux ne prouve rien d'un fichier entier envoyé avec elle : seuls des morceaux contrôlés un par un remplacent une vidéo déjà faite.
- « Il l'a encore, mais dans un autre dossier » n'est ni oui, ni non : confondu avec oui, la vidéo était coupée en deux et dite à l'abri.
- Ce qui décide du sort des morceaux se note **au départ** de la prise (`filmee-sans-ordinateur`), pas à la fin : entre les deux, l'ordinateur a pu être retiré puis relié.
- Une phrase affichée doit s'effacer quand sa cause disparaît, suppression comprise. Chaque nouvelle phrase d'échec : qu'est-ce qui l'efface ?
- Une autorisation d'Android peut n'être donnée que pour une fois, et le micro séparément de la caméra : le redemander à l'ouverture, et le dire avant de filmer.
- « Image donnée à l'écriture » n'est pas « image écrite » : seule la seconde fait vibrer.
- Une mise à jour se fait avec l'ancien programme encore ouvert : réessayer tant qu'il tient l'entrée, et le dire.
- Un dossier entier qui disparaît est peut-être en train d'être déplacé : attendre dix minutes avant d'alarmer.

**Envoi**
- Le manifeste part d'un seul tenant : lu en entier avant l'envoi.
- Un fichier en échec laisse passer les autres, mais l'ordre normal revient après une coupure.
- Une connexion muette est abandonnée en quelques secondes. Après un changement de réseau, toutes les adresses sont essayées à nouveau.
- « À l'abri » n'est jamais affiché avant la confirmation du récepteur.
- Le manifeste annonce dès le premier morceau les autres vidéos de la prise ; sinon, l'ordinateur refuse la suite.

- Une erreur imprévue dans l'envoi ne doit jamais fermer l'application : la prise en cours s'arrêterait.
- Un ordinateur retiré puis relié reçoit encore ce qui l'attendait : les morceaux ne sont pas effacés entre-temps.

**Sécurité**
- Le premier arrivé fait foi : rien n'est remplacé sur l'ordinateur.
- Un serveur dont l'identité a changé n'est jamais accepté d'un simple geste.
- Aucune autorisation propre à l'app dans le manifeste Android : elle bloquerait la mise à jour depuis la 0.9.0.
- Retirer du téléphone ne concerne que le dossier interne de Témoin.

**Code d'arrêt**
- Une question d'empreinte peut ne jamais recevoir de réponse : elle ne doit rien bloquer d'autre (`aQuestionWithoutAnswerDoesNotBlockTheCode`).
- Android 17 ne dit plus que le lecteur d'empreinte est bloqué : il prend le code du téléphone, puis redemande le doigt. Un « réussi » obtenu par ce code est refusé (`aSuccessByThePhoneCodeIsRefused`).
- Un réglage mal écrit, téléphone plein, est quand même changé en mémoire : remettre l'ancien avant de dire non (`aCodeThatWasNotWrittenIsNotTheCode`).
- Un écran posé par-dessus « Filmer » doit redire l'alerte qu'il cache (`theKeypadSaysWhatIsWrong`).
- Lecteur bloqué, le Galaxy répond « erreur 7 » sans proposer le code du téléphone, pourtant permis : le redemander seul (`aBlockedReaderStillLeavesThePhoneCode`, vu le 01/01/2027).
- Un envoi « muet » reprend souvent en quelques secondes : ne pas alarmer avant douze (`aShortHiccupIsSilent`).

**NAS (V2)** : TerraMaster TOS 7, WebDAV en HTTPS, port 474. Vu en vrai avec la 0.2 : certificat inconnu, puis erreur 404 (mauvais dossier), puis connexions fermées en cours d'envoi.
