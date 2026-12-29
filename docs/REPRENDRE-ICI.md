# Reprendre ici

Mis à jour le 29/12/2026. À lire en premier. À corriger après chaque morceau de travail terminé. Doit rester court : l'histoire va dans `HISTORIQUE.md`.

## Quoi lire, et rien de plus
1. Ce fichier.
2. Pour lire l'essai de la personne : `LIRE-UN-DIAGNOSTIC.md`.
3. Pour toucher au code : `CARTE-DU-CODE.md` (où est quoi, règles à ne pas défaire, commandes), puis seulement les fichiers désignés.
4. Selon le besoin : une étape dans `ETAPES.md`, une décision (D1 à D23) ou une menace (S1 à S6) dans `CAHIER-DES-CHARGES.md`, un échange avec l'ordinateur dans `ECHANGE.md`, un piège dans `REPRISE.md`. Chercher par `grep`, ne pas tout relire.

## Où l'on en est
- Étapes 0, 1, 2, 3, 3 bis, 4 et **5 validées** (la 5 le 29/12/2026, sur un seul départ verrouillé prouvé : voir `ETAPES.md`). **Étape 6 en cours : « Mon code protège l'arrêt »** (F12, S6).
- En ligne depuis le 29/12/2026, 13:23 UTC : « étape 6, essai 1 » (`versionCode` 10), compilée depuis `fc7017f`, et ordinateur Windows 1.5.1, inchangé. Version, clé et attestation relues sur le fichier déposé. https://github.com/AugustinShari/Camera-test-Claude/releases/tag/version-essai
- Essai réel n° 1 de l'étape 6, le 29/12/2026 : bon, deux changements demandés (voir `ETAPES.md`). **« étape 6, essai 2 »** (`versionCode` 11) les contient : empreinte demandée d'abord (D23), vibration pour toute prise (D22).
- Pièges appris par les relectures de sécurité : fin de `REPRISE.md`.

## Prochaine action
1. « étape 6, essai 2 » : essai long (`abd9f58`) et essai complet (`888d577`, même application) bons sur Android 11 et 17, sauf la caméra avant virtuelle figée une fois (défaut connu) et des erreurs de l'outil d'essai, corrigées. **Réponse de la personne le 29/12/2026 : « Intégrer sans publier ».** Intégrée à `main`, pas en ligne. Ne publier (voir plus bas, sans `ordinateur`) qu'après un nouvel accord.
2. Son essai n° 2 (`ETAPES.md`), puis son diagnostic. L'étape n'est finie que lorsqu'elle écrit « validé ».

Demandé aussi, sans urgence : pourcentages de batterie de Tailscale et de « Témoin essai » ; avis sur la netteté de la copie légère en HD.

## Économiser le quota (demande de la personne, 28/12/2026)
- Elle passe l'effort à « Élevé ». Le pourcentage restant n'est pas visible d'ici.
- Vibration : aucun agent. Étape 6 : une seule relecture, par deux agents (réponses du 29/12/2026).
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
Quand elle le voudra : son accord pour mettre en ligne « étape 6, essai 2 ». En attendant, son téléphone garde « étape 6, essai 1 ».

## Travail non terminé
Aucun dans le code.

## Message pour ouvrir une nouvelle session
```
Lis CLAUDE.md puis docs/REPRENDRE-ICI.md, et seulement les documents qu'il indique. Voici mon essai de l'étape 6 :
```
