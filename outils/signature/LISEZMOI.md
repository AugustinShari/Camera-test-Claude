# Signer l'application

Android n'installe une mise à jour que si elle est signée par la même clé que l'application déjà en place. Celui qui a cette clé peut donc
remplacer Témoin sur tous les téléphones. Jusqu'à la version 0.9.0, c'était une clé de test, visible dans ce dépôt. Désormais c'est une clé
privée, que **vous seul** possédez.

## Créer la clé (une seule fois, sur votre ordinateur)

1. Sur la page de [`creer-la-cle.html`](creer-la-cle.html), cliquez sur « Download raw file », puis ouvrez le fichier téléchargé avec Chrome,
   Edge ou Firefox. La page fonctionne sans Internet et ne peut rien envoyer.
2. Suivez ses quatre étapes : créer la clé, enregistrer une copie de secours et la vérifier, coller la clé dans GitHub, inscrire l'empreinte.
3. Plus rien à faire : la clé servira à la prochaine publication demandée.

La clé est un secret de l'**environnement `publication`**, limité à la branche `main` (*Settings › Environments*), et non un secret de tout le
dépôt : une autre branche ne peut ni l'utiliser ni la lire. L'empreinte va dans `empreinte.txt`, à côté de ce fichier : plus aucune autre clé
n'est alors acceptée. Les majuscules et les deux-points n'ont pas d'importance.

Une version n'est signée et publiée que si on le demande : *Actions › Version à installer › Run workflow*, en donnant les
40 caractères du commit accepté, et en cochant « definitif » pour la version définitive. Un simple changement du code ne publie rien.
Tant que le secret n'existe pas, la publication s'arrête et le dit.

| Si… | Alors |
|---|---|
| vous n'avez plus la copie de secours, mais le secret est toujours dans GitHub | Les mises à jour continuent. **Ne créez pas d'autre clé.** Ne supprimez ni le secret ni l'environnement : GitHub ne permet pas de relire un secret. |
| la copie de secours **et** le secret sont perdus | Il faut une nouvelle clé, et chaque téléphone doit désinstaller Témoin puis le réinstaller. D'abord, attendre que toutes ses vidéos soient envoyées. |
| la clé est volée | Même procédure. Prévenez aussi les utilisateurs : le voleur peut fabriquer de fausses mises à jour. |
| la clé est mal copiée, ou ce n'est pas la bonne | La compilation s'arrête et le dit. Rien n'est publié. |

Changer de clé après une perte ou un vol : supprimez `empreinte.txt`, créez la nouvelle clé, puis demandez à changer la tâche
« Version à installer » : elle refuse toute autre clé que celle de la 0.9.1 en ligne.

`ordinateur-en-ligne.txt` donne la somme SHA-256 du logiciel Windows accepté et déposé sur la page « Version d'essai ». La tâche « Version à
installer » ne le reprend que s'il est exactement celui-là. **À mettre à jour après chaque publication où « ordinateur » était coché**, d'après le
`SHA256SUMS` écrit par la tâche.

Le compte GitHub vaut autant que la clé : activez la double authentification.

**À faire une fois, indispensable :** dans *Settings › Environments › publication*, cochez « Required reviewers », ajoutez-vous, puis décochez
« Allow administrators to bypass ». Sans cela, toute personne ou tout outil autorisé à écrire dans le dépôt peut faire signer ce qu'il veut avec
votre clé (relecture du 28/12/2026). Avec cela, rien n'est signé sans votre clic sur GitHub.

## Comment les téléphones déjà équipés changent de clé

`signer.sh` ajoute à l'APK une « lignée » (signature Android v3) : l'ancienne clé y déclare que la nouvelle prend la suite. La mise à jour
s'installe par-dessus et garde les vidéos et les réglages. L'ancienne clé perd ensuite tous ses droits.

- `--rotation-min-sdk-version 30` : sans lui, Android 11 et 12 resteraient fidèles à l'ancienne clé.
- `rollback=false` : une fausse mise à jour signée avec l'ancienne clé est refusée.
- Aucune autorisation propre à l'app ne doit être déclarée dans le manifeste : Android refuserait la mise à jour
  (`INSTALL_FAILED_DUPLICATE_PERMISSION`, trouvé en essayant avec la vraie 0.9.0).

Un téléphone resté en 0.9.0 accepte encore une fausse mise à jour. Il est protégé dès qu'il a installé la version à clé privée.

## Vérifier ce que l'on installe

```
apksigner verify --print-certs temoin-….apk                                       # doit afficher l'empreinte de empreinte.txt
sha256sum -c SHA256SUMS                                                            # fichiers intacts
gh attestation verify temoin-….apk -R AugustinShari/Camera-test-Claude             # compilés par GitHub à partir de ce code
```

## Essai

`outils/banc/mise_a_jour.py 0.9.0.apk 0.9.1.apk`, lancé à la main (tâche « Essai sur un vrai Android », case `pardessus`) et avant toute version
définitive, sur Android 11, 13, 16 et 17 : part de la vraie 0.9.0, puis de la 0.9.1, installe la nouvelle version avec une clé privée d'essai, contrôle que rien n'est effacé, puis tente sept fausses installations. Toutes sont refusées.
La version en ligne, signée avec la vraie clé, est ensuite installée de la même façon par-dessus la 0.9.0.
