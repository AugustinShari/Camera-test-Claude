# Signer l'application

Android n'installe une mise à jour que si elle est signée par la même clé que l'application déjà en place. Celui qui a cette clé peut donc
remplacer Témoin sur tous les téléphones. Jusqu'à la version 0.9.0, c'était une clé de test, visible dans ce dépôt. Désormais c'est une clé
privée, que **vous seul** possédez.

## Créer la clé (une seule fois, sur votre ordinateur)

1. Ouvrez `creer-la-cle.html` avec Chrome, Edge ou Firefox. La page fonctionne sans Internet et ne peut rien envoyer.
2. Créez la clé, puis enregistrez la copie de secours dans un gestionnaire de mots de passe ou sur une clé USB.
3. Collez la clé dans le secret `CLE_SIGNATURE` du dépôt (*Settings › Secrets and variables › Actions*).
4. *Actions › Compilation › Run workflow* : l'application signée arrive sur la page de téléchargement.
5. Recopiez l'empreinte, qui n'est pas secrète, dans `empreinte.txt` à côté de ce fichier : plus aucune autre clé ne sera acceptée.

Tant que le secret n'existe pas, la compilation réussit mais **ne publie rien**.

| Si… | Alors |
|---|---|
| la clé est perdue | Témoin ne peut plus être mis à jour. Il faudrait le désinstaller, donc perdre ce qui est encore sur le téléphone. |
| la clé est volée | Le voleur peut fabriquer de fausses mises à jour. Prévenez les utilisateurs, retirez le secret, publiez avec une nouvelle clé. |
| la clé est mal copiée | La compilation s'arrête et le dit. Rien n'est publié. |

Le compte GitHub vaut autant que la clé : activez la double authentification. Pour approuver chaque signature d'un clic, ajoutez-vous
comme « Required reviewer » dans *Settings › Environments › publication*.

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

`outils/banc/mise_a_jour.py ANCIENNE.apk`, lancé à chaque modification sur Android 11, 13 et 16 : part de la vraie 0.9.0, installe la
nouvelle version avec une clé privée d'essai, contrôle que rien n'est effacé, puis tente sept fausses installations. Toutes sont refusées.
