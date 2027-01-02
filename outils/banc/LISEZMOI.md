# Banc d'essai du pair à pair

Vérifie que le téléphone et l'ordinateur se parlent de façon fiable et sûre depuis des réseaux différents, sans téléphone ni box.

```
sudo outils/banc/installer.sh        # une fois : outils, images d'essai, compilation (Debian ou Ubuntu, JDK 21, Go, SDK Android)
sudo outils/banc/banc.py             # fiabilité, environ 5 minutes ; ou : banc.py relais coupures …
sudo outils/banc/securite.py         # attaques, environ 3 minutes ; ou : securite.py vole wifi …
```

Après une modification du code, relancer `preparer.sh`. `PARALLELE=1` lance un essai à la fois, `GARDER=1` laisse le réseau monté.
Résultats détaillés dans `/opt/banc/resultats/`.

## Ce qui est vrai, ce qui est imité

```
téléphone ──[4G imitée]── opérateur (NAT strict) ── Internet (contrôle et relais) ── box (NAT, pare-feu) ── ordinateur
    └──────────────[Wi-Fi de la maison, coupé au départ]──────────────────────────────┘
```

- **Vrais** : les clients Tailscale officiels, le code d'envoi de l'application, le logiciel d'ordinateur, le chiffrement, l'assemblage.
- **Imités** : la 4G (`lien4g.go` : délai, pertes, débit, coupures), la box et l'opérateur (Linux), les serveurs de Tailscale
  (remplacés par Headscale), la caméra (images d'essai de 2 s : 8 Mb/s en HD, 0,7 Mb/s en version légère).
- **Jamais vérifiés** : un vrai téléphone (mise en veille, changement d'antenne, chaleur, caméras réelles), une vraie 4G, une vraie box,
  les relais publics de Tailscale, Windows et Mac. Android lui-même est essayé à part, sur téléphone virtuel : voir plus bas.

Un essai de fiabilité est réussi si chaque morceau arrive identique, octet pour octet, et si la vidéo assemblée est un seul fichier qui
contient toutes les images filmées.

## Fiabilité

Délais entre la fin d'un morceau et sa confirmation par l'ordinateur, en secondes : médian / le plus long. Un passage par essai ;
les durées bougent d'un passage à l'autre, le résultat (tout arrivé, vidéo entière) non.

| Essai | Version légère | HD | Tout arrivé après l'arrêt | Résultat |
|---|---|---|---|---|
| 4G correcte, liaison directe téléphone ↔ PC, HD en direct (`direct`) | 0,4 / 1,7 | 2,4 / 3,5 | 1,8 | vidéo HD complète, 840 images |
| Réseau d'opérateur strict, mais option UPnP activée sur la box : liaison directe, HD en direct (`upnp`) | 0,4 / 1,9 | 2,5 / 4,0 | 1,8 | vidéo HD complète, 840 images |
| 4G correcte, réseau d'opérateur strict (passage par le relais), HD en direct (`relais`) | 0,9 / 2,2 | 17,2 / 23,6 | 23,6 | vidéo HD complète, 840 images |
| 4G faible (180 ms, 3 % de pertes, 1,5 Mbit/s), version légère seule (`faible`) | 4,4 / 5,7 | – | 5,0 | vidéo complète en version légère, 840 images |
| Trois coupures muettes pendant la prise (10 s, 5 s, 3 s), liaison directe (`coupures`) | 3,9 / 11,0 | 29,8 / 31,5 | 26,8 | vidéo HD complète, 1020 images ; reprises en 2,0 / 2,4 / 2,0 s |
| Trois coupures muettes pendant la prise (10 s, 5 s, 3 s), par le relais, version légère seule (réglage d'origine en 4G) (`coupures_relais`) | 12,7 / 25,9 | – | 9,5 | vidéo complète en version légère, 1020 images ; reprises en 3,7 / 14,9 / 7,9 s |
| Pire cas : mêmes coupures, par le relais, HD en direct (le débit du relais suit à peine) (`coupures_relais_hd`) | 32,6 / 43,2 | 61,6 / 69,3 | 69,3 | vidéo HD complète, 1020 images ; reprises en 29,6 / 19,6 / 12,6 s |
| Départ en 4G, arrivée sur le Wi-Fi de la maison, puis retour en 4G (`changement`) | 1,1 / 5,2 | 4,4 / 18,5 | 18,5 | vidéo HD complète, 900 images |
| Logiciel du PC tué brutalement pendant la prise, relancé 10 s plus tard (`pc_arrete`) | 8,7 / 16,3 | 29,9 / 33,3 | 33,3 | vidéo HD complète, 780 images |
| Tailscale coupé sur le téléphone pendant 10 s, puis reconnecté (`vpn`) | 6,2 / 13,4 | 27,1 / 32,2 | 32,2 | vidéo HD complète, 780 images |
| Vidéos chiffrées de bout en bout, une coupure de 5 s, assemblées avec la clé de secours (`chiffre`) | 8,7 / 11,7 | 23,7 / 27,5 | 27,5 | vidéo HD complète, 600 images |
| Téléphone détruit en pleine prise : ce qui est arrivé est assemblé (`detruit`) | – | – | – | tout ce qui est arrivé est assemblé, 600 images, 0,9 s perdue |

## Attaques

| Attaque | Constat |
|---|---|
| Depuis Internet : rien n'est joignable, ni la box, ni le téléphone (`internet`) | ✔ 22104 ports TCP essayés sur la box et sur l'opérateur : aucun ouvert<br>✔ l'ordinateur et le téléphone ne répondent pas à leurs adresses privées<br>✔ pendant ce temps, l'enregistrement est arrivé en entier |
| Appareil inconnu sur le même Wi-Fi que l'ordinateur, sans le mot de passe (`wifi`) | ✔ aucune demande sans mot de passe valable n'est acceptée<br>✔ anciennes versions de TLS refusées<br>✔ rien n'est servi sans chiffrement<br>✔ force brute : 8 essais/s au plus, soit 1.6e+09 ans pour trouver le mot de passe<br>✔ l'ordinateur signale les essais dans son journal |
| Appareil hostile sur le Wi-Fi : inondation de connexions pendant un enregistrement (`saturation`) | ✔ tout finit par arriver<br>✔ retard maximal pendant l'attaque : 1.9 s (57110 connexions hostiles) |
| Même inondation, mais depuis vingt adresses à la fois, le téléphone étant lui aussi sur ce Wi-Fi, sans Tailscale (`saturation_wifi`) | ✔ avant l'attaque, le téléphone est reconnu par l'ordinateur<br>✔ tout finit par arriver<br>✔ retard maximal pendant l'attaque : 0.8 s (55862 connexions hostiles, 300 gardées à la fin) |
| Même inondation depuis vingt adresses, l'ordinateur venant de redémarrer : il ne reconnaît pas encore le téléphone (`saturation_inconnu`) | ✔ tout finit par arriver<br>✔ retard maximal pendant l'attaque : 0.7 s (57472 connexions hostiles, 300 gardées à la fin) |
| Téléphone volé ou saisi : l'attaquant a le mot de passe et vise un enregistrement déjà arrivé (`vole`) | ✔ point de départ : enregistrement complet et assemblé<br>✔ rien ne peut être lu ni listé<br>✔ 15 fichiers déjà arrivés (vidéo assemblée comprise) : aucun modifié, déplacé ou effacé<br>✔ les faux envois sont soit refusés, soit gardés à part sous un autre nom<br>✔ aucun fichier déposé hors du dossier de la prise, aucun programme ni page web accepté<br>✔ tailles absurdes refusées<br>✔ la vidéo assemblée est identique, au bit près, après toutes les attaques<br>✔ l'ordinateur signale les faux envois dans son journal<br>✔ le logiciel fonctionne toujours normalement ensuite |
| Écoute du réseau : Internet, relais, et même l'intérieur du tunnel Tailscale (`ecoute`) | ✔ écoute « internet » : 52 Mo captés pour 18 Mo de vidéo, la capture contient bien tout l'envoi<br>✔ écoute « internet » : ni mot de passe, ni nom, ni extrait de vidéo en clair<br>✔ écoute « tunnel » : 20 Mo captés pour 18 Mo de vidéo, la capture contient bien tout l'envoi<br>✔ écoute « tunnel » : ni mot de passe, ni nom, ni extrait de vidéo en clair<br>✔ contrôle : ces mêmes extraits sont bien présents dans la vidéo d'origine |
| Un autre serveur prend la place de l'ordinateur (même adresse, autre certificat) (`imposteur`) | ✔ le téléphone a bien frappé à la porte de l'imposteur (7 fois)<br>✔ l'imposteur n'a rien reçu : ni mot de passe, ni nom de fichier, ni vidéo<br>✔ le téléphone affiche que le serveur n'est pas reconnu<br>✔ le vrai ordinateur revenu, tout est envoyé et assemblé |

## Défauts trouvés grâce au banc, et corrigés

| Défaut | Avant | Après |
|---|---|---|
| Coupure muette : l'envoi en cours attendait la réémission du système | reprise en 4 à 14 s | 1 à 6 s (liaison directe) |
| La version légère attendait derrière la HD | | deux voies d'envoi séparées |
| L'ordinateur cherchait le nom de chaque appareil avant de répondre | 5 s par connexion avec certaines box | supprimé |
| Un appareil du Wi-Fi pouvait prendre toutes les connexions | 31,5 s de retard | 1,7 s |
| Même attaque, l'ordinateur venant de redémarrer (trouvé par un audit) | rien n'arrivait, tant que l'attaque durait | 0,7 s |
| Un appareil muet prend l'ancienne adresse de l'ordinateur (trouvé par un audit) | envoi arrêté 90 s | 0,4 s après un changement de réseau, 15 s au pire |
| Essai de mots de passe à la chaîne | 4 574 par seconde | 8 par seconde |
| Un manifeste refusé, ou trop lourd pour un réseau très lent, retenait toute la version légère | 0 morceau sur 20 envoyé | tous |
| Service caméra du téléphone redémarré, sur Android 11 | la prise ne reprenait jamais | reprise avec des encodeurs neufs |
| Service du son du téléphone mort, sur Android 11 | la prise ne se terminait jamais, vidéo marquée « interrompue » | arrêt en quelques secondes |
| Son haché sur un téléphone très chargé (téléphone virtuel, 11 à 15 images par seconde) | 5 à 6 s de trous par minute | 0 à 1,3 s |
| Tout est arrivé, mais l'accueil du téléphone affiche encore « 1 en attente » | pour toujours, 2 essais sur 4 | jamais (0 en attente) |
| Au retour du réseau, d'anciennes vidéos passaient devant la prise en cours | 26 fichiers | 1 au plus |

## Sur un vrai Android

À chaque modification, GitHub installe l'app sur deux téléphones virtuels (Android 11 et Android 16, les deux bouts de la plage prise en
charge) et la fait utiliser comme par une personne : assistant, code d'appairage, bouton rouge, historique (`.github/workflows/android.yml`).

```
outils/banc/android-emulateur.sh 36                  # crée et démarre le téléphone virtuel (KVM nécessaire)
./gradlew :app:assembleRelease :app:assembleReleaseAndroidTest :desktop:classes
outils/banc/android.py RÉSULTATS                     # une prise avec coupures, l'empreinte, le téléphone verrouillé, les pannes
outils/banc/android_reseaux.py RÉSULTATS PROGRAMMES  # la même chose entre deux réseaux, avec la vraie app Tailscale
```

- **Prise d'une minute, réseau coupé sans prévenir puis mode avion** : une seule vidéo sur l'ordinateur, aucune image perdue, son compris.
- **Code d'arrêt** : impossible à créer, changer ou supprimer sans l'empreinte ; un doigt ajouté après coup ne suffit pas.
- **Téléphone verrouillé** : un appui sur la tuile filme sans déverrouiller. Le code de contrainte rend l'écran verrouillé, la prise continue,
  et ni l'accueil ni l'historique ne la trahissent. Faire semblant de l'effacer ne l'efface pas.
- **Pannes** : encodeur, son et caméra d'Android tués en pleine prise, puis l'app elle-même, sans réseau et sans jamais la rouvrir.
- **Deux réseaux différents, vraie app Tailscale** (compilée depuis ses sources officielles) : liaison directe interdite, passage du Wi-Fi au
  réseau mobile, mode avion, Tailscale arrêté puis relancé, pendant une prise de plus de deux minutes. Aucun contenu ne sort de Tailscale.

- **Mise à jour vers la clé privée** (`mise_a_jour.py`, Android 11, 13, 16 et 17) : la vraie 0.9.0, puis la 0.9.1, sont remplacées sans rien effacer. Sept fausses
  installations refusées : ancienne clé publique, clé inconnue, clé qui se dit héritière, avec ou sans retour en arrière, et après désinstallation.
  La version en ligne, signée avec la vraie clé, s'installe de même par-dessus la 0.9.0.

Ce que ces essais ne disent pas : la caméra est simulée, et un vrai téléphone chauffe, se met en veille et change d'antenne.
Le téléphone virtuel est lent : le son y commence jusqu'à 0,8 s après l'image, et une prise de services tués y perd environ 3 s par panne.

## Limites connues

- **Par relais, la reprise après une coupure est lente** : elle peut durer autant que la coupure, et plus encore si plusieurs coupures se
  suivent (30 s au pire dans ces essais). Mesuré : le relais double son attente à chaque essai manqué, puis l'application repart moins
  d'une seconde après lui. Rien n'est perdu. Une liaison directe évite ce délai, et l'option UPnP de la box suffit à l'obtenir, même
  quand l'opérateur mobile est strict (essai `upnp`).
- Les durées varient d'un passage à l'autre, surtout pour la HD après des coupures.
