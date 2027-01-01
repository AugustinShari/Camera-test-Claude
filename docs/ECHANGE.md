# L'échange entre le téléphone et l'ordinateur

Écrit le 25/12/2026 d'après le code du logiciel d'ordinateur 1.3.1 (`Receiver`, `Journal`, `Assembler`, `core/PairingCode`).
**Ce logiciel ne change pas pendant la V1 : c'est le téléphone qui se plie à ce document.** Côté téléphone, le format est dans `temoin/contrat`, l'envoi dans `temoin/envoi`.

## 1. Relier : le code QR
`temoin://ordinateur?v=1&u=UTILISATEUR&p=MOT_DE_PASSE&f=EMPREINTE&a=ADRESSE&a=ADRESSE…`

- `f` : empreinte SHA-256 du certificat de l'ordinateur, 64 caractères. Elle passe par l'écran, jamais par le réseau : c'est elle qui empêche un faux ordinateur de se faire passer pour le vrai.
- `a` : cinq adresses `https` au plus, celle de Tailscale d'abord s'il est installé.
- Le code peut servir plusieurs fois, sur plusieurs téléphones. « Changer le mot de passe de réception », sur l'ordinateur, les délie tous.
- Le même code source (`core/PairingCode`) l'écrit et le lit.

## 2. La connexion
- HTTPS, TLS 1.3 seulement, port 8443 par défaut. Le téléphone n'accepte que le certificat dont l'empreinte est dans le code, quel que soit le réseau. Rien, pas même le mot de passe, ne part avant ce contrôle.
- Nom et mot de passe à chaque demande (`Authorization: Basic`, en UTF-8).
- L'ordinateur ferme une connexion muette depuis 45 secondes.
- L'ordinateur est en écriture seule : lire, lister et effacer sont refusés.

## 3. Ce qui s'envoie
```
Temoin/<prise>/manifest.json                    la liste des morceaux
Temoin/<prise>/morceaux/seg_000001.mp4          deux secondes de vidéo, lisibles seules
Temoin/<prise>/version-legere/manifest.json     la même chose pour la copie légère : sa liste,
Temoin/<prise>/version-legere/seg_000001.mp4    et ses morceaux à côté (1280 ou 640 points de large, même son)
Temoin/test-connexion.txt                       l'essai du bouton « Vérifier »
```
`<prise>` : `AAAA-MM-JJ_HH-MM-SS_` puis 4 à 16 lettres minuscules ou chiffres. Tout autre nom est refusé (403). Toujours en chiffres 0-9.

| Demande | Réponses utiles |
|---|---|
| `MKCOL dossier/` | 201 créé ; 405 existe déjà ; 409 le dossier parent manque |
| `PUT fichier`, avec sa taille | **201 ou 204 : gardé et écrit sur le disque**, la seule preuve d'arrivée ; 409 le dossier manque ; 204 sans rien garder pour une liste plus courte que celle déjà là, depuis la 1.5.1 ; 400 liste mal formée ou coupée ; 401 mot de passe refusé ; 403 nom refusé ; 507 disque plein |
| `HEAD /` | 200 ; en-tête `X-Temoin-Disque: plein` s'il ne reste plus de place ; 503 si le dossier de réception a disparu (disque débranché), depuis la 1.5.1 |

Toute autre réponse, y compris « 200 » ou une redirection, ne prouve rien : le fichier reste à envoyer.

**Le premier arrivé fait foi.** Un fichier déjà reçu n'est jamais remplacé. Le même contenu renvoyé est accepté (204) ; un contenu différent est rangé à côté. Seule exception : la liste, qui s'allonge.

## 4. La liste des morceaux (`manifest.json`)
```json
{ "app": "Témoin …", "session": "<prise>", "variant": "full", "encrypted": "non", "algorithm": "chain_n = SHA-256(chain_{n-1} || SHA-256(segment_n)), chain_0 = 32 octets nuls",
  "tracks": [],
  "segments": [ { "file": "morceaux/seg_000001.mp4", "bytes": 5012345, "startUs": 0, "durationMs": 2000, "sha256": "…", "chain": "…", "closedAtMs": 1766620800000 } ],
  "interrupted": true, "finishedAtMs": 1766620860000 }
```
- La liste de la copie légère a la même forme, avec `"variant": "light"`, sans `tracks`, et des noms de fichiers sans dossier.
- `tracks` : les autres vidéos de la prise (`light`, copie légère). Annoncées **dès le premier morceau**, sinon l'ordinateur les met à part.
- `startUs` : place du morceau dans la prise. `sha256` : empreinte du fichier. `chain` : empreinte qui dépend de tous les morceaux d'avant ; une rupture fait refuser la liste.
- `finishedAtMs` : la prise est finie, rien ne s'ajoutera. Prise envoyée après coup : sa liste part d'abord **sans** cette ligne, avant la copie légère, puis avec elle, après. Sinon l'ordinateur ne peut plus savoir que la haute qualité vient de la même prise. `interrupted` : elle a été coupée, et refermée après coup.
- **Une nouvelle liste doit commencer exactement comme la précédente** (mêmes morceaux, mêmes valeurs), et une liste finie ne change plus. Sinon l'ordinateur la met à part.
- 40 Mo au plus. Elle est lue en entier avant de partir : réécrite pendant l'envoi, elle arriverait coupée.

## 5. Dans quel ordre
1. La liste, si elle est en retard : tout de suite au début ; pendant la prise, au plus toutes les 4 secondes, puis de moins en moins souvent quand elle grossit (5 ko par seconde en moyenne).
2. **En Wi-Fi, la haute qualité part devant tant qu'elle suit la prise** : téléphone coupé net, c'est elle que l'ordinateur a jusqu'au bout. Plus de deux morceaux de retard : la copie légère la double.
3. **Réseau compté (données mobiles) : la copie légère seule.** La haute qualité attend un réseau qui ne l'est pas, si la copie légère montre la même chose ou va la montrer dans les six secondes. Ce qu'elle ne montre pas part quand même. « Renvoyer » attend aussi. Un gros envoi commencé en Wi-Fi s'arrête en passant sur les données mobiles. La personne peut en décider autrement (D17) : la haute qualité part dès la prise finie, après tout ce qui n'est encore à l'abri nulle part, prises plus anciennes comprises ; ou bien elle seule, et la copie légère n'est alors pas fabriquée. « Renvoyer » attend le Wi-Fi dans tous les cas.
4. La liste **finie** part après la copie légère : l'ordinateur se méfie de ce qui arrive après la fin annoncée.
5. Du plus ancien au plus récent. La prise en cours passe avant les autres. Un fichier refusé est mis de côté un moment, sans bloquer les suivants.

## 6. Ce que l'ordinateur en fait
- Liste finie et tous ses morceaux arrivés : une seule vidéo, `Videos/<prise>.mp4`, aussitôt.
- **Téléphone éteint en pleine prise : 2 minutes après le dernier fichier reçu**, il assemble tout ce qui est arrivé, avec ou sans la fin de la liste.
- Si la suite arrive plus tard, la vidéo est refaite.
- Copie légère finie, et qui montre toute la prise : elle sert de vidéo en attendant la haute qualité. Arrêtée en route, elle ne passe pas pour toute la prise (depuis 1.5.0).
- Les deux qualités arrivées en partie : la haute qualité reste la vidéo principale, sauf si l'autre montre nettement plus (cinq secondes, ou un tiers) ; la seconde est rangée à côté (depuis 1.5.0).
- **Une vidéo déjà faite ne disparaît jamais de `Videos` et garde son nom** (D20, depuis 1.5.1), sauf si la nouvelle contient tous ses morceaux, ou si la haute qualité entière remplace une copie légère dont elle annonçait déjà les passages avant la coupure. Sinon, la nouvelle s'appelle « <prise> - arrivee ensuite.mp4 ».
- `journal-reception.txt`, dans le dossier de la prise : heure d'arrivée et empreinte de chaque fichier. Il contient l'adresse du téléphone : ne pas le publier.

## 7. Ce que veut dire « à l'abri »
- « 1 min 12 s déjà à l'abri » : **tous** les morceaux depuis le début jusqu'à 01:12 ont reçu 201 ou 204. Un morceau manquant arrête le compteur, même si les suivants sont arrivés.
- Un passage compte s'il est arrivé dans l'une des deux qualités. Une demi-seconde d'écart entre elles n'est pas un trou.
- « À l'abri en copie légère » : la liste finie et toute la prise sont arrivées, mais une partie seulement en copie légère. Tout reste sur le téléphone, et la haute qualité partira en Wi-Fi, ou aussitôt si la personne l'a choisi.
- « À l'abri », pour une vidéo finie : tous les morceaux et la liste finie ont été confirmés. Alors seulement, les morceaux sont supprimés du téléphone ; la vidéo y reste.

## 8. Supprimer (logiciel d'ordinateur 1.4.0 et suivants)
Un ancien logiciel ne connaît pas ces demandes : rien ne casse, le téléphone n'apprend simplement rien.

- **« Cette vidéo est-elle toujours là ? »** `HEAD Temoin/<prise>/` → en-tête `X-Temoin-Prise: gardee`, `ailleurs` ou `absente`. Sans en-tête, ou autre mot : inconnu, rien ne change. Depuis la 1.5.1 : « ailleurs », la prise est restée dans un ancien dossier de réception (elle compte comme gardée, mais avant d'y envoyer une suite, tout repart depuis le début dans le nouveau) ; « absente » si tout le dossier a été vidé. Demandé à l'ouverture de Témoin seulement, et seulement pour les vidéos encore sur le téléphone et arrivées sur **cet** ordinateur. Un téléphone volé n'apprend donc rien sur les autres : leur nom finit par 8 caractères tirés au sort.
- **« Je ne l'ai plus. »** `PUT Temoin/<prise>/retiree-du-telephone.txt`. L'ordinateur avertit alors que sa copie est la seule connue. Menti par un voleur, cela ne fait que renforcer un avertissement. Rien n'est effacé à distance, jamais.
- **« Renvoyer. »** Les morceaux n'existent plus : la liste finie, avec `complete` (`file`, `bytes`, `durationMs`, `sha256`), puis `Temoin/<prise>/<prise>.mp4`. Accepté seulement si l'ordinateur n'a aucun morceau de cette prise.
- Dossier d'une prise recréé alors que des morceaux avaient été confirmés : ces confirmations ne valent plus rien, tout repart. Le téléphone pose donc la question « toujours là ? » **avant** de créer le dossier d'une prise : après, une coupure ferait passer pour entière une vidéo sans son début.
- `404` ou `409` qui reste après avoir recréé les dossiers : l'ordinateur n'a plus où écrire (disque débranché). Le téléphone le traite comme muet, et réessaie vite.
- Le nom demandé doit être le nom exact (majuscules, pas de nom court de Windows), sinon `403` (depuis 1.5.1).

## 9. Prévenir le téléphone à tout moment (ordinateur 1.5.0 et suivants)
Norme « Web Push » (RFC 8030, 8291 et 8292), par le canal de Google déjà ouvert sur le téléphone.

1. `HEAD` → en-tête `X-Temoin-Avis` : clé publique de l'ordinateur pour ses avis. Le téléphone demande à Android une adresse d'avis valable pour cette seule clé.
2. `PUT Temoin/avis-telephone.json` : `{ "url", "p256dh", "auth" }`. Rangé dans les réglages de l'ordinateur, jamais avec les vidéos. **Seules les adresses `https://fcm.googleapis.com/` sont acceptées** : un téléphone volé ne peut pas faire écrire l'ordinateur ailleurs. Dix téléphones au plus, le plus ancien laisse sa place.
3. Une vidéo quitte l'ordinateur : il envoie, chiffrées pour ce téléphone, les **marques** des prises disparues (début du SHA-256 de leur nom). Le téléphone reconnaît les siennes, et lui seul prévient. Un autre appareil n'apprend que leur nombre. « Changer le mot de passe de réception » oublie toutes les adresses. Dossier de réception introuvable (disque débranché) : rien n'est annoncé.
4. Google répond 404 ou 410 : cette adresse n'existe plus, elle est oubliée. Pas de réseau : l'avis attend et repart, sept jours au plus ; il est abandonné si la vidéo est revenue entre-temps. Google peut aussi le retarder : Témoin ouvert, le téléphone demande à l'ordinateur avant de le croire.
5. Le téléphone redonne son adresse à chaque ouverture, jamais fermé. Avis reçu ou ouverture : une même vidéo n'est annoncée qu'une fois.

Le message ne commande rien : il ne peut que retirer « à l'abri » d'une vidéo. Au pire, elle est renvoyée pour rien.

## 10. Ce que le téléphone garde de l'ordinateur
Le code, dans l'espace privé de l'application, hors de toute sauvegarde. Il permet d'ajouter des vidéos, jamais d'en lire, d'en modifier ni d'en effacer.
