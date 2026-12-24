# Reprendre ici

Mis à jour le 24/12/2026. À lire en premier dans toute nouvelle session. À corriger après chaque morceau de travail terminé.

## Où l'on en est
- **Étape 0 validée le 24/12/2026.** Maquette acceptée : https://claude.ai/artifact/AR3ejspkzStMqnCndqyqqn (privée, elle appartient à la personne). Choix d'écran : décisions D9 à D13 du cahier des charges.
- **Étape 1 en cours, « Je filme et je relis ».** Le code est dans `temoin/` (`contrat`, `media`, `capture`, `app`) : prise de vue, sens de la vidéo, aperçu, arrêt par appui long, relecture, diagnostic, reprise d'une prise interrompue.
- **Essai court réussi sur téléphone virtuel, Android 11 et 17** (24/12/2026, commit `7e0a878`) : droit, couché, caméra avant, écran éteint, micro refusé, application tuée. **Jamais essayé sur un vrai téléphone.**
- Relecture de l'étape faite une fois, par l'assistant seul.
- La vidéo unique est assemblée par `Mp4Join` (`core`), comme sur l'ordinateur : il n'y a plus de second fichier écrit pendant la prise.
- Ancienne application gelée dans `app/`, commit `d71c0a8`. Son moteur est bon ; deux défauts téléphone couché, causes notées dans `ETAPES.md`.
- La publication est manuelle. En ligne aujourd'hui : 0.9.1, signée avec la clé du propriétaire.

## Prochaine action
1. Lire le résultat de l'essai long (trois minutes par prise) : tâche GitHub « Nouvelle application », lancée à la main avec l'option `long`.
2. **Avec l'accord de la personne seulement**, lancer la tâche « Version d'essai à installer » (`essai-telephone.yml`, option `accord`) : elle signe `org.temoin.essai` avec la clé habituelle et crée la page « Version d'essai ». Jamais lancée à ce jour. La page de la 0.9.1 n'est pas touchée.
3. Essai réel de l'étape 1, puis lire son diagnostic avant toute correction.

## En attente d'une réponse
L'accord pour signer et déposer la version d'essai.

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
