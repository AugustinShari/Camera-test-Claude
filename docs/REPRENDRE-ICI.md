# Reprendre ici

Mis à jour le 24/12/2026. À lire en premier dans toute nouvelle session. À corriger après chaque morceau de travail terminé.

## Où l'on en est
- **Étape 0 validée le 24/12/2026.** Maquette acceptée : https://claude.ai/artifact/AR3ejspkzStMqnCndqyqqn (privée, elle appartient à la personne). Choix d'écran : décisions D9 à D13 du cahier des charges.
- **Étape 1 ouverte, « Je filme et je relis ». Rien n'est encore écrit** : le dossier `temoin/` n'existe pas. Arrêt volontaire, la personne était à 94 % de sa limite hebdomadaire.
- Ancienne application gelée dans `app/`, commit `d71c0a8`. Son moteur est bon ; deux défauts téléphone couché, causes notées dans `ETAPES.md`.
- La publication est manuelle. En ligne aujourd'hui : 0.9.1, signée avec la clé du propriétaire.

## Prochaine action
**Commencer l'étape 1**, par morceaux, chacun enregistré et poussé dès qu'il est terminé :
1. Lire `docs/REPRISE.md`, puis créer `temoin/` (nom d'application `org.temoin.essai`), limité aux modules utiles à l'étape.
2. Le fichier de diagnostic, écrit au fur et à mesure, et son test « jamais dedans ».
3. La prise de vue : 1080p, 30 images par seconde, son, écran éteint, orientation relevée au départ (l'ancien code supposait toujours le téléphone droit).
4. L'écran Filmer selon la maquette : aperçu sans déformation, arrêt par appui long. Relire la vidéo et partager le diagnostic. Ne montrer que ce qui marche déjà à cette étape.
5. Essais courts sur émulateur, Android 11 et la version la plus récente, puis demander l'accord avant toute signature ou publication pour l'essai sur le téléphone.

## En attente d'une réponse
Rien.

## Travail non terminé
Rien.

## Pour travailler
- JDK 21, SDK Android dans `/opt/android-sdk` (à réinstaller dans une nouvelle session, voir `ancienne-base/AVANCEMENT.md`, « Comment reprendre »).
- `./gradlew :core:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleRelease` : 181 tests, 0 échec attendu.
- Android 17 (API 37) : la plateforme et l'image d'émulateur existent chez Google ; pas encore essayées ici. L'ancienne application vise Android 16.

## Message pour ouvrir une nouvelle session
```
Lis CLAUDE.md puis docs/REPRENDRE-ICI.md, et continue à la « Prochaine action ».
```
