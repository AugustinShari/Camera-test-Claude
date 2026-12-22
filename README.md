# Témoin

Filmer en une seconde, et mettre la vidéo à l'abri **pendant** qu'on filme. Même si le téléphone est pris, cassé
ou éteint, ce qui a été filmé est déjà ailleurs : sur votre ordinateur, votre NAS ou votre cloud.

Application libre et gratuite (MPL-2.0), dans l'esprit de [Haven](https://guardianproject.github.io/haven/) :
pas de compte, pas de publicité, pas de mouchard, aucun service payant.

> **Version de test.** Tout est vérifié par des tests automatiques, sur des téléphones Android virtuels et sur un réseau simulé,
> mais cette version n'a pas encore été essayée sur de vrais appareils. Ne vous y fiez pas pour un usage vital.

## Installer

Tout se trouve sur la page [Dernière version de test](https://github.com/AugustinShari/Camera-test-Claude/releases/tag/derniere-version) :

| Appareil | Fichier |
|---|---|
| Téléphone Android 11 ou plus récent | `temoin-….apk` |
| Ordinateur Windows | `Temoin-ordinateur-Windows.msi` |
| Mac (puce Apple) | `Temoin-ordinateur-macOS.dmg` |
| Ordinateur Linux (Debian, Ubuntu) | `Temoin-ordinateur-Linux.deb` |

Ces fichiers ne sont pas signés (les certificats sont payants) : le téléphone et l'ordinateur demandent une confirmation à l'installation.

## Relier le téléphone à l'ordinateur

1. Ouvrez Témoin sur l'ordinateur : un QR code s'affiche.
2. Sur le téléphone : **Assistant › Mon ordinateur › Scanner le QR code**. C'est tout, aucune adresse à taper.

**Pour que cela marche aussi dehors** (4G, autre Wi-Fi), installez [Tailscale](https://tailscale.com/download), gratuit, sur l'ordinateur
et sur le téléphone, avec le même compte. Témoin vous guide des deux côtés, puis le QR code se met à jour tout seul : scannez-le une
nouvelle fois. Rien à ouvrir sur votre box. Tailscale peut être remplacé par un serveur [Headscale](https://headscale.net) à vous.

L'ordinateur doit être allumé et hors veille. Sinon, les vidéos attendent sur le téléphone et partent toutes seules plus tard.

## Une seule vidéo par enregistrement

Le téléphone envoie de petits morceaux pendant la prise. L'ordinateur les recolle **tout seul** en un seul fichier, sans perte de qualité,
dans le dossier `Videos` et dans l'onglet « Mes enregistrements » :

- Une version légère part en priorité ; la haute qualité la remplace dès qu'elle est arrivée en entier.
- Si le téléphone est détruit, tout ce qui est arrivé est assemblé quand même. La vidéo principale est celle des deux versions qui montre
  le plus de la prise ; l'autre est rangée à côté si elle montre autre chose.
- Les morceaux que rien n'annonçait et qui arrivent après la fin de la prise ne sont jamais mélangés à la vidéo : ils vont dans un fichier « suite non verifiee ».
- « Complète » n'est affiché que si chaque morceau est arrivé et vérifié. Sinon, le logiciel dit ce qui manque.
- Vidéos chiffrées : elles s'assemblent après la saisie de votre clé de secours, qui n'est jamais enregistrée sur l'ordinateur.

Passer de la caméra arrière à la caméra avant en cours de prise donne une deuxième partie, car l'image change de sens.

Sur un ordinateur sans écran : `Temoin --sans-fenetre --code` affiche le code à coller dans l'application.

## Ce qui est protégé, et ce qui ne l'est pas

| Situation | Ce qui se passe |
|---|---|
| Téléphone volé, saisi ou détruit | Ce qui est arrivé ne peut plus être lu, modifié ni effacé depuis le téléphone, même avec le mot de passe. Un faux envoi est refusé ou rangé à part. |
| Quelqu'un écoute le réseau | Tout est chiffré (HTTPS, et Tailscale en plus). L'application n'envoie rien à un serveur dont elle ne reconnaît pas le certificat. |
| Appareil pirate sur le Wi-Fi de l'ordinateur | Il ne peut rien lire. S'il inonde l'ordinateur de connexions, l'envoi ralentit un peu mais continue. |
| On vous force à arrêter | Un code de contrainte fait croire à l'arrêt ; l'enregistrement et l'envoi continuent. Voir plus bas. |
| Changer le code d'arrêt, les destinations ou la clé | Demande l'empreinte digitale, lue par le téléphone lui-même. |
| **Ordinateur** volé ou piraté | **Non protégé**, sauf si vous activez le chiffrement dans l'application. |
| Téléphone saisi **pendant** la prise | Ce qui est envoyé après la saisie peut être faux. Le journal de l'ordinateur donne l'heure d'arrivée de chaque morceau. |

**Le faux arrêt, en pratique.** Pendant la prise, un appui long sur le bouton rouge demande un code. Votre *code d'arrêt* arrête vraiment.
Votre *code de contrainte* affiche l'écran d'une app à l'arrêt alors que la prise continue ; l'historique la montre comme terminée. Si on vous
oblige à la retirer du téléphone, entrez ce même code : l'écran fait semblant, rien n'est effacé. Pour arrêter ensuite, refaites un appui long sur le bouton et entrez votre code d'arrêt. Limite d'Android, qu'aucune application ne peut lever : le **point
vert** de la caméra, en haut de l'écran, et la notification permanente restent visibles. Quelqu'un qui les connaît peut comprendre.

**Ce que ces protections ne font pas.** Celui qui tient votre téléphone déverrouillé et connaît le mot de passe de l'ordinateur peut y envoyer
un faux enregistrement entier, ou remplir le disque (500 Mo restent toujours libres). Il ne peut pas toucher à ce qui est déjà arrivé, et le
journal de l'ordinateur montre l'heure de chaque arrivée. La clé qui signe l'application est pour l'instant publique : n'installez que les
fichiers venant de la page ci-dessus.

Chaque morceau porte une empreinte SHA-256 enchaînée à la précédente, et l'ensemble est daté par une autorité d'horodatage (RFC 3161).
L'onglet « Vérifier et déchiffrer » produit un rapport lisible par un tiers.

## Essais du pair à pair

- **Réseau** : un téléphone en 4G et un ordinateur derrière une box, simulés, avec le vrai Tailscale et le vrai code d'envoi : coupures,
  changement de réseau, 4G faible, téléphone détruit, et sept familles d'attaques.
- **Android** : à chaque modification, l'application est installée sur un Android 11 et un Android 16 virtuels, reliée au vrai logiciel
  d'ordinateur, et filme pendant des coupures. On vérifie que la vidéo reçue contient toutes les images filmées et se lit d'un bout à l'autre.

Résultats et limites dans [`outils/banc`](outils/banc/LISEZMOI.md).

## Utiliser un NAS ou un cloud

**NAS** (Synology, QNAP, TerraMaster, Nextcloud…) : activez WebDAV en HTTPS, créez un compte réservé à l'application avec le seul droit
d'écrire, puis **Assistant › Mon NAS** : l'application cherche le NAS sur le Wi-Fi et propose ses dossiers. **Cloud** : tout stockage compatible S3.

Chaque enregistrement arrive dans `Temoin/<date_heure>/` : la vidéo entière `<date_heure>.mp4`, les `morceaux/`, la `version-legere/`,
les empreintes (`manifest.json`) et l'horodatage (`manifest.tsr`). Les vidéos chiffrées finissent par `.age`
(format ouvert [age](https://age-encryption.org)).

## Compiler

```
# JDK 21 et SDK Android (plateforme 36)
./gradlew :app:assembleRelease                       # application : app/build/outputs/apk/release/app-release.apk
./gradlew :desktop:run                               # logiciel d'ordinateur
./gradlew testDebugUnitTest lintDebug :core:test :desktop:test
```

L'état du développement et la suite prévue sont dans [docs/AVANCEMENT.md](docs/AVANCEMENT.md).

## Licence

[MPL-2.0](LICENSE). Contributions sous DCO (`git commit -s`).
