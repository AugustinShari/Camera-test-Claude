# Reprendre ici

Mis à jour le 01/01/2027. À lire en premier. À corriger après chaque morceau de travail terminé. Doit rester court : l'histoire va dans `HISTORIQUE.md`.

## Quoi lire, et rien de plus
1. Ce fichier.
2. Pour lire l'essai de la personne : `LIRE-UN-DIAGNOSTIC.md`.
3. Pour toucher au code : `CARTE-DU-CODE.md` (où est quoi, règles à ne pas défaire, commandes), puis seulement les fichiers désignés.
4. Selon le besoin : une étape dans `ETAPES.md`, une décision (D1 à D25) ou une menace (S1 à S6) dans `CAHIER-DES-CHARGES.md`, un échange avec l'ordinateur dans `ECHANGE.md`, un piège dans `REPRISE.md`. Chercher par `grep`, ne pas tout relire.

## Où l'on en est
- Étapes 0, 1, 2, 3, 3 bis, 4 et **5 validées**. **Les 6 et 7 sont essayées sur son téléphone, sans « validé »** : bonnes, deux corrections demandées le 01/01/2027 (voir `ETAPES.md`).
- En ligne depuis le 30/12/2026 : « étape 7, essai 1 » (`versionCode` 12), compilée depuis `f757a02`, et ordinateur Windows 1.5.1, inchangé. https://github.com/AugustinShari/Camera-test-Claude/releases/tag/version-essai
- **Écrite, pas encore publiée : « étape 7, essai 2 »** (`versionCode` 13). Supprimer : code d'arrêt à la place du code du téléphone (D25), et lecteur bloqué réparé. Vibration : deux fois quand la vidéo ne part pas (D22). Relue par trois agents : aucun contournement ; une fausse alerte de vibration corrigée. Aussi : « 1 min 12 s déjà à l'abri », alertes rouges à toucher avant la prise.
- Essais : Android imité 320, essais simples 55, aucun raté. Téléphones virtuels, essai long sur `861f61c` : tout bon. Une partie refaite : sur Android 17, le toucher qui suivait la question du micro n'était pas arrivé à Témoin ; l'essai attend désormais que la question soit partie.
- Pièges appris par les relectures de sécurité : fin de `REPRISE.md`.

## Prochaine action
1. Obtenir l'accord de publier « étape 7, essai 2 » : intégrer la demande de fusion n° 4, attendre les essais de `main`, puis lancer la publication.
2. Son essai n° 2 (`ETAPES.md`, étape 7), puis « validé » pour la 6 et pour la 7, chacune séparément.
3. « Fin de la V1 », commencée à sa demande : tout est dans `FIN-DE-LA-V1.md` (ce qui change, ce qui casse, plan, décisions à prendre).

Demandé aussi, sans urgence : pourcentages de batterie de Tailscale et de « Témoin essai » ; avis sur la netteté de la copie légère en HD.

## Économiser le quota (demande de la personne, 28/12/2026)
- Elle passe l'effort à « Élevé ». Le pourcentage restant n'est pas visible d'ici.
- Agents permis le 01/01/2027 pour ce travail ; rester peu nombreux (moins de dix, dire pourquoi). Avant : cinq agents ont consommé 20 % du quota. Ne jamais relancer un agent qui a rendu son compte rendu ; enregistrer chaque compte rendu dès qu'il arrive.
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
Aucune : points 13 à 15 et anciennes vidéos décidés le 01/01/2027.

## Travail non terminé
Aucun dans le code.

## Message pour ouvrir une nouvelle session
```
Lis CLAUDE.md puis docs/REPRENDRE-ICI.md, et seulement les documents qu'il indique. Voici mon essai :
```
