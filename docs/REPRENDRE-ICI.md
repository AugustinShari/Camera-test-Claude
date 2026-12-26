# Reprendre ici

Mis à jour le 25/12/2026. À lire en premier dans toute nouvelle session. À corriger après chaque morceau de travail terminé.

## Où l'on en est
- **Étape 0 validée le 24/12/2026.** Maquette acceptée : https://claude.ai/artifact/AR3ejspkzStMqnCndqyqqn (privée, elle appartient à la personne). Choix d'écran : décisions D9 à D13 du cahier des charges.
- **Étape 1 validée le 25/12/2026** sur le Galaxy S25 Ultra. Version en ligne : « étape 3 bis, essai 1 » et ordinateur 1.4.0, https://github.com/AugustinShari/Camera-test-Claude/releases/tag/version-essai
- **Étape 2 validée le 25/12/2026** : environ 1,4 s manquante, téléphone éteint en pleine prise. **Étape 3 en cours, « Une coupure ne perd rien ».** Le code de l'application est dans `temoin/`.
- Le logiciel Windows 1.3.1 est gardé tel quel (accord du 25/12/2026) : rien n'y change pendant la V1, sauf la suppression des vidéos, demandée par la personne le 25/12/2026.
- La vidéo unique est assemblée par `Mp4Join` (`core`), sur le téléphone comme sur l'ordinateur.
- Ancienne application gelée dans `app/`, commit `d71c0a8`. La publication est manuelle. En ligne : 0.9.1, signée avec la clé du propriétaire, toujours reliée à l'ordinateur.

## Prochaine action
Étape 3 :
1. [x] `CatchUpJob` : Android réveille Témoin, fermé ou après un redémarrage, tant qu'il reste une vidéo à envoyer (`JobScheduler`, composant d'Android).
2. [x] Témoin fermé ne tourne que s'il reste une vidéo à envoyer (décision D14, demande de la personne). Essais courts réussis sur Android 11 et 17 virtuels : téléphone redémarré, la suite arrive en 3 à 6 s sans rouvrir Témoin, puis plus aucun réveil prévu.
3. [x] Essais longs réussis le 25/12/2026 sur Android 11 et 17 virtuels, version « étape 3, essai 1 » (`versionCode` 4), commit `da1ffb7`.
4. [x] Accord donné pour cette seule version, « étape 3, essai 1 » signée et déposée.
5. [ ] **Essai réel n° 1 bon** (résultats dans `ETAPES.md`), aucun défaut à corriger. **Validé le 25/12/2026.**
6. **Étape 3 bis en cours, « Je supprime mes vidéos »**, avant l'étape 4 (choix de la personne). Règles : D15 du cahier des charges.
   - [x] Téléphone : `DeleteScreen`, `Owner` (empreinte ou code), `Library.delete`. Essai réussi sur Android 11 et 17 virtuels.
   - [x] Échange : `ECHANGE.md`, partie 8. Rappel : dans `ECHANGE.md` comment le téléphone apprend qu'une vidéo n'est plus sur l'ordinateur, et annonce les siennes supprimées. Un téléphone volé ne doit rien apprendre de plus.
   - [x] Ordinateur 1.4.0 (`DeleteBar`, `Assembler.delete`), **corbeille jamais essayée sous Windows** : sélection, case à cocher, Corbeille, avertissement rouge. Supprimer aussi les morceaux, sinon la vidéo se refait.
   - [x] Téléphone : notification à l'ouverture (`MissingNotice`), « Renvoyer », annonce des vidéos supprimées (`Farewells`). Essai réussi sur Android 11 et 17 virtuels (`envoi.py`, `renvoyer`).
   - [x] Version « étape 3 bis, essai 1 » (`versionCode` 5) et ordinateur 1.4.0 : les quatre séries longues ont réussi avec ce même code, en deux passages (`11e7a87`, `553beee`) ; les échecs venaient de l'accueil d'Android virtuel devant Témoin. Corbeille prouvée sur un vrai Windows (`TrashTest`).
   - [x] Accord donné pour ces deux versions, déposées le 26/12/2026 (commit `1a230b6`). Mise à jour 1.3.1 → 1.4.0 essayée sur un vrai Windows : remplacée, réglages intacts.
   - [ ] **Attendre l'essai réel**, puis lire le diagnostic avant toute correction.

À faire pendant l'essai réel : 3 minutes téléphone couché, et une extinction après une minute.
Limite à dire : après un redémarrage, rien ne part avant le premier déverrouillage du téléphone.
Caméra avant figée deux fois sur Android 17 virtuel : la caméra virtuelle annonce les images sans les livrer (`metadata arrived: true, buffers left: 2`), avant l'extinction de l'écran. Témoin le détecte en 8,5 s. À vérifier sur le vrai téléphone : 30 s de caméra avant, écran éteint au milieu.

Le connecteur Google Drive refuse les fichiers de plus de 10 Mo.

## En attente d'une réponse
Résultat de l'essai réel n° 1 de l'étape 3 bis.

## Travail non terminé
Étape 3, voir les cases ci-dessus.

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
