# Témoin

Filmer en une seconde, et mettre la vidéo à l'abri **pendant** qu'on filme. Même si le téléphone est pris, cassé
ou éteint, ce qui a été filmé est déjà ailleurs : sur votre ordinateur, votre NAS ou votre cloud.

Application libre et gratuite (MPL-2.0), dans l'esprit de [Haven](https://guardianproject.github.io/haven/) :
pas de compte, pas de publicité, pas de mouchard, aucun service payant.

> **Version de test.** Tout est vérifié par des tests automatiques et sur un réseau simulé, mais l'application récente
> et le logiciel d'ordinateur n'ont pas encore été essayés sur de vrais appareils. Ne vous y fiez pas pour un usage vital.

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
- Si le téléphone est détruit, tout ce qui est arrivé est assemblé quand même. Un passage dont la haute qualité manque est comblé par la version légère.
- « Complète » n'est affiché que si chaque morceau est arrivé et vérifié. Sinon, le logiciel dit ce qui manque.
- Vidéos chiffrées : elles s'assemblent après la saisie de votre clé de secours, qui n'est jamais enregistrée sur l'ordinateur.

Passer de la caméra arrière à la caméra avant en cours de prise donne une deuxième partie, car l'image change de sens.

Sur un ordinateur sans écran : `Temoin --sans-fenetre --code` affiche le code à coller dans l'application.

## Ce qui est protégé, et ce qui ne l'est pas

| Situation | Ce qui se passe |
|---|---|
| Téléphone volé, saisi ou détruit | Ce qui est arrivé ne peut plus être lu, modifié ni effacé depuis le téléphone, même avec le mot de passe. Un faux envoi est refusé ou rangé à part. |
| Quelqu'un écoute le réseau | Tout est chiffré (HTTPS, et Tailscale en plus). L'application n'envoie rien à un serveur dont elle ne reconnaît pas le certificat. |
| Appareil pirate sur le Wi-Fi de l'ordinateur | Il ne peut rien lire ni bloquer l'envoi. |
| On vous force à arrêter | Un code de contrainte fait croire à l'arrêt ; l'enregistrement et l'envoi continuent. |
| Changer le code d'arrêt, les destinations ou la clé | Demande l'empreinte digitale, lue par le téléphone lui-même. |
| **Ordinateur** volé ou piraté | **Non protégé**, sauf si vous activez le chiffrement dans l'application. |
| Téléphone saisi **pendant** la prise | Ce qui est envoyé après la saisie peut être faux. Le journal de l'ordinateur donne l'heure d'arrivée de chaque morceau. |

Chaque morceau porte une empreinte SHA-256 enchaînée à la précédente, et l'ensemble est daté par une autorité d'horodatage (RFC 3161).
L'onglet « Vérifier et déchiffrer » produit un rapport lisible par un tiers.

## Essais du pair à pair

Le banc d'essai de [`outils/banc`](outils/banc/LISEZMOI.md) simule un téléphone en 4G et un ordinateur derrière une box, avec le vrai
Tailscale et le vrai code d'envoi : coupures, changement de réseau, 4G faible, téléphone détruit, et six familles d'attaques.
Résultats et limites dans son fichier LISEZMOI.

## Utiliser un NAS ou un cloud

**NAS** (Synology, QNAP, TerraMaster, Nextcloud…) : activez WebDAV en HTTPS, créez un compte réservé à l'application avec le seul droit
d'écrire, puis **Assistant › Mon NAS** : l'application cherche le NAS sur le Wi-Fi et propose ses dossiers. **Cloud** : tout stockage compatible S3.

Chaque enregistrement arrive dans `Temoin/<date_heure>/` : la vidéo entière `<date_heure>.mp4`, les `morceaux/`, la `version-legere/`,
les empreintes (`manifest.json`) et l'horodatage (`manifest.tsr`). Les vidéos chiffrées finissent par `.age`
(format ouvert [age](https://age-encryption.org)).

## Compiler

```
# JDK 21 et SDK Android (plateforme 36)
./gradlew assembleDebug                              # application : app/build/outputs/apk/debug/app-debug.apk
./gradlew :desktop:run                               # logiciel d'ordinateur
./gradlew testDebugUnitTest lintDebug :core:test :desktop:test
```

L'état du développement et la suite prévue sont dans [docs/AVANCEMENT.md](docs/AVANCEMENT.md).

## Licence

[MPL-2.0](LICENSE). Contributions sous DCO (`git commit -s`).
