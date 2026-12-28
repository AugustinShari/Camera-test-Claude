# Reprendre ici

Mis à jour le 28/12/2026. À lire en premier dans toute nouvelle session. À corriger après chaque morceau de travail terminé.

## Où l'on en est
- **Étapes 0, 1, 2, 3, 3 bis et 4 validées** (dates et résultats dans `ETAPES.md`). Maquette acceptée : https://claude.ai/artifact/AR3ejspkzStMqnCndqyqqn (privée, elle appartient à la personne). Choix d'écran : décisions D9 à D13.
- **Étape 5 en cours, « Je filme en un geste, téléphone verrouillé »**, ouverte le 28/12/2026 après « validé » pour l'étape 4.
- En ligne depuis le 27/12/2026, 19:16 UTC : « étape 4, essai 3 » (`versionCode` 8), compilé depuis `3940dc8`, et ordinateur 1.5.0 inchangé, https://github.com/AugustinShari/Camera-test-Claude/releases/tag/version-essai
- Le logiciel Windows n'est modifié que pour la suppression des vidéos et son avis au téléphone (demandes de la personne).
- La vidéo unique est assemblée par `Mp4Join` (`core`), sur le téléphone comme sur l'ordinateur.
- Ancienne application gelée dans `app/`, commit `d71c0a8`. La publication est manuelle. En ligne : 0.9.1, signée avec la clé du propriétaire, toujours reliée à l'ordinateur.

## Prochaine action
**Étape 5.** Réponses de la personne (28/12/2026), décision D18 : volet rapide et double appui sur la touche latérale ; prévoir aussi la touche Bixby (Galaxy S10) et les raccourcis de l'écran verrouillé ; vibration au départ ; l'image comme d'habitude ; prêt à refilmer.
- [x] Écrit le 28/12/2026 : `QuickActivity` (fenêtre par-dessus l'écran verrouillé), `QuickTile`, `QuickButtons` (icône « Filmer »), `Buzz`, `QuickScreen`, `CameraWindow` (commun aux deux fenêtres).
- [x] Relecture par deux agents, sécurité et fiabilité (28/12/2026) : onze défauts démontrés, dont un présent depuis l'étape 1 (mis en liste d'attente). Les autres sont corrigés. Les plus graves : la fenêtre rapide se fermait avant de filmer ; téléphone verrouillé, la tuile laissait arrêter une prise lancée dans Témoin ; un appui pendant la fin de la vidéo précédente était perdu.
- [x] Vérification des corrections par un troisième agent (28/12/2026) : quatre petits défauts autour d'un appui fait juste après un arrêt, corrigés ; aucun chemin trouvé contre S2 et S5.
- [x] Essais longs sur Android 11 et 17 virtuels, `ffc155a` (28/12/2026) : 360 vérifications sur 364, aucun plantage. Étape 5 : toutes bonnes (`rapide()` dans `outils/banc/temoin.py`, `StageFiveTest`, `AnotherAppTest`, et `QuickActivityTest` dans un Android imité). Les quatre lignes ratées sont ailleurs : trois par la caméra avant virtuelle (défaut connu, ci-dessous), une par la copie HD, trop lente sans carte graphique, donc complétée en haute qualité comme prévu ; l'essai a été précisé.
  - De l'appui au bouton d'arrêt : 2,7 à 3,3 s sur Android 11 virtuel, 4,3 à 5,9 s sur Android 17 virtuel. **Les 3 secondes ne se jugent que sur le Galaxy.** Un seul essai, dix minutes : tâche « Nouvelle application », entrée `seul` = `rapide`.
- [ ] **Demande de la personne, 28/12/2026, avant tout accord : corriger la faille connue et faire relire tout le code plusieurs fois par cinq agents, la sécurité d'abord.**
  - [x] Faux écran dessiné par une autre application par-dessus Témoin (présent depuis l'étape 1) : effacé, `CameraWindow.alone`, essai `AnotherAppTest.aFakeScreenOverTemoinIsErased`, bon sur Android 17 virtuel.
  - [x] Relecture 1, cinq agents, un domaine chacun, tout le code (`dd0f1e2`) : 33 défauts, dont 6 importants, sans que l'un d'eux ait été vu en vrai. Tous corrigés le jour même (`397bd45` à `373636c`), presque tous avec un essai. Décisions D19 à D21, pièges dans `REPRISE.md`. Le logiciel Windows change : 1.5.1.
  - [x] Essais GitHub de `373636c` : tout bon sur Android 11 virtuel ; sur Android 17, deux lignes ratées par la caméra avant virtuelle figée (défaut connu). L'avis de taille fixe passe par Google. Windows : installateur 1.5.1 fabriqué avec l'outil contrôlé, noms courts refusés (`8f3d81c`, tâche 52307003089).
  - [x] Relecture 2, cinq agents, les corrections d'abord : 37 défauts, dont 3 importants et une bonne partie créés par les corrections de la première. Tous vérifiés dans le code, puis corrigés (`0fe08c7`, `c47ae5c`) avec un essai, sauf un, écrit comme limite dans le cahier (partie 7).
  - [x] Essais GitHub de `c47ae5c` : 316 vérifications bonnes sur Android 11 et 17 virtuels, une prise ratée par la caméra avant virtuelle (défaut connu). Vrai Windows : `TrashTest` 4 sur 4, installateur 1.5.1 fabriqué.
  - [x] Relecture 3, cinq agents, les corrections de la deuxième d'abord : 22 défauts différents, dont 1 important (fiches de la 1.5.0, remplacé par une règle plus simple). Tous corrigés, sauf « Renvoyer » vers un ordinateur qui n'a qu'un bout de la prise : la carte le dit, la vidéo entière reste dans « Temoin ».
  - [x] Essais GitHub de `9705469` : 313 bonnes, 2 ratées. Une vraie, Android 11 seulement : un message d'Android posé sur le bouton rouge faisait refuser le toucher ; corrigé (`1f67f36`), à revoir sur téléphone virtuel. L'autre : un départ en 8,5 s sur Android 17 virtuel, lent sans carte graphique.
  - [x] **Relecture 4, la dernière prévue**, cinq agents, sur `9705469` (28/12/2026) : 21 défauts différents, dont 1 important : sur l'ordinateur, un faux fichier entier envoyé par un voleur pouvait remplacer une vraie copie légère dont le dossier d'origine avait été effacé. Presque tous reproduits par un essai qui échouait (sauf trois textes), puis corrigés, sauf un écrit dans D20 (prise interrompue faite par la 1.5.0 : la vidéo est gardée, mais peut changer de nom). Essais rapides tous bons (ordinateur 146, envoi 69, application 163).
  - [x] Essais GitHub de `59bfbfb` : envoi 112 sur 112 sur Android 11 et sur Android 17 virtuels, dont `offlineUntilRestart` (bouton rouge couvert, corrigé par `1f67f36`). Vrai Windows : `TrashTest` 4 sur 4, installateur 1.5.1 fabriqué. Une seule erreur sur la prise de vue, la même sur les deux : la question du micro, maintenant reposée à l'ouverture, cachait « Filmer » au robot d'essai ; les autres lignes ratées en découlent (une prise de moins). Le robot y répond maintenant.
  - [x] Essais longs de `a38cc21` (robot corrigé), mêmes pièces que `59bfbfb` : tout bon sur Android 11 virtuel et pour l'envoi sur les deux. Android 17 : deux lignes ratées sur une seule prise, caméra avant virtuelle figée 1,5 s après le départ, avant l'extinction de l'écran, vue puis relancée par Témoin (défaut connu, ci-dessous).
  - La personne demande d'économiser son quota : **ne jamais relancer un agent qui a déjà rendu son compte rendu, et pas de relecture 5 sans son accord.**
  - [ ] **À faire par la personne, sur GitHub** : « Required reviewers » dans *Settings › Environments › publication* (`outils/signature/LISEZMOI.md`). Sans cela, qui peut écrire dans le dépôt peut faire signer n'importe quoi.
- [ ] Version « étape 5, essai 1 » (`versionCode` 9), **redemander l'accord après ces relectures**, puis publier par « Version d'essai à installer » : `accord` = les 40 caractères du commit accepté, `ordinateur` coché (1.5.1). **Juste après, inscrire la somme du nouvel installateur dans `outils/signature/ordinateur-en-ligne.txt`**, sinon la publication suivante sans « ordinateur » s'arrêtera.

Ce que seul le Galaxy dira :
- la touche latérale filme-t-elle sans déverrouiller ? D'après des guides, Samsung peut le demander pour une application autre que les siennes ;
- l'icône « Filmer » apparaît-elle dans la liste de cette touche ? Aux raccourcis de l'écran verrouillé, Samsung range les autres applications sous « Déverrouillage nécessaire ».
Un bouton qui ne filme pas vraiment sera retiré de l'écran « Bouton rapide ».

**Étape 4, terminée.** Ce qui a été fait :

1. **Notification à tout moment** (`ECHANGE.md`, partie 9).
   - [x] Ordinateur : `WebPush` (chiffrement contrôlé avec l'exemple officiel de la RFC 8291), `Notices`, `Receiver`, `Assembler.vanished` (dossier supprimé à la main).
   - [x] Téléphone : `NoticeLine`, `NoticeService`, `Sender.noticed`. Bibliothèques UnifiedPush, sans compte Google.
   - [x] Banc `envoi.py`, `prevenir` : vrai aller-retour par Google réussi le 26/12/2026 sur Android 11 et 17 virtuels, Témoin fermé : moins d'une seconde.
2. [x] Copie légère écrite : `LightCopy` (second encodeur), `Shipment` et `Cover` (ordre d'envoi, attente du Wi-Fi), `Listing` pour chaque vidéo.
   - [x] Banc `envoi.py`, `rue` : réussi le 26/12/2026 sur Android 11 et 17 virtuels (`f077105`) : 5 ou 6 morceaux légers arrivés pendant la prise sans Wi-Fi, rien de la haute qualité ; elle arrive 2 s après le retour du Wi-Fi, téléphone redémarré et Témoin fermé.
3. [x] Tailscale guidé sur le téléphone (`Tailscale`, `OutsideCard`). L'ordinateur avait déjà son guide. **Aucun essai avec un vrai Tailscale** : il faut un compte, seul l'essai réel le dira.
4. [x] Relecture par huit agents, le 26/12/2026 (accord de la personne) : 22 défauts, aucun écarté par les contradicteurs, tous corrigés (avec un essai automatique, sauf cinq qui ne se voient que sur une vraie caméra ou une vraie notification), sauf un laissé exprès (encodeur principal impossible à recréer : garder la petite image vaut mieux que rien). Les plus graves : avec Tailscale, le réseau des appels 4G faisait croire à un réseau gratuit ; un fichier d'avis impossible à écrire empêchait le logiciel Windows de s'ouvrir ; « Renvoyer » une grosse vidéo recommençait sans fin.
   - Essai long `10bf9f4` : téléphone coupé, l'ordinateur prenait la petite image comme vidéo principale. Corrigé des deux côtés (`Shipment`, `Assembler.lightIsMain`).
5. [x] Essais longs bons sur Android 11 et 17 virtuels, commit `60484c4` (27/12/2026) : Wi-Fi coupé puis revenu six fois sur chacun, sans rien oublier ; téléphone éteint net, il manque 0,3 s, en haute qualité. Une seule ligne ratée, une mesure du banc non captée. En répétant ces essais, deux défauts de plus, corrigés : un réveil restait prévu une fois tout arrivé (`planCatchUp`, un appel à la fois), et la haute qualité était oubliée si le Wi-Fi revenait pendant la recherche (`Shipment.unfinished`). Logiciel Windows : essais bons sur un vrai Windows.
   - [x] Accord donné le 27/12/2026 pour ces deux versions, signées et déposées. Mise à jour 1.4.0 → 1.5.0 et avis envoyé par le programme installé : essayés sur un vrai Windows. Une première tentative s'était arrêtée sur un essai trop pressé (`BadNetworkTest`), corrigé ; il tourne maintenant aussi dans « Compilation ».
   - [x] **Essai réel n° 1, le 27/12/2026 : raté.** Aucune image, huit prises sur huit, quel que soit le réseau (`ETAPES.md`). Cause : une troisième image demandée à la caméra du S25 Ultra pour la copie légère.
6. [x] Compte Tailscale expliqué à la personne le 26/12/2026. Reste à lire à nouveau le code de l'ordinateur, depuis la nouvelle version.

7. **Version « étape 4, essai 2 » (`versionCode` 7), ordinateur inchangé (1.5.0).**
   - [x] La caméra ne donne plus que deux images (écran, vidéo), comme à l'étape 3 bis. La petite image est tirée de la vidéo encodée (`SmallImage`, `GlCopy`), dans un fil à part.
   - [x] Relecture par un agent, puis essais sur téléphones virtuels : deux défauts de plus trouvés et corrigés. Un encodeur fermé pendant l'écriture de sa dernière image faisait planter Témoin (danger présent depuis l'étape 1) ; un avis retardé par Google disait absente une vidéo tout juste renvoyée.
   - [x] Essais du 27/12/2026 sur Android 11 et 17 virtuels. Courts (`0103b81`) : 226 vérifications sur 226. Longs : envoi 166 sur 166, Wi-Fi coupé puis revenu six fois sur chacun, aucun plantage ; trois lignes ratées ailleurs, deux par la caméra avant virtuelle figée (défaut connu, ci-dessous) et une par une erreur de l'essai lui-même, corrigée puis réussie dix fois sur dix.
   - [x] Accord donné le 27/12/2026 pour cette seule version, signée et déposée. Publier sans changer le logiciel Windows : tâche « Version d'essai à installer », `accord` coché, `ordinateur` non coché.
   - [x] **Essai réel n° 2, le 27/12/2026 : bon** (`ETAPES.md`).
   Les téléphones virtuels donnent trois images sans se plaindre : **eux seuls ne prouvent rien sur la caméra du S25 Ultra.** La preuve est que le réglage de la caméra est redevenu celui de l'étape 3 bis.
8. **Version « étape 4, essai 3 » (`versionCode` 8), ordinateur inchangé (1.5.0)** : choix de ce qui part en 4G ou 5G, copie légère en HD (D17, demande du 27/12/2026).
   - [x] Écrit : `Allowed`, `Shipment` (envoi), `MobileChoice`, `MobileScreen` (application), `LightOutput.width`.
   - [x] Relecture par six agents (27/12/2026) : onze défauts, tous confirmés, tous corrigés. Le plus grave, trouvé aussi par l'essai de bout en bout : toucher un choix faisait planter Témoin.
   - [x] Essais sur Android 11 et 17 virtuels, `f920d28` (27/12/2026), dont `choix` dans `envoi.py` (chaque choix fait à l'écran, dehors, sans Wi-Fi). Courts : envoi 184 sur 184 ; ailleurs, deux lignes ratées par la caméra avant virtuelle figée (défaut connu). Longs : 332 sur 332. « Compilation » a échoué seulement parce que GitHub n'avait pas de Mac libre.
   - La HD n'est prouvée que sur un point : elle se fabrique et arrive. Sur téléphone virtuel, sans carte graphique, elle prend du retard ; **seul le Galaxy dira si elle suit**.
   - [x] Accord donné le 27/12/2026 pour cette seule version, signée et déposée.
   - [x] **Essai réel n° 3, le 28/12/2026 : bon, étape 4 validée** (`ETAPES.md`).

À dire avec l'accord : l'avis passe, chiffré, par Google ; « Forcer l'arrêt » de Témoin le bloque jusqu'à la prochaine ouverture.
Limite à dire : après un redémarrage, rien ne part avant le premier déverrouillage du téléphone.
Caméra avant figée sur Android 17 virtuel, environ une fois sur trois : comparée le 27/12/2026 (tâche « Caméra avant, comparaison »), 8 fois sur 20 avec l'ancien code de la caméra et 4 fois sur 20 avec le nouveau, donc sans rapport avec lui : la caméra virtuelle annonce les images sans les livrer (`metadata arrived: true, buffers left: 2`), avant l'extinction de l'écran. Témoin le détecte en 8,5 s. À vérifier sur le vrai téléphone : 30 s de caméra avant, écran éteint au milieu.

Le connecteur Google Drive refuse les fichiers de plus de 10 Mo.

## En attente d'une réponse
Accord demandé le 28/12/2026 pour publier « étape 5, essai 1 » (`versionCode` 9) et l'ordinateur 1.5.1. Sans « oui », ne rien lancer.

## Travail non terminé
Étape 5 : relectures de sécurité terminées et corrigées, essais longs bons, accord demandé. Tout le code écrit est enregistré et poussé. Rien n'est signé ni publié depuis « étape 4, essai 3 ».

## Pour travailler
- JDK 21, SDK Android dans `/opt/android-sdk` (à réinstaller dans une nouvelle session, voir `ancienne-base/AVANCEMENT.md`, « Comment reprendre »).
- Nouvelle application : `./gradlew :temoin:contrat:test :temoin:envoi:test :temoin:media:testReleaseUnitTest :temoin:capture:testReleaseUnitTest :temoin:app:testReleaseUnitTest :temoin:app:lintRelease :temoin:app:assembleRelease`. Écrans en image : `./gradlew -Pcaptures :temoin:app:testDebugUnitTest --tests '*ScreensTest*'`.
- Pas de téléphone virtuel dans le conteneur (`/dev/kvm` absent) : il tourne sur GitHub.
- Ancienne base : `./gradlew :core:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleRelease` : 181 tests, 0 échec attendu.
- Android 17 (API 37) : la plateforme et l'image d'émulateur existent chez Google ; pas encore essayées ici. L'ancienne application vise Android 16.

## Message pour ouvrir une nouvelle session
```
Lis CLAUDE.md puis docs/REPRENDRE-ICI.md, et continue à la « Prochaine action ».
```
