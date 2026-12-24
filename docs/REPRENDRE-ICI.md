# Reprendre ici

Mis à jour le 24/12/2026. À lire en premier dans toute nouvelle session. À corriger après chaque morceau de travail terminé.

## Où l'on en est
- **Étape 0 en cours.** Essai réel de la 0.9.1 fait et noté dans `ETAPES.md` : le moteur est bon, deux défauts téléphone couché.
- Dépôt rangé : cahier des charges, étapes et règles à la racine de `docs/` ; ancienne application gelée dans `app/`, commit `d71c0a8`.
- La publication est devenue manuelle. En ligne aujourd'hui : 0.9.1, signée avec la clé du propriétaire.
- Aucun code de la nouvelle application n'existe encore.

## Prochaine action
**Attendre la réponse de la personne sur la maquette**, dessinée le 24/12/2026, pas encore validée :
https://claude.ai/artifact/AR3ejspkzStMqnCndqyqqn (privée, visible par elle seule).
Elle montre les quatre écrans et leurs états, téléphone droit et couché, en 412 × 892 points (taille supposée du S25 Ultra, à confirmer à l'étape 1).
- Si elle demande des changements : corriger la maquette, la remontrer.
- Si elle écrit « validé » : noter la date dans `ETAPES.md`, reporter les choix ci-dessous dans le cahier des charges, ouvrir l'étape 1 et créer `temoin/`, avec la prise de vue, l'orientation corrigée, l'aperçu sans déformation et le fichier de diagnostic.

## En attente d'une réponse
La maquette, et cinq choix que le cahier des charges ne fixe pas. Ce que montre la maquette :
1. Pendant la prise, « Mes vidéos » et « Réglages » sont masqués aussi.
2. Après l'arrêt, on arrive sur « Mes vidéos ».
3. Fond sombre partout.
4. Avant la prise, la phrase d'état dit « Prêt : ordinateur joignable ».
5. Retirer une vidéo qui n'est pas encore à l'abri reste possible, après un avertissement.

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
