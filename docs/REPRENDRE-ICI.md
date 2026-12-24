# Reprendre ici

Mis à jour le 24/12/2026. À lire en premier dans toute nouvelle session. À corriger après chaque morceau de travail terminé.

## Où l'on en est
- **Étape 0 validée le 24/12/2026.** Maquette acceptée : https://claude.ai/artifact/AR3ejspkzStMqnCndqyqqn (privée, elle appartient à la personne). Choix d'écran : décisions D9 à D13 du cahier des charges.
- **Étape 1 en cours, « Je filme et je relis ».** Le code est dans `temoin/` (`contrat`, `media`, `capture`, `app`) : prise de vue, sens de la vidéo, aperçu, arrêt par appui long, relecture, diagnostic, reprise d'une prise interrompue.
- **Essais réussis sur téléphone virtuel, Android 11 et 17** (24/12/2026, commit `30cebc9`) : trois minutes droit, trois minutes couché avec l'écran éteint, caméra avant, micro refusé, application tuée. **Jamais essayé sur un vrai téléphone.**
- Relecture de l'étape faite une fois, par l'assistant seul.
- La vidéo unique est assemblée par `Mp4Join` (`core`), comme sur l'ordinateur : il n'y a plus de second fichier écrit pendant la prise.
- Ancienne application gelée dans `app/`, commit `d71c0a8`. Son moteur est bon ; deux défauts téléphone couché, causes notées dans `ETAPES.md`.
- La publication est manuelle. En ligne aujourd'hui : 0.9.1, signée avec la clé du propriétaire.

## Prochaine action
1. **Attendre l'essai réel n° 2 de l'étape 1.** « étape 1, essai 2 » signé et déposé le 24/12/2026 avec l'accord de la personne (commit `bdc7388`) : https://github.com/AugustinShari/Camera-test-Claude/releases/tag/version-essai. À faire : ouvrir droit, coucher, filmer trois minutes avec l'écran éteint au milieu ; puis trois minutes droit ; regarder sur l'ordinateur ; partager le diagnostic.
2. Lire le diagnostic avant toute correction. À vérifier d'abord : « liée : écran true, vidéo true » après avoir couché le téléphone, aucun « trou de » au réveil de l'écran, sens gardé.
3. Pour une nouvelle version : augmenter `versionCode` et `versionName`, refaire les essais, **redemander l'accord**, puis lancer `essai-telephone.yml` avec l'option `accord`.

Résultats de l'essai réel n° 1 : `ETAPES.md`. Le connecteur Google Drive refuse les fichiers de plus de 10 Mo : demander les remarques par écrit, ou une courte vidéo.

## En attente d'une réponse
Le résultat de l'essai n° 2, les remarques dites dans trois vidéos de l'essai n° 1, puis « validé ».

## Travail non terminé
Rien.

## Pour travailler
- JDK 21, SDK Android dans `/opt/android-sdk` (à réinstaller dans une nouvelle session, voir `ancienne-base/AVANCEMENT.md`, « Comment reprendre »).
- Nouvelle application : `./gradlew :temoin:contrat:test :temoin:media:testReleaseUnitTest :temoin:capture:testReleaseUnitTest :temoin:app:testReleaseUnitTest :temoin:app:lintRelease :temoin:app:assembleRelease`. Écrans en image : `./gradlew -Pcaptures :temoin:app:testDebugUnitTest --tests '*ScreensTest*'`.
- Pas de téléphone virtuel dans le conteneur (`/dev/kvm` absent) : il tourne sur GitHub.
- Ancienne base : `./gradlew :core:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleRelease` : 181 tests, 0 échec attendu.
- Android 17 (API 37) : la plateforme et l'image d'émulateur existent chez Google ; pas encore essayées ici. L'ancienne application vise Android 16.

## Message pour ouvrir une nouvelle session
```
Lis CLAUDE.md puis docs/REPRENDRE-ICI.md, et continue à la « Prochaine action ».
```
