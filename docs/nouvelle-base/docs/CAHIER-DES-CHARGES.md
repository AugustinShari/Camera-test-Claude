# Témoin : cahier des charges de la première version (V1)

Proposition du 23/12/2026. Les cinq décisions de la section 9 sont à confirmer avant tout code.

## 1. La promesse

> **J'appuie, ça filme, et la vidéo est déjà à l'abri ailleurs.**

Une fonction qui ne sert pas cette phrase n'entre pas dans la V1.

## 2. Pour qui

Une personne sans connaissances techniques, avec un téléphone Android 11 ou plus récent et un ordinateur à elle. Elle filme une scène dont elle est témoin ou victime.
Premiers utilisateurs : la personne qui dirige le projet et deux ou trois proches.

## 3. Ce que fait la V1

| N° | Exigence | Réussie quand… |
|---|---|---|
| F1 | Filmer avec la caméra arrière ou avant, son compris, téléphone droit ou couché | l'image est dans le bon sens et le son calé, du début à la fin |
| F2 | Continuer écran éteint | la vidéo va jusqu'au bout |
| F3 | Lancer en un geste, même téléphone verrouillé | 5 départs sur 5, en moins de 3 secondes |
| F4 | Arrêter par un appui long, pour éviter les erreurs | un appui court n'arrête rien et l'explique |
| F5 | Relier l'ordinateur en scannant un QR code | aucune adresse à taper |
| F6 | Envoyer pendant la prise | téléphone éteint de force : il manque moins de 10 secondes |
| F7 | Rattraper tout seul après une coupure ou un redémarrage | rien à toucher, rien ne manque |
| F8 | Marcher aussi dans la rue, en 4G ou 5G | une copie légère arrive pendant la prise, la haute qualité ensuite |
| F9 | Une seule vidéo par prise sur l'ordinateur | un double-clic suffit pour la lire |
| F10 | Dire clairement si la vidéo est à l'abri | la personne répond juste sans aide |
| F11 | Retrouver ses vidéos, les lire, les retirer du téléphone | seules les vidéos de Témoin sont touchées |

Par défaut : 1080p, 30 images par seconde. La V1 ne propose pas d'autre qualité.

## 4. Ce que la V1 ne fait pas

Rien n'est jeté : tout est dans la liste d'attente de `ETAPES.md`.
Code d'arrêt, faux arrêt, deux caméras à la fois, direct, NAS, Google Drive, S3, alerte aux proches, horodatage certifié, profils, réglages de caméra, commande vocale, iPhone.

## 5. Les écrans

| Écran | Son seul but | Contenu |
|---|---|---|
| Filmer | filmer, et savoir si c'est sauvé | image de la caméra, bouton rouge, avant/arrière, **une** phrase d'état, accès aux deux autres écrans |
| Mes vidéos | retrouver | date, durée, image, un état, « Lire », « Retirer du téléphone » |
| Réglages | relier et régler | mon ordinateur (état, vérifier, retirer), bouton rapide, aide |
| Premier lancement | être prêt en une fois | quatre pages : autorisations, relier l'ordinateur, vidéo d'essai de 5 secondes « bien arrivée », bouton rapide |

La phrase d'état, pendant la prise, est l'une de celles-ci :
- vert : « À l'abri jusqu'à 01:12 » ;
- orange : « Pas de réseau : gardé sur ce téléphone, partira tout seul » ;
- rouge : « Attention : rien n'est envoyé ».

**Règles d'écriture.** Une action principale et 25 mots d'explication au plus par écran. Aucun « bientôt ». Aucun code d'erreur : dire la conséquence, puis quoi faire. Aucun réglage à deux endroits.
**Mots choisis.** Vidéo, à l'abri, mon ordinateur, copie légère, haute qualité, bouton rapide.
**Mots interdits à l'écran.** Morceau, manifeste, certificat, HTTP, H.264, HEVC, destination, WebDAV, horodatage.

## 6. La sécurité

« Contre tous les types d'attaques » n'est réalisable par aucune application. On s'engage sur une liste fermée, vérifiable.

| N° | Situation | Ce que la V1 garantit |
|---|---|---|
| S1 | Téléphone arraché, cassé ou éteint pendant la prise | ce qui est marqué « à l'abri » est sur l'ordinateur et lisible |
| S2 | Téléphone pris par quelqu'un | il ne permet ni de lire, ni de modifier, ni d'effacer ce qui est arrivé sur l'ordinateur |
| S3 | Wi-Fi ou réseau hostile | personne ne lit l'envoi ; un faux ordinateur est refusé et rien ne lui est envoyé |
| S4 | Fausse mise à jour de l'application | Android la refuse |
| S5 | Autre application du téléphone | elle ne peut ni lire les vidéos, ni lancer une prise |

**Ce que l'application ne promet pas**, écrit dans l'application et sur la page de téléchargement :
- empêcher d'éteindre le téléphone ou de forcer l'arrêt de l'application ;
- sauver les secondes pas encore envoyées, ni envoyer sans réseau ;
- cacher qu'on filme : le point vert et la notification d'Android restent visibles ;
- protéger les vidéos encore présentes sur un téléphone pris déverrouillé ;
- protéger un ordinateur volé : activer BitLocker (Windows) ou FileVault (Mac) ;
- résister à un téléphone piraté en profondeur ;
- prouver que la scène est vraie, ni garantir une valeur devant un tribunal.

**Vérifications, sans dépenser :** analyse automatique du code et alertes sur les bibliothèques (gratuites sur GitHub pour un dépôt public), page publique des menaces et des limites, moyen privé de signaler une faille, accord manuel avant chaque signature.
Après la V1 : compilation reproductible, puis demande de relecture à des personnes extérieures. Jusque-là, l'application affiche « Version non vérifiée par un tiers ».

## 7. Contraintes

- Libre et gratuite, licence MPL-2.0. Aucun service payant, aucun compte Témoin, aucun mouchard.
- Hors de la maison, la liaison passe par Tailscale : gratuit, mais c'est un compte à créer, sur le téléphone et sur l'ordinateur.
- L'ordinateur doit être allumé. Sinon, la vidéo attend sur le téléphone, et l'application le dit.
- Nom et logo conservés. Le logo actuel est un rond rouge sur fond sombre.

## 8. Technique

- Android seul, en Kotlin et Jetpack Compose. Modules et règles dans `CLAUDE.md`.
- **Le logiciel d'ordinateur actuel (1.3.1) est gardé tel quel pendant la V1.** On ne refait qu'un côté à la fois. L'échange entre les deux est écrit dans un document et dans le module `contrat`.
- Caméra : reprendre le code actuel allégé. Remplacement par la bibliothèque CameraX seulement si l'étape 1 échoue sur le téléphone.
- Pendant la construction, l'application s'appelle `org.temoin.essai` : elle s'installe **à côté** de la 0.9.1 sans toucher à ses vidéos. Le nom définitif `org.temoin` et la clé de signature actuelle reviennent à la V1 acceptée.

## 9. Les cinq décisions

| N° | Question | Réponse conseillée, retenue par défaut | Confirmée ? |
|---|---|---|---|
| D1 | Pour qui est la V1 ? | Vous et quelques proches | |
| D2 | Où arrivent les vidéos ? | Votre ordinateur, puis un récepteur sur le NAS en V2 | |
| D3 | Qui peut lire les vidéos arrivées ? | Lisibles chez vous ; chiffrement obligatoire le jour où un cloud est ajouté (revient sur la réponse 23B) | |
| D4 | Que sort-on de la V1 ? | Toute la liste de la section 4 ; le code d'arrêt est la première fonction de la V2 | |
| D5 | Comment valide-t-on ? | Un essai de 10 à 15 minutes sur votre téléphone à chaque étape | |
