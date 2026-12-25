# Reprendre ici

Mis à jour le 25/12/2026. À lire en premier dans toute nouvelle session. À corriger après chaque morceau de travail terminé.

## Où l'on en est
- **Étape 0 validée le 24/12/2026.** Maquette acceptée : https://claude.ai/artifact/AR3ejspkzStMqnCndqyqqn (privée, elle appartient à la personne). Choix d'écran : décisions D9 à D13 du cahier des charges.
- **Étape 1 validée le 25/12/2026** sur le Galaxy S25 Ultra. Version en ligne : « étape 1, essai 2 », commit `bdc7388`, https://github.com/AugustinShari/Camera-test-Claude/releases/tag/version-essai
- **Étape 2 en cours, « La vidéo arrive ailleurs pendant que je filme ».** Le code de l'application est dans `temoin/`.
- Le logiciel Windows 1.3.1 est gardé tel quel (accord du 25/12/2026) : rien n'y change pendant la V1, sauf défaut prouvé et accord de la personne.
- La vidéo unique est assemblée par `Mp4Join` (`core`), sur le téléphone comme sur l'ordinateur.
- Ancienne application gelée dans `app/`, commit `d71c0a8`. La publication est manuelle. En ligne : 0.9.1, signée avec la clé du propriétaire, toujours reliée à l'ordinateur.

## Prochaine action
Construire l'étape 2, un morceau commité à la fois :
1. [x] `docs/ECHANGE.md` : comment le téléphone et l'ordinateur se parlent, d'après le logiciel 1.3.1.
2. [x] `contrat` : liste des morceaux et code de liaison, avec les tests nommés d'après les pièges.
3. [x] `envoi` : connexion chiffrée au seul ordinateur reconnu, envoi, file d'attente.
4. [x] `app` : envoi pendant la prise, morceaux gardés jusqu'à confirmation, diagnostic de l'envoi.
5. [x] `app` : « Mon ordinateur », lecture du QR code, phrases d'état, états de « Mes vidéos ».
6. [ ] Essai automatique avec le vrai logiciel d'ordinateur, puis téléphone coupé net en pleine prise : écrit (`outils/banc/envoi.py`), premier passage en cours.
7. [ ] Relecture ciblée, essais longs, **demander l'accord**, puis `essai-telephone.yml` avec l'option `accord`.

À l'occasion de l'essai réel : lire une vidéo couchée sur l'ordinateur Windows, et une prise de 3 minutes couchée si possible.

Le connecteur Google Drive refuse les fichiers de plus de 10 Mo.

## En attente d'une réponse
Rien.

## Travail non terminé
Étape 2, voir les cases ci-dessus.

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
