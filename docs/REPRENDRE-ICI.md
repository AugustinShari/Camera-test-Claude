# Reprendre ici

Mis à jour le 30/12/2026. À lire en premier. À corriger après chaque morceau de travail terminé. Doit rester court : l'histoire va dans `HISTORIQUE.md`.

## Quoi lire, et rien de plus
1. Ce fichier.
2. Pour lire l'essai de la personne : `LIRE-UN-DIAGNOSTIC.md`.
3. Pour toucher au code : `CARTE-DU-CODE.md` (où est quoi, règles à ne pas défaire, commandes), puis seulement les fichiers désignés.
4. Selon le besoin : une étape dans `ETAPES.md`, une décision (D1 à D24) ou une menace (S1 à S6) dans `CAHIER-DES-CHARGES.md`, un échange avec l'ordinateur dans `ECHANGE.md`, un piège dans `REPRISE.md`. Chercher par `grep`, ne pas tout relire.

## Où l'on en est
- Étapes 0, 1, 2, 3, 3 bis, 4 et **5 validées** (la 5 le 29/12/2026, sur un seul départ verrouillé prouvé : voir `ETAPES.md`). **Deux étapes attendent la personne**, à sa demande : la 6, « Mon code protège l'arrêt » (F12, S6), dont l'essai n° 2 reste à faire, et la **7, « Je retrouve mes vidéos, et un proche y arrive seul »** (F10, F11, D24), en cours d'écriture.
- En ligne depuis le 29/12/2026, 23:16 UTC : « étape 6, essai 2 » (`versionCode` 11), compilée depuis `8e2badb`, et ordinateur Windows 1.5.1, inchangé. Version, clé et attestation relues sur le fichier déposé. https://github.com/AugustinShari/Camera-test-Claude/releases/tag/version-essai
- Essai réel n° 1 de l'étape 6, le 29/12/2026 : bon, deux changements demandés (voir `ETAPES.md`). **« étape 6, essai 2 »** (`versionCode` 11) les contient : empreinte demandée d'abord (D23), vibration pour toute prise (D22).
- Pièges appris par les relectures de sécurité : fin de `REPRISE.md`.

## Prochaine action
1. Son essai n° 2 de l'étape 6 sur « étape 6, essai 2 » (`ETAPES.md`), puis son diagnostic.
2. **« étape 7, essai 1 »** (`versionCode` 12), branche `claude/gallant-rubin-d7cyf7` : écrite, relue par deux agents (29/12/2026), défauts sérieux corrigés, le reste en liste d'attente (13 à 15). Essai long (`d16878f`, 29/12/2026) : 397 contrôles bons, un raté, dû au bouton rapide : posé dans le volet d'Android 17, `QuickTile` ne répondait pas au volet quand rien n'avait changé, et le volet gardait Témoin ouvert, sans rien faire. Défaut de l'étape 5, corrigé (`93fd17e`) et confirmé le 30/12/2026 : essai court complet bon sur Android 11 et 17, aucun raté. Accord demandé le 30/12/2026 pour intégrer à `main` et publier : **pas encore donné.**
3. L'essai de l'étape 7 (`ETAPES.md`), avec son diagnostic. Une étape n'est finie que lorsqu'elle écrit « validé ».

Demandé aussi, sans urgence : pourcentages de batterie de Tailscale et de « Témoin essai » ; avis sur la netteté de la copie légère en HD.

## Économiser le quota (demande de la personne, 28/12/2026)
- Elle passe l'effort à « Élevé ». Le pourcentage restant n'est pas visible d'ici.
- Étape 7 : trois agents au plus (29/12/2026).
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
- **Copie légère trouée sur Android 17 virtuel** (vu le 29/12/2026, `c6f440f`) : l'encodeur virtuel saute des secondes ; Témoin envoie la haute qualité de ces seuls passages (voulu, `ECHANGE.md`) et l'ordinateur dit « incomplète » jusqu'au Wi-Fi. L'outil d'essai l'accepte si les morceaux envoyés sont bien ceux qui manquaient.
- Départ rapide plus lent que 3 s sur Android 17 virtuel, sans carte graphique : ne se juge que sur le Galaxy.
- Après un redémarrage, rien ne part avant le premier déverrouillage. « Forcer l'arrêt » bloque les avis jusqu'à l'ouverture suivante.
- Les téléphones virtuels acceptent trois images de caméra à la fois, le S25 Ultra non : jamais plus de deux.

## En attente d'une réponse
Son accord pour intégrer et publier « étape 7, essai 1 », qui contient aussi l'étape 6. Son essai n° 2 de l'étape 6, quand elle le voudra.

## Travail non terminé
Étape 7, voir le point 2.

## Message pour ouvrir une nouvelle session
```
Lis CLAUDE.md puis docs/REPRENDRE-ICI.md, et seulement les documents qu'il indique. Voici mon essai :
```
