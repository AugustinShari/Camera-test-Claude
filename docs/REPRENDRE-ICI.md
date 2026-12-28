# Reprendre ici

Mis à jour le 28/12/2026. À lire en premier. À corriger après chaque morceau de travail terminé. Doit rester court : l'histoire va dans `HISTORIQUE.md`.

## Quoi lire, et rien de plus
1. Ce fichier.
2. Pour lire l'essai de la personne : `LIRE-UN-DIAGNOSTIC.md`.
3. Pour toucher au code : `CARTE-DU-CODE.md` (où est quoi, règles à ne pas défaire, commandes), puis seulement les fichiers désignés.
4. Selon le besoin : une étape dans `ETAPES.md`, une décision (D1 à D21) ou une menace (S1 à S6) dans `CAHIER-DES-CHARGES.md`, un échange avec l'ordinateur dans `ECHANGE.md`, un piège dans `REPRISE.md`. Chercher par `grep`, ne pas tout relire.

## Où l'on en est
- Étapes 0, 1, 2, 3, 3 bis et 4 **validées**. **Étape 5 en cours : « Je filme en un geste, téléphone verrouillé ».**
- En ligne depuis le 28/12/2026, 22:17 UTC : « étape 5, essai 1 » (`versionCode` 9) et ordinateur Windows 1.5.1, compilés depuis `396df8f`. https://github.com/AugustinShari/Camera-test-Claude/releases/tag/version-essai
- Quatre relectures de sécurité par cinq agents (28/12/2026) : tout est corrigé, sauf les limites écrites dans le cahier (partie 7 et D20). Pièges appris : fin de `REPRISE.md`.
- Essais sur Android 11 et 17 virtuels et sur un vrai Windows : bons, sauf la caméra avant virtuelle (défaut connu, plus bas). **Rien de l'étape 5 n'a encore été essayé sur un vrai téléphone.**

## Prochaine action
La personne essaie la version le 29/12/2026. Attendre son récit et son **fichier de diagnostic**, le lire avant toute correction, citer la ligne qui explique le défaut.
- **Bon et « validé » écrit :** noter le résultat dans `ETAPES.md`, mettre `DIAGRAMMES.md` à jour, ouvrir l'étape 6 (« Mon code protège l'arrêt », F12 et S6).
- **Raté :** corriger avec un essai qui échoue d'abord, puis « étape 5, essai 2 » (`versionCode` 10), et redemander l'accord.
- **La touche latérale demande le code ou ne propose pas « Filmer » :** retirer ce bouton de l'écran « Bouton rapide » (il n'est proposé que s'il filme vraiment), garder le volet rapide.

Ce que seul le Galaxy dira : moins de 3 s ; touche latérale sans déverrouiller ; « Filmer » dans la liste de cette touche ; nom du réglage « Toujours prêt » ; 30 s de caméra avant, écran éteint au milieu.
Demandé aussi, sans urgence : pourcentages de batterie de Tailscale et de « Témoin essai » ; avis sur la netteté de la copie légère en HD.

## Économiser le quota (demande de la personne, 28/12/2026)
- Elle passe l'effort à « Élevé ». Le pourcentage restant n'est pas visible d'ici.
- **Pas d'agents ni de relecture à plusieurs sans son accord** : cinq agents ont consommé 20 % du quota. Ne jamais relancer un agent qui a rendu son compte rendu ; enregistrer chaque compte rendu dès qu'il arrive.
- Laisser GitHub faire les essais longs : ils ne coûtent rien. Attendre leur fin par une commande en arrière-plan, sans surveiller.
- Ne jamais afficher un journal entier : `outils/reprise/` ne montre que ce qui a raté.
- Une question courte appelle une réponse courte. Dire où l'on en est quand un travail dure.

## Publier (seulement après son accord, à chaque fois)
1. `git rev-parse HEAD` = la version acceptée, essais bons sur ce même code. `versionCode` et `versionName` augmentés (`temoin/app/build.gradle.kts`).
2. Tâche « Version d'essai à installer » (`essai-telephone.yml`) : `accord` = les 40 caractères du commit, `ordinateur` coché seulement si le logiciel Windows change.
3. **Elle s'arrête à « waiting »** : la personne valide elle-même sur la page de la tâche (« Review deployments », « publication », « Approve and deploy »). Ne jamais valider à sa place.
4. Vérifier la page et les attestations. Si `ordinateur` était coché : inscrire la somme de l'installateur dans `outils/signature/ordinateur-en-ligne.txt`, pousser.

## Défauts connus, à ne pas rechercher de nouveau
- **Caméra avant figée sur Android 17 virtuel**, environ une fois sur trois : la caméra virtuelle s'arrête 1 à 2 s après le départ, avec l'ancien code comme avec le nouveau. Témoin la voit en 9 s et la relance. Donne deux lignes ratées, « avant : … s » et « avant : son de … ».
- Départ rapide plus lent que 3 s sur Android 17 virtuel, sans carte graphique : ne se juge que sur le Galaxy.
- Après un redémarrage, rien ne part avant le premier déverrouillage. « Forcer l'arrêt » bloque les avis jusqu'à l'ouverture suivante.
- Les téléphones virtuels acceptent trois images de caméra à la fois, le S25 Ultra non : jamais plus de deux.

## En attente d'une réponse
Essai réel n° 1 de l'étape 5 : fichier de diagnostic et récit de la personne.

## Travail non terminé
Aucun. Tout est enregistré et poussé.

## Message pour ouvrir une nouvelle session
```
Lis CLAUDE.md puis docs/REPRENDRE-ICI.md, et seulement les documents qu'il indique. Voici mon essai de l'étape 5 :
```
