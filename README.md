# Témoin

> **La 1.0 n'est pas encore publiée.** Cette page décrit la version 1.0, pas la 0.9.1 encore en ligne.

**J'appuie, ça filme, et la vidéo est déjà à l'abri ailleurs.** Témoin envoie la vidéo sur votre ordinateur Windows **pendant** que vous filmez.
Si le téléphone est pris, cassé ou éteint, ce qui est déjà « à l'abri » reste sur l'ordinateur.

Application libre et gratuite : aucun compte Témoin, aucun service payant, aucun mouchard.

## À savoir avant de s'y fier

- **L'ordinateur doit être allumé, hors veille, avec Témoin ouvert.** Sinon la vidéo attend sur le téléphone, et se perd avec lui.
- **Sans réseau, rien ne part.** Les dernières secondes, pas encore envoyées, sont perdues si le téléphone l'est.
- **Éteindre le téléphone ou forcer l'arrêt de Témoin arrête la vidéo.** Ouvrir l'appareil photo coupe l'image. Aucun code ne l'empêche.
- **Témoin ne cache pas qu'il filme.** Le point vert et la notification d'Android restent visibles.
- **Une vidéo encore sur un téléphone pris déverrouillé n'est pas protégée.** Désinstaller Témoin efface ses vidéos du téléphone.
- **L'ordinateur n'est pas protégé par Témoin.** Volé ou piraté, il montre vos vidéos. Activez le chiffrement du disque de Windows.
- **Témoin ne prouve pas que la scène est vraie**, et ne garantit aucune valeur devant un tribunal.
- **Personne d'extérieur au projet n'a vérifié le code.** Essayé sur un seul vrai téléphone : voir « Ce qui a été essayé ».

Toutes les limites connues, et comment signaler une faille : [SECURITY.md](SECURITY.md).

## Ce que fait Témoin

- **Filmer**, caméra arrière ou avant, choisie avant. La vidéo continue écran éteint. Pour arrêter, gardez le doigt appuyé.
- **Filmer en un geste**, même téléphone verrouillé, avec le bouton « Filmer » du volet rapide. Après un redémarrage, déverrouillez d'abord le téléphone une fois.
- **Envoyer pendant la vidéo.** L'écran dit combien est « déjà à l'abri », ou pourquoi rien ne part.
- **Rattraper tout seul.** Après une coupure, l'envoi reprend sans ouvrir Témoin. Après un redémarrage aussi, dès que le téléphone est déverrouillé.
- **Une seule vidéo par prise** sur l'ordinateur. Un double-clic suffit pour la lire.
- **Supprimer du téléphone sans toucher à l'ordinateur.** « Mes vidéos » dit si une autre copie existe. L'ordinateur garde la sienne.
- **Vous prévenir** si une vidéo est supprimée de l'ordinateur. Cet avis chiffré passe par Google, qui voit seulement qu'un message passe, et quand.

**Le code d'arrêt est facultatif** : Réglages, « Code d'arrêt ». Il faut une empreinte enregistrée sur le téléphone.

| Pour… | Avec un code d'arrêt | Sans code d'arrêt |
|---|---|---|
| arrêter une vidéo | votre empreinte, sinon ce code | un appui long suffit |
| supprimer une vidéo du téléphone, ou changer d'ordinateur | votre empreinte, sinon ce code | votre empreinte, sinon le code du téléphone |

Cinq mauvais codes, et il faut attendre. La vidéo continue pendant ce temps.
**Qui connaît le code de votre téléphone peut y ajouter son doigt**, et passer ainsi. Donnez un verrouillage à votre téléphone : sans lui et sans code d'arrêt, changer d'ordinateur ne demande aucune preuve.

## Installer

Il faut un téléphone Android 11 ou plus récent, et un ordinateur Windows. Tout est sur la [page de téléchargement](https://github.com/AugustinShari/Camera-test-Claude/releases/latest) :

| Appareil | Fichier |
|---|---|
| Téléphone | `temoin-1.0.apk` |
| Ordinateur | `Temoin-ordinateur-Windows.msi` |

- Le logiciel Windows n'est pas signé : Windows demande une confirmation. Si le pare-feu demande une autorisation, acceptez.
- L'application est signée. Pour contrôler vos fichiers : [vérifier ce que l'on installe](outils/signature/LISEZMOI.md#vérifier-ce-que-lon-installe) et [l'empreinte attendue](outils/signature/empreinte.txt).

**Vous avez la 0.9.1 ?** La 1.0 s'installe par-dessus, sans désinstaller.
- Vos anciennes vidéos restent dans la mémoire du téléphone, mais **vous ne les verrez plus et elles ne partiront plus**. Avant d'installer, vérifiez dans « Historique » qu'elles sont toutes « à l'abri ».
- Pour les effacer et reprendre leur place, avant d'ouvrir la 1.0 : Paramètres d'Android, Applications, Témoin, Stockage, puis « Effacer les données ». Plus tard, cela effacerait aussi les nouvelles.
- **Votre code d'arrêt n'est pas repris : recréez-le.** Il faut aussi relier l'ordinateur, et remettre le bouton « Filmer » et la touche latérale.

La 1.0 n'envoie que vers un ordinateur Windows : les autres destinations et protections de la 0.9.1 n'y sont plus.

## Commencer

1. Sur l'ordinateur, ouvrez Témoin, onglet « Relier un téléphone ». Un carré (QR code) s'affiche. Ne le montrez à personne : il contient un mot de passe.
2. Sur le téléphone, suivez les pages du premier lancement : autorisations, ordinateur, vidéo d'essai, bouton rapide.
3. Vérifiez que la vidéo d'essai est « Bien arrivée », puis ouvrez-la sur l'ordinateur : « Mes enregistrements », « Ouvrir le dossier des vidéos ».

Témoin ne s'ouvre pas tout seul au démarrage de Windows : **rouvrez-le chaque fois**. Fermer sa fenêtre n'arrête pas la réception. « Quitter », sur le point rouge près de l'horloge, l'arrête.

**Dehors, en 4G ou 5G**, il faut [Tailscale](https://tailscale.com/download) sur le téléphone et sur l'ordinateur, avec le même compte. C'est gratuit. Réglages, « Dehors, en 4G ou 5G », vous guide.
Au départ, seule une copie légère part dehors. La haute qualité attend le Wi-Fi. « Choisir ce qui part » permet de changer.

**Téléphone perdu ou volé ?** Attendez que la vidéo en cours soit arrivée. Puis, sur l'ordinateur : « Relier un téléphone », « Autres options », « Changer le mot de passe de réception ».
Ce téléphone ne pourra plus rien envoyer. Il ne pouvait déjà ni lire ni effacer ce qui est arrivé.

**Un défaut ?** Réglages, « Partager le diagnostic ». Ce fichier raconte ce que l'application a fait, sans image, ni son, ni lieu. Rien ne part sans vous, et un réglage permet de le couper.

## Ce qui a été essayé

- **En vrai, sur un seul téléphone** (Galaxy S25 Ultra, Android 17) **et un ordinateur Windows**, avec des versions d'essai : filmer écran éteint, téléphone verrouillé, coupure de réseau, redémarrage, 4G avec Tailscale, code d'arrêt, suppression.
- **Téléphone éteint de force chez soi, pendant une vidéo d'environ 20 secondes** : environ 1,4 seconde manquait sur l'ordinateur. Un seul essai.
- **Sur téléphones virtuels** : Android 11 et Android 17. Android 11 n'a jamais été essayé sur un vrai téléphone.
- **Pas essayé en vrai** : un autre modèle de téléphone, une vidéo de plus de 3 min 10 s environ, l'extinction forcée en 4G. En réseau mobile lent, rien ne prouve que la haute qualité suive.

Détail de chaque essai : [docs/ETAPES.md](docs/ETAPES.md).

## Compiler

Il faut le JDK 21 et le SDK Android (plateforme 36).

```
./gradlew :temoin:app:assembleRelease                # version d'essai
./gradlew -Pdefinitif :temoin:app:assembleRelease    # version définitive
./gradlew :desktop:run                               # logiciel d'ordinateur
./gradlew :core:test :temoin:contrat:test :temoin:envoi:test :desktop:test
./gradlew -Pcaptures :temoin:app:testDebugUnitTest   # écrans et sécurité, dans un Android imité
```

L'application que vous compilez est signée avec une clé de test publique : elle ne s'installe pas par-dessus la version publiée.

## En savoir plus

[Cahier des charges](docs/CAHIER-DES-CHARGES.md) · [Diagrammes](docs/DIAGRAMMES.md) · [Étapes et essais](docs/ETAPES.md) · [Échange entre le téléphone et l'ordinateur](docs/ECHANGE.md) · [Carte du code](docs/CARTE-DU-CODE.md)

Licence [MPL-2.0](LICENSE). Contributions sous DCO (`git commit -s`).
