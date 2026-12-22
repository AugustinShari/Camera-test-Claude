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
| 4G correcte, liaison directe téléphone ↔ PC, HD en direct (`direct`) | 0,4 / 2,3 | 3,1 / 4,5 | 1,8 | vidéo HD complète, 840 images |
| Réseau d'opérateur strict, mais option UPnP activée sur la box : liaison directe, HD en direct (`upnp`) | 0,4 / 1,8 | 2,0 / 3,5 | 1,8 | vidéo HD complète, 840 images |
| 4G correcte, réseau d'opérateur strict (passage par le relais), HD en direct (`relais`) | 1,0 / 2,7 | 13,0 / 18,2 | 18,2 | vidéo HD complète, 840 images |
| 4G faible (180 ms, 3 % de pertes, 1,5 Mbit/s), version légère seule (`faible`) | 5,1 / 5,9 | – | 5,1 | vidéo complète en version légère, 840 images |
| Trois coupures muettes pendant la prise (10 s, 5 s, 3 s), liaison directe (`coupures`) | 5,1 / 15,8 | 32,4 / 35,3 | 29,1 | vidéo HD complète, 1020 images ; reprises en 4,6 / 0,8 / 1,7 s |
| Trois coupures muettes pendant la prise (10 s, 5 s, 3 s), par le relais, version légère seule (réglage d'origine en 4G) (`coupures_relais`) | 13,2 / 26,7 | – | 10,1 | vidéo complète en version légère, 1020 images ; reprises en 3,6 / 15,7 / 8,7 s |
| Pire cas : mêmes coupures, par le relais, HD en direct (le débit du relais suit à peine) (`coupures_relais_hd`) | 27,3 / 36,4 | 56,3 / 65,6 | 65,6 | vidéo HD complète, 1020 images ; reprises en 27,3 / 17,3 / 10,3 s |
| Départ en 4G, arrivée sur le Wi-Fi de la maison, puis retour en 4G (`changement`) | 0,4 / 2,9 | 3,8 / 15,3 | 15,4 | vidéo HD complète, 900 images |
| Logiciel du PC tué brutalement pendant la prise, relancé 10 s plus tard (`pc_arrete`) | 8,0 / 15,8 | 30,4 / 34,4 | 34,4 | vidéo HD complète, 780 images |
| Tailscale coupé sur le téléphone pendant 10 s, puis reconnecté (`vpn`) | 2,2 / 12,0 | 29,8 / 38,9 | 38,9 | vidéo HD complète, 780 images |
| Vidéos chiffrées de bout en bout, une coupure de 5 s, assemblées avec la clé de secours (`chiffre`) | 9,8 / 13,8 | 22,3 / 26,5 | 26,6 | vidéo HD complète, 600 images |
| Téléphone détruit en pleine prise : ce qui est arrivé est assemblé (`detruit`) | – | – | – | tout ce qui est arrivé est assemblé, 600 images, 0,9 s perdue |

## Attaques

| Attaque | Constat |
|---|---|
| Depuis Internet : rien n'est joignable, ni la box, ni le téléphone (`internet`) | ✔ 22104 ports TCP essayés sur la box et sur l'opérateur : aucun ouvert<br>✔ l'ordinateur et le téléphone ne répondent pas à leurs adresses privées<br>✔ pendant ce temps, l'enregistrement est arrivé en entier |
| Appareil inconnu sur le même Wi-Fi que l'ordinateur, sans le mot de passe (`wifi`) | ✔ aucune demande sans mot de passe valable n'est acceptée<br>✔ anciennes versions de TLS refusées<br>✔ rien n'est servi sans chiffrement<br>✔ force brute : 8 essais/s au plus, soit 1.6e+09 ans pour trouver le mot de passe<br>✔ l'ordinateur signale les essais dans son journal |
| Appareil hostile sur le Wi-Fi : inondation de connexions pendant un enregistrement (`saturation`) | ✔ tout finit par arriver<br>✔ retard maximal pendant l'attaque : 1.7 s (71343 connexions hostiles) |
| Téléphone volé ou saisi : l'attaquant a le mot de passe et vise un enregistrement déjà arrivé (`vole`) | ✔ point de départ : enregistrement complet et assemblé<br>✔ rien ne peut être lu ni listé<br>✔ 15 fichiers déjà arrivés (vidéo assemblée comprise) : aucun modifié, déplacé ou effacé<br>✔ les faux envois sont soit refusés, soit gardés à part sous un autre nom<br>✔ aucun fichier déposé hors du dossier de la prise, aucun programme ni page web accepté<br>✔ tailles absurdes refusées<br>✔ la vidéo assemblée est identique, au bit près, après toutes les attaques<br>✔ l'ordinateur signale les faux envois dans son journal<br>✔ le logiciel fonctionne toujours normalement ensuite |
| Écoute du réseau : Internet, relais, et même l'intérieur du tunnel Tailscale (`ecoute`) | ✔ écoute « internet » : 53 Mo captés pour 18 Mo de vidéo, la capture contient bien tout l'envoi<br>✔ écoute « internet » : ni mot de passe, ni nom, ni extrait de vidéo en clair<br>✔ écoute « tunnel » : 20 Mo captés pour 18 Mo de vidéo, la capture contient bien tout l'envoi<br>✔ écoute « tunnel » : ni mot de passe, ni nom, ni extrait de vidéo en clair<br>✔ contrôle : ces mêmes extraits sont bien présents dans la vidéo d'origine |
| Un autre serveur prend la place de l'ordinateur (même adresse, autre certificat) (`imposteur`) | ✔ le téléphone a bien frappé à la porte de l'imposteur (7 fois)<br>✔ l'imposteur n'a rien reçu : ni mot de passe, ni nom de fichier, ni vidéo<br>✔ le téléphone affiche que le serveur n'est pas reconnu<br>✔ le vrai ordinateur revenu, tout est envoyé et assemblé |

## Défauts trouvés grâce au banc, et corrigés

| Défaut | Avant | Après |
|---|---|---|
| Coupure muette : l'envoi en cours attendait la réémission du système | reprise en 4 à 14 s | 1 à 6 s (liaison directe) |
| La version légère attendait derrière la HD | | deux voies d'envoi séparées |
| L'ordinateur cherchait le nom de chaque appareil avant de répondre | 5 s par connexion avec certaines box | supprimé |
| Un appareil du Wi-Fi pouvait prendre toutes les connexions | 31,5 s de retard | 1,7 s |
| Essai de mots de passe à la chaîne | 4 574 par seconde | 8 par seconde |

## Limites connues

- **Par relais, la reprise après une coupure est lente** : elle peut durer autant que la coupure, et plus encore si plusieurs coupures se
  suivent (27 s au pire dans ces essais). Mesuré : le relais double son attente à chaque essai manqué, puis l'application repart moins
  d'une seconde après lui. Rien n'est perdu. Une liaison directe évite ce délai, et l'option UPnP de la box suffit à l'obtenir, même
  quand l'opérateur mobile est strict (essai `upnp`).
- Les durées varient d'un passage à l'autre, surtout pour la HD après des coupures.
