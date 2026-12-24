# Témoin

Filmer en une seconde, et mettre la vidéo à l'abri **pendant** qu'on filme. Même si le téléphone est pris, cassé
ou éteint, ce qui a été filmé est déjà ailleurs : sur votre ordinateur, votre NAS ou votre cloud.

Application libre et gratuite (MPL-2.0), dans l'esprit de [Haven](https://guardianproject.github.io/haven/) :
pas de compte, pas de publicité, pas de mouchard, aucun service payant.

> **Version de test, en cours de refonte.** La 0.9.1 a réussi un premier essai sur un vrai téléphone (Galaxy S25 Ultra) et un ordinateur Windows : filmer, relier,
> rattraper une coupure. Défaut connu : téléphone couché, l'image est mal orientée. Ne vous y fiez pas pour un usage vital.
> La nouvelle version se construit par étapes : [cahier des charges](docs/CAHIER-DES-CHARGES.md), [étapes](docs/ETAPES.md), [diagrammes](docs/DIAGRAMMES.md).

## Installer

Tout se trouve sur la page [Dernière version de test](https://github.com/AugustinShari/Camera-test-Claude/releases/tag/derniere-version) :

| Appareil | Fichier |
|---|---|
| Téléphone Android 11 ou plus récent | `temoin-….apk` |
| Ordinateur Windows | `Temoin-ordinateur-Windows.msi` |
| Mac (puce Apple) | `Temoin-ordinateur-macOS.dmg` |
| Ordinateur Linux (Debian, Ubuntu) | `Temoin-ordinateur-Linux.deb` |

À partir de la version 0.9.1, l'application Android est signée avec une clé privée : Android refuse toute mise à jour qui ne vient pas d'elle. Si la page
n'affiche pas d'empreinte, la version proposée est encore signée avec l'ancienne clé de test, que tout le monde connaît. Pour la toute première
installation, comparez l'empreinte affichée sur la page avec celle de votre APK ([comment vérifier](outils/signature/LISEZMOI.md#vérifier-ce-que-lon-installe)).
Les logiciels d'ordinateur ne sont pas signés (ces certificats sont payants) : Windows et Mac demandent une confirmation.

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
| Un appareil se fait passer pour votre ordinateur ou votre NAS | Seul le certificat approuvé est accepté (ou, pour un NAS joint par son nom public, un certificat officiel à ce nom exact). L'application vous prévient que l'identité a changé, et n'envoie rien. |
| Appareil pirate sur le Wi-Fi de l'ordinateur | Il ne peut rien lire. S'il inonde l'ordinateur de connexions, l'envoi ralentit un peu mais continue, même si l'ordinateur vient de redémarrer. |
| Fausse mise à jour de Témoin | Refusée par Android, sauf si elle est signée avec votre clé privée. Un téléphone resté en version 0.9.0 n'est protégé qu'après sa mise à jour. |
| Autre application malveillante sur le téléphone | Elle ne peut ni lancer une prise, ni lire les vidéos, ni recouvrir l'écran de Témoin (à partir d'Android 12). |
| On vous force à arrêter | Un code de contrainte fait croire à l'arrêt ; l'enregistrement et l'envoi continuent. Voir plus bas. |
| Changer le code d'arrêt, les destinations ou la clé | Demande l'empreinte digitale, lue par le téléphone lui-même. |
| Quelqu'un essaie des codes au hasard | Cinq essais, puis une attente de 30 secondes qui s'allonge jusqu'à 5 minutes. La prise continue. |
| **Ordinateur** volé ou piraté | **Non protégé**, sauf si vous activez le chiffrement dans l'application. |
| Téléphone saisi **pendant** la prise | Ce qui est envoyé après la saisie peut être faux. Le journal de l'ordinateur donne l'heure d'arrivée de chaque morceau. |

**Le faux arrêt, en pratique.** Pendant la prise, un appui long sur le bouton rouge demande un code. Votre *code d'arrêt* arrête vraiment.
Votre *code de contrainte* affiche l'écran d'une app à l'arrêt alors que la prise continue ; l'historique la montre comme terminée. Si on vous
oblige à la retirer du téléphone, entrez ce même code : l'écran fait semblant, rien n'est effacé. Elle reste cachée jusqu'à ce que vous entriez votre code d'arrêt. Pour arrêter ensuite, refaites un appui long sur le bouton et entrez votre code d'arrêt. Limite d'Android, qu'aucune application ne peut lever : le **point
vert** de la caméra, en haut de l'écran, et la notification permanente restent visibles. Quelqu'un qui les connaît peut comprendre.

**Ce que ces protections ne font pas.** Aucune application ne résiste à toutes les attaques. Un téléphone piraté en profondeur (logiciel
espion, accès « root ») voit tout ce que vous voyez. Celui qui observe le réseau ne lit rien, mais peut deviner qu'un envoi est en cours.
Sur un NAS ou un cloud, un compte qui a le droit d'écraser des fichiers permet d'écraser vos vidéos : seul l'ordinateur l'interdit toujours.
Celui qui tient votre téléphone déverrouillé et connaît le mot de passe de l'ordinateur peut y envoyer
un faux enregistrement entier, ou remplir le disque (500 Mo restent toujours libres). Il ne peut pas toucher à ce qui est déjà arrivé, et le
journal de l'ordinateur montre l'heure de chaque arrivée.

Chaque morceau porte une empreinte SHA-256 enchaînée à la précédente, et l'ensemble est daté par une autorité d'horodatage (RFC 3161).
L'onglet « Vérifier et déchiffrer » produit un rapport lisible par un tiers : il nomme chaque morceau que le téléphone n'a pas garanti, et ce qui
manque, au lieu de dire seulement « intact » ou « suspect ». Tant que l'autorité d'horodatage n'est pas reconnue par l'ordinateur, il dit que la date
n'est pas prouvée.

## Essais du pair à pair

- **Réseau** : un téléphone en 4G et un ordinateur derrière une box, simulés, avec le vrai Tailscale et le vrai code d'envoi : coupures,
  changement de réseau, 4G faible, téléphone détruit, et huit familles d'attaques.
- **Android** : à chaque modification, l'application est installée sur un Android 11 et un Android 16 virtuels, reliée au vrai logiciel
  d'ordinateur, et filme pendant des coupures. On vérifie que la vidéo reçue contient toutes les images filmées et se lit d'un bout à l'autre.
- **Mises à jour** : sur Android 11, 13 et 16, la version 0.9.0 est mise à jour sans rien perdre, et sept fausses installations sont refusées.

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

L'APK que vous compilez est signé avec une clé de test : il ne s'installe pas par-dessus la version publiée. Chaque bibliothèque est comparée
à l'empreinte notée dans `gradle/verification-metadata.xml` ; une bibliothèque remplacée arrête la compilation.

L'état du développement et la suite prévue sont dans [docs/ETAPES.md](docs/ETAPES.md).

## Licence

[MPL-2.0](LICENSE). Contributions sous DCO (`git commit -s`).
