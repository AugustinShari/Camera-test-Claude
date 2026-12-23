# Étapes, essais et validations

Une étape s'ouvre quand la précédente porte « validé ». Un essai raté se corrige avant tout ajout.

## V1

### Étape 0 : savoir d'où l'on part *(en cours)*
Aucun code. Trois choses : l'essai ci-dessous avec la 0.9.1, les cinq décisions, puis la maquette des écrans à valider.

**Essai de la 0.9.1, environ 30 minutes.** Ne rien corriger, seulement noter. Ne pas créer de code d'arrêt pour cet essai.
Noter d'abord : marque et modèle du téléphone, version d'Android, système de l'ordinateur, modèle du NAS.

| N° | À faire | À noter |
|---|---|---|
| 1 | Filmer 1 minute téléphone droit, puis 1 minute téléphone couché. Relire. | Sens de l'image ? Son calé ? |
| 2 | Relier l'ordinateur par le QR code, chez soi. Filmer 2 minutes et forcer l'extinction du téléphone à 1 minute. | La vidéo s'ouvre-t-elle sur l'ordinateur ? Combien de secondes manquent ? |
| 3 | Filmer 3 minutes, dont 1 minute en mode avion au milieu. | Tout arrive sans rien toucher ? |
| 4 | Filmer 3 minutes, écran éteint. | La vidéo va-t-elle au bout ? |
| 5 | Téléphone verrouillé, lancer 5 fois avec la tuile « Filmer ». | Combien de réussites ? En combien de secondes ? |
| 6 | — | Trois lignes : ce qui a le plus gêné |

Si presque tout réussit et que seuls les écrans gênent, on peut garder le code actuel et refaire seulement les écrans, avec les mêmes règles. C'est à décider ici.

### Étape 1 : « Je filme et je relis »
Un écran, un bouton, tout reste sur le téléphone. *(F1, F2, F4)*
**Essai :** filmer 3 minutes téléphone droit, puis 3 minutes couché, en éteignant l'écran au milieu. Relire.
**Validé si :** image dans le bon sens, son calé, jusqu'au bout, à chaque fois.

### Étape 2 : « La vidéo arrive ailleurs pendant que je filme », à la maison
QR code, envoi pendant la prise, une seule vidéo sur l'ordinateur. *(F5, F6, F9, S1, S2, S3)*
**Essai :** relier, filmer 1 minute, forcer l'extinction du téléphone sans arrêter la prise.
**Validé si :** la vidéo reçue s'ouvre et il manque moins de 10 secondes.

### Étape 3 : « Une coupure ne perd rien »
*(F7, F10)*
**Essai :** filmer 3 minutes avec 1 minute de mode avion au milieu, arrêter, redémarrer le téléphone.
**Validé si :** une seule vidéo complète arrive sans rien toucher, et « à l'abri » ne s'affiche qu'à ce moment.

### Étape 4 : « Ça marche dans la rue »
Tailscale guidé, copie légère d'abord. *(F8)*
**Préparation :** le compte Tailscale, une seule fois. **Essai :** Wi-Fi coupé, filmer 1 minute en 4G ou 5G.
**Validé si :** la copie légère est arrivée pendant la prise (heure notée par l'ordinateur), et la haute qualité au retour en Wi-Fi.

### Étape 5 : « Je filme en un geste, téléphone verrouillé »
*(F3, S5)*
**Essai :** verrouiller, lancer 5 fois en comptant à voix haute.
**Validé si :** 5 départs sur 5, en moins de 3 secondes. Un bouton du téléphone n'est proposé que s'il filme vraiment.

### Étape 6 : « Je retrouve mes vidéos, et un proche y arrive seul »
Mes vidéos, premier lancement en quatre pages. *(F10, F11)*
**Essai :** retirer une vidéo, vérifier que la galerie et la copie de l'ordinateur sont intactes. Puis donner le téléphone à un proche, sans l'aider.
**Validé si :** en moins de 10 minutes, il filme, relit et sait dire si sa vidéo est à l'abri.

### Fin de la V1
Une semaine d'usage normal, avec un carnet des gênes. Ensuite : nom définitif, clé de signature actuelle, accord manuel, publication *(S4)*.

## Tableau des validations

| Étape | Version essayée | Téléphone et Android | Date | Résultat | « Validé » |
|---|---|---|---|---|---|
| 0 | | | | | |
| 1 | | | | | |
| 2 | | | | | |
| 3 | | | | | |
| 4 | | | | | |
| 5 | | | | | |
| 6 | | | | | |

## Liste d'attente

**V2, dans cet ordre conseillé, une étape validée à la fois**
1. Code d'arrêt, modifiable seulement avec l'empreinte digitale lue par le téléphone, avec une sortie en cas d'oubli.
2. Récepteur Témoin installé sur le NAS, si le modèle l'accepte ; sinon envoi vers le NAS comme aujourd'hui, signalé « copie effaçable ».
3. Remplacement du serveur du logiciel d'ordinateur par un composant éprouvé.
4. Alerte aux proches par SMS, avec la position.
5. Zoom, lampe, mise au point au doigt.
6. Deux caméras à la fois, en deux fichiers.
7. Google Drive, avec chiffrement obligatoire et clé de secours que l'application fait relire.

**V3, à décider après plusieurs mois d'usage**
Direct vers une plateforme, commande vocale, horodatage certifié et rapport de preuve, C2PA, mode Pro, micros externes, S3, iPhone (demande un Mac et un compte Apple payant).

**Seulement après des essais avec des personnes concernées**
Faux arrêt par code de contrainte : le point vert d'Android peut le trahir, et la ruse découverte peut mettre en danger.
