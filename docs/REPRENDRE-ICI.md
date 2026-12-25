# Reprendre ici

Mis à jour le 25/12/2026. À lire en premier dans toute nouvelle session. À corriger après chaque morceau de travail terminé.

## Où l'on en est
- **Étape 0 validée le 24/12/2026.** Maquette acceptée : https://claude.ai/artifact/AR3ejspkzStMqnCndqyqqn (privée, elle appartient à la personne). Choix d'écran : décisions D9 à D13 du cahier des charges.
- **Étape 1 validée le 25/12/2026** sur le Galaxy S25 Ultra. Version en ligne depuis le 25/12/2026 : « étape 2, essai 1 », commit `3f01b00`, https://github.com/AugustinShari/Camera-test-Claude/releases/tag/version-essai
- **Étape 2 validée le 25/12/2026** : environ 1,4 s manquante, téléphone éteint en pleine prise. **Étape 3 en cours, « Une coupure ne perd rien ».** Le code de l'application est dans `temoin/`.
- Le logiciel Windows 1.3.1 est gardé tel quel (accord du 25/12/2026) : rien n'y change pendant la V1, sauf défaut prouvé et accord de la personne.
- La vidéo unique est assemblée par `Mp4Join` (`core`), sur le téléphone comme sur l'ordinateur.
- Ancienne application gelée dans `app/`, commit `d71c0a8`. La publication est manuelle. En ligne : 0.9.1, signée avec la clé du propriétaire, toujours reliée à l'ordinateur.

## Prochaine action
Étape 3 :
1. [x] `CatchUpJob` : Android réveille Témoin, fermé ou après un redémarrage, tant qu'il reste une vidéo à envoyer (`JobScheduler`, composant d'Android).
2. [ ] Témoin fermé ne tourne que s'il reste une vidéo à envoyer (décision D14, demande de la personne). Essai automatique en cours : prise finie sans réseau, téléphone redémarré, Témoin jamais rouvert (`envoi.py`, `redemarre`).
3. [ ] Relecture ciblée, essais longs, version « étape 3, essai 1 » (`versionCode` 4), **demander l'accord**, puis `essai-telephone.yml`.

À faire pendant l'essai réel : 3 minutes téléphone couché, et une extinction après une minute.
Limite à dire : après un redémarrage, rien ne part avant le premier déverrouillage du téléphone.
À surveiller : une fois, sur Android 17 virtuel, la caméra avant s'est figée à l'extinction de l'écran. Jamais revu, cause non établie.

Le connecteur Google Drive refuse les fichiers de plus de 10 Mo.

## En attente d'une réponse
Rien.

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
