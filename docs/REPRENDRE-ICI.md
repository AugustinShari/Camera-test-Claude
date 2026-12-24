# Reprendre ici

Mis à jour le 24/12/2026. À lire en premier dans toute nouvelle session. À corriger après chaque morceau de travail terminé.

## Où l'on en est
- **Étape 0 en cours.** Essai réel de la 0.9.1 fait et noté dans `ETAPES.md` : le moteur est bon, deux défauts téléphone couché.
- Dépôt rangé : cahier des charges, étapes et règles à la racine de `docs/` ; ancienne application gelée dans `app/`, étiquette `ancienne-base-0.9.1`.
- La publication est devenue manuelle. En ligne aujourd'hui : 0.9.1, signée avec la clé du propriétaire.
- Aucun code de la nouvelle application n'existe encore.

## Prochaine action
**Montrer une maquette des quatre écrans** (cahier des charges, section 5), en français, à la taille du S25 Ultra, téléphone droit et couché. Attendre « validé ».
Ensuite seulement, l'étape 1 : créer `temoin/`, avec la prise de vue, l'orientation corrigée, l'aperçu sans déformation et le fichier de diagnostic.

## En attente d'une réponse
- Plus ancienne version d'Android à prendre en charge : Android 11 par défaut.
- `journal-reception.txt` de l'essai n° 2, pour savoir si l'envoi se fait pendant la prise.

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
