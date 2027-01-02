# Témoin : cahier des charges de la première version (V1)

Établi le 23/12/2026. Les décisions de la section 9 ont été prises par la personne qui dirige le projet.

## 1. La promesse

> **J'appuie, ça filme, et la vidéo est déjà à l'abri ailleurs.**

Une fonction qui ne sert pas cette phrase n'entre pas dans la V1.

## 2. Pour qui

Une personne sans connaissances techniques, avec un téléphone Android 11 ou plus récent et un ordinateur Windows à elle. Elle filme une scène dont elle est témoin ou victime.
Premiers utilisateurs : la personne qui dirige le projet et ses proches.
**Matériel de référence**, sur lequel chaque étape est validée : Samsung Galaxy S25 Ultra (Android 17, One UI 9.0) et un ordinateur Windows souvent allumé.

## 3. Ce que fait la V1

| N° | Exigence | Réussie quand… |
|---|---|---|
| F1 | Filmer avec la caméra arrière ou avant, choisie avant la prise, son compris, téléphone droit ou couché | l'image est dans le bon sens et sans déformation, à l'écran comme sur l'ordinateur, et le son calé |
| F2 | Continuer écran éteint | la vidéo va jusqu'au bout |
| F3 | Lancer en un geste, même téléphone verrouillé, toujours avec la caméra arrière | 5 départs sur 5, en moins de 3 secondes |
| F4 | Arrêter par un appui long, pour éviter les erreurs | un appui court n'arrête rien et l'explique |
| F5 | Relier l'ordinateur en scannant un QR code | aucune adresse à taper |
| F6 | Envoyer pendant la prise | téléphone éteint de force : il manque moins de 10 secondes |
| F7 | Rattraper tout seul après une coupure ou un redémarrage | rien à toucher, rien ne manque |
| F8 | Marcher aussi dans la rue, en 4G ou 5G | une copie légère arrive pendant la prise, la haute qualité ensuite |
| F9 | Une seule vidéo par prise sur l'ordinateur | un double-clic suffit pour la lire |
| F10 | Dire clairement si la vidéo est à l'abri | la personne répond juste sans aide |
| F11 | Retrouver ses vidéos, les lire, les retirer du téléphone | seules les vidéos de Témoin sont touchées ; la seule copie ne se retire qu'avec l'empreinte digitale, ou le code qui la remplace (D25) |
| F12 | Protéger l'arrêt par un code, si on le souhaite. Le créer ou le changer demande l'empreinte digitale, lue par le téléphone | un mauvais code n'arrête rien ; l'empreinte digitale peut remplacer le code à chaque arrêt, donc aussi quand il est oublié (D23) |
| F13 | Fournir un fichier de diagnostic à chaque utilisation (section 6) | un bouton suffit pour le partager, même après une panne |

Par défaut : 1080p, 30 images par seconde, envoi par morceaux de 2 secondes, copie légère en 720p. La vidéo du téléphone n'a pas d'autre qualité ; seul ce qui part en 4G ou 5G se choisit (D17).

## 4. Ce que la V1 ne fait pas

Rien n'est jeté : tout est dans la liste d'attente de `ETAPES.md`.
Faux arrêt, changement de caméra pendant la prise, deux caméras à la fois, direct, NAS, Google Drive, S3, alerte aux proches, horodatage certifié, profils, réglages de caméra, commande vocale, logiciel pour Mac et Linux, iPhone.

## 5. Les écrans

| Écran | Son seul but | Contenu |
|---|---|---|
| Filmer | filmer, et savoir si c'est sauvé | image de la caméra, bouton rouge, avant/arrière, **une** phrase d'état, accès aux deux autres écrans. Pendant la prise, seuls restent l'image, l'état, la durée et l'arrêt |
| Mes vidéos | retrouver | date, durée, image, un état, « Lire », « Retirer du téléphone » |
| Réglages | relier et régler | mon ordinateur (état, vérifier, retirer), bouton rapide, vibration, code d'arrêt, partager le diagnostic, aide |
| Premier lancement | être prêt en une fois | quatre pages : autorisations, relier l'ordinateur, vidéo d'essai de 5 secondes « bien arrivée », bouton rapide (D24) |
| Aide, dans Réglages | répondre seul à ses questions | les trois signes « à l'abri », retrouver ses vidéos sur l'ordinateur, revoir les quatre pages, ce que Témoin ne peut pas faire |

La phrase d'état, pendant la prise, est l'une de celles-ci :
- vert : « 1 min 12 s déjà à l'abri » (choix du 01/01/2027 : « jusqu'à 01:12 » se lisait comme une heure) ;
- orange : « Pas de réseau : gardé sur ce téléphone, partira tout seul » ; « L'ordinateur ne répond pas : gardé sur ce téléphone, partira tout seul » quand le réseau, lui, est là ; « Envoi en retard : 12 s déjà à l'abri » à partir de 15 secondes de retard ;
- rouge : « Attention : rien n'est envoyé », ou « Ordinateur plein : gardé sur ce téléphone seulement ».

Un incident de caméra ou de son passe devant. Sans micro : « Sans son : 1 min 12 s déjà à l'abri ».

Avant la prise, elle est vide si tout va bien, et ne parle que d'un problème : « Aucun ordinateur relié : reliez-le dans Réglages », « L'ordinateur ne répond pas : la vidéo attendra sur ce téléphone ». Une alerte rouge qui se répare se touche, et mène à Réglages, ou aux réglages du téléphone pour le micro. Pendant une prise, aucune ne se touche (D9).
Après l'arrêt, on reste sur Filmer, prêt à recommencer. La phrase dit « Dernière vidéo : envoi en cours, gardez le téléphone allumé », puis « Dernière vidéo : à l'abri » pendant quelques secondes. En 4G ou 5G : « Dernière vidéo : à l'abri en copie légère. La haute qualité partira en Wi-Fi. », ou « La haute qualité suit. » si elle n'attend pas.

**Dehors, en 4G ou 5G**, dans Réglages : une phrase et une seule chose à faire à la fois. Installer Tailscale, l'ouvrir, lire à nouveau le code de l'ordinateur, puis « Prêt pour dehors ». « Choisir ce qui part » ouvre un écran à part : trois choix, la taille de la copie légère, et ce que coûte une minute de vidéo (D17).

**Filmer en un geste** (décision D18), dans Réglages, « Bouton rapide » : ajouter « Filmer » au volet rapide, ou créer l'icône « Filmer » à donner à une touche du téléphone. Téléphone verrouillé, on voit l'image et la phrase d'état ; « Mes vidéos » et « Réglages » demandent le code du téléphone.
Menaces : S2, téléphone pris verrouillé, et S5, autre application qui voudrait faire filmer. La personne voit la demande de code d'Android, ou Témoin ouvert mais immobile. Composants d'Android : `showWhenLocked`, `KeyguardManager`, `TileService`, et l'origine de la demande, `getReferrer`. Essai : étape 5. Limites : après un redémarrage, déverrouiller une première fois ; quelqu'un qui tient le téléphone verrouillé peut filmer, et arrêter une prise lancée en un geste.

**Rien par-dessus Témoin** (demande du 28/12/2026). Menace S5 : une autre application, autorisée à s'afficher par-dessus les autres, dessine un faux écran percé d'un trou pour faire toucher le bouton rouge, ou voir un code. La personne voit simplement Témoin, sans rien devant ; les bulles d'autres applications disparaissent le temps qu'il est ouvert. Composant d'Android : `setHideOverlayWindows`. Essai : `AnotherAppTest.aFakeScreenOverTemoinIsErased`. Limite : Android 11 ne sait pas le faire ; seul un toucher qui traverse le faux écran y est refusé.

**Supprimer une vidéo** (décision D15). L'application dit où est l'autre copie, ou « C'est la seule copie », puis demande toujours l'empreinte. Si elle n'est pas lue : **le code d'arrêt de Témoin dès qu'il en existe un**, sinon le code du téléphone (décision D25).
Menace : téléphone pris par quelqu'un, qui peut connaître le code du téléphone, ou geste trop rapide. La personne voit « Tapez votre code d'arrêt », combien de vidéos partiront, et « Garder ». Composants : `BiometricPrompt` d'Android et le clavier du code d'arrêt. Essai : étape 7, « étape 7, essai 2 ». Limites : désinstaller l'application reste possible sans empreinte ; sans code d'arrêt, le code du téléphone suffit ; comme pour l'arrêt, qui connaît le code du téléphone peut ajouter son propre doigt dans les réglages d'Android, puis supprimer avec, et c'est aussi le recours de la personne.

**Protéger l'arrêt par un code** (décision D23), dans Réglages, « Code d'arrêt ». L'appui long demande l'empreinte ; le clavier attend dessous, pour le doigt absent, refusé ou mal lu (« Taper mon code »). L'image continue d'être filmée.
Menace : S6, quelqu'un de pressé qui a le téléphone en main. La personne voit « Mauvais code » et « La vidéo continue », puis le temps à attendre ; si l'image ou le son est coupé, le clavier le dit à la place. Le clavier ne se laisse ni capturer ni partager (S5, `FLAG_SECURE`). Composants d'Android : `BiometricPrompt`, `PBKDF2WithHmacSHA256`. Essai : étape 6. Limites : éteindre le téléphone ou forcer l'arrêt de Témoin termine toujours la vidéo, ce qui est déjà parti reste à l'abri ; quelqu'un qui connaît le code du téléphone peut ajouter son propre doigt dans les réglages d'Android, puis arrêter avec ; c'est aussi le recours de la personne, code oublié et doigt illisible ; ouvrir l'appareil photo, même téléphone verrouillé, coupe l'image tant qu'il reste ouvert ; sur un téléphone dont Android juge la reconnaissance du visage aussi sûre que l'empreinte (certains Pixel ; a priori pas le Galaxy), le visage de la personne arrête aussi.

**Mes vidéos**, un état par vidéo, toujours avec les mots « à l'abri » pour qu'un proche réponde sans aide (F10) : « À l'abri sur mon ordinateur » (bouclier vert) ; « À l'abri en copie légère, la suite en Wi-Fi » ; « Pas encore à l'abri : partira toute seule » (horloge orange) ; « Pas à l'abri : sur ce téléphone seulement », ou « Pas à l'abri : reliez à nouveau l'ordinateur » quand il refuse ce téléphone ou n'est plus le même (triangle rouge). Filmer emploie les mêmes signes pour la dernière vidéo.

**Règles d'écriture.** Une action principale et 25 mots d'explication au plus par écran, sauf Aide. Aucun « bientôt ». Aucun code d'erreur : dire la conséquence, puis quoi faire. Aucun réglage à deux endroits.
**Mots choisis.** Vidéo, à l'abri, mon ordinateur, copie légère, haute qualité, bouton rapide.
**Mots interdits à l'écran.** Morceau, manifeste, certificat, HTTP, H.264, HEVC, destination, WebDAV, horodatage.

## 6. Le fichier de diagnostic

À chaque utilisation, l'application écrit un fichier texte qui raconte ce qui s'est passé. La personne le joint à la conversation ; l'assistant le lit avant de corriger ou de continuer.

- **Écrit au fur et à mesure**, pour rester lisible si l'application plante ou si le téléphone s'éteint. Au lancement suivant, l'application y ajoute la raison d'arrêt donnée par Android.
- **Contenu :** version de l'application, modèle et version d'Android, heure de chaque événement, délai entre l'appui et la première image, images et sons perdus, orientation, changements de réseau, retard d'envoi, reprises, batterie, température, place libre, erreurs complètes.
- **Jamais dedans :** image, son, position, mot de passe, code, clé, nom de réseau Wi-Fi, adresse, numéro de téléphone, contact. Un test automatique le vérifie.
- **Rien n'est envoyé tout seul.** Un bouton « Partager le diagnostic », dans Réglages et sur chaque vidéo. Le fichier est lisible avant le partage. Les 20 derniers sont gardés.
- **Toujours actif dans les versions d'essai.** Dans la version finale, il reste sur le téléphone et chacun peut le couper, dans Réglages : ce qui était écrit est alors effacé.
- Les fichiers reçus ne sont jamais déposés dans le dépôt, qui est public.

## 7. La sécurité

« Contre tous les types d'attaques » n'est réalisable par aucune application. On s'engage sur une liste fermée, vérifiable.

| N° | Situation | Ce que la V1 garantit |
|---|---|---|
| S1 | Téléphone arraché, cassé ou éteint pendant la prise | ce qui est marqué « à l'abri » est sur l'ordinateur et lisible |
| S2 | Téléphone pris par quelqu'un | il ne permet ni de lire, ni de modifier, ni d'effacer ce qui est arrivé sur l'ordinateur |
| S3 | Wi-Fi ou réseau hostile | personne ne lit l'envoi ; un faux ordinateur est refusé et rien ne lui est envoyé |
| S4 | Fausse mise à jour de l'application | Android la refuse |
| S5 | Autre application du téléphone | elle ne peut ni lire les vidéos, ni lancer une prise |
| S6 | Quelqu'un de pressé veut arrêter la prise | un appui simple n'arrête rien, et le code est demandé s'il a été créé |

**Ce que l'application ne promet pas**, écrit dans l'application et sur la page de téléchargement :
- empêcher d'éteindre le téléphone, de forcer l'arrêt de l'application ou de lui prendre la caméra en ouvrant l'appareil photo : le code d'arrêt n'y peut rien ;
- sauver les secondes pas encore envoyées, ni envoyer sans réseau ;
- distinguer le voleur du téléphone tant que l'ordinateur n'a encore fait aucune vidéo de la prise, moins de deux minutes après la coupure : les dernières secondes, si seule leur copie légère était arrivée, peuvent alors être recouvertes par de fausses images dans « Videos ». Les vraies restent dans le dossier d'origine, « Temoin » ;
- cacher qu'on filme : le point vert et la notification d'Android restent visibles ;
- protéger les vidéos encore présentes sur un téléphone pris déverrouillé ;
- protéger un ordinateur volé : activer le chiffrement du disque de Windows ;
- résister à un téléphone piraté en profondeur ;
- prouver que la scène est vraie, ni garantir une valeur devant un tribunal.

**Vérifications, sans dépenser :** analyse automatique du code et alertes sur les bibliothèques (gratuites sur GitHub pour un dépôt public), page publique des menaces et des limites, moyen privé de signaler une faille, accord manuel avant chaque signature.
Après la V1 : compilation reproductible, puis demande de relecture à des personnes extérieures. Jusque-là, l'application affiche « Version non vérifiée par un tiers ».

## 8. Contraintes

- Libre et gratuite, licence MPL-2.0. Aucun service payant, aucun compte Témoin, aucun mouchard.
- Hors de la maison, la liaison passe par Tailscale : gratuit, mais c'est un compte à créer, sur le téléphone et sur l'ordinateur.
- L'ordinateur doit être allumé. Sinon, la vidéo attend sur le téléphone, et l'application le dit.
- Nom et logo conservés. Le logo actuel est un rond rouge sur fond sombre.

## 9. Les décisions, prises les 23 et 24/12/2026

| N° | Question | Décision |
|---|---|---|
| D1 | Pour qui est la V1 ? | La personne qui dirige le projet et ses proches |
| D2 | Où arrivent les vidéos ? | Son ordinateur. **Windows seulement** pour l'instant |
| D3 | Qui peut lire les vidéos arrivées ? | Lisibles chez soi. Chiffrement obligatoire le jour où un cloud est ajouté. Remplace la réponse 23B du premier questionnaire |
| D4 | Que sort-on de la V1 ? | La liste de la section 4. Le code d'arrêt **reste** dans la V1 |
| D5 | Comment valide-t-on ? | Un essai sur le téléphone à chaque étape, **et** le fichier de diagnostic lu avant de continuer |
| D6 | Peut-on changer de caméra pendant la prise ? | Non : on la choisit avant de filmer. Une prise donne donc toujours une seule vidéo (24/12/2026) |
| D7 | Nouveau dépôt ou même dépôt ? | Même dépôt, nouveau dossier. Choix laissé à l'assistant (24/12/2026) |
| D8 | Quelles versions d'Android ? | D'Android 11 à la plus récente (24/12/2026) |
| D9 | Que voit-on pendant la prise ? | L'image, l'état, la durée et le bouton d'arrêt, rien d'autre (24/12/2026) |
| D10 | Où arrive-t-on après l'arrêt ? | Sur Filmer, prêt à recommencer (24/12/2026) |
| D11 | Quelles couleurs ? | Fond sombre partout (24/12/2026) |
| D12 | Que dit la phrase d'état avant la prise ? | Rien si tout va bien (24/12/2026) |
| D13 | Peut-on retirer une vidéo pas encore à l'abri ? | Oui, avec l'empreinte digitale (24/12/2026) |
| D14 | Quand Témoin peut-il tourner sans être ouvert ? | **Seulement s'il reste une vidéo à envoyer** (demande du 25/12/2026, pour la batterie). Sinon, ni activité ni réseau. S'il en reste une : tous les quarts d'heure pendant 2 heures, puis toutes les heures, 30 secondes au plus si l'ordinateur ne répond pas |
| D15 | Comment supprimer une vidéo ? (dix réponses du 25/12/2026 ; remplace D13) | **Téléphone :** confirmation qui dit où est l'autre copie, puis empreinte **toujours**, ou code du téléphone ; aucune trace dans « Mes vidéos ». « Tout supprimer » propose « celles à l'abri » ou « absolument toutes », avec le nombre de copies uniques. **Ordinateur :** sélection ou tout, une case à cocher, puis Corbeille de Windows, ou dossier « Supprimees » à côté des vidéos si la corbeille risque d'effacer pour de bon (clé USB, réseau, trop gros) ; avertissement rouge si c'est la seule copie connue. Le téléphone l'apprend **à l'ouverture**, par une notification, et propose « Renvoyer » |
| D16 | Comment prévenir le téléphone à tout moment sans user la batterie ? (demande du 26/12/2026 ; remplace « à l'ouverture » de D15) | Par le canal de notification que Google garde déjà ouvert sur le téléphone : Témoin ne tourne pas et n'est réveillé que s'il y a quelque chose à dire. Message **chiffré de bout en bout**, sans nom de vidéo ; Google voit seulement qu'un message passe, et quand. Ni compte, ni clé, ni prix. Écartés : regarder tous les quarts d'heure (lent, réveils inutiles), rester à l'écoute (batterie). Sans les services Google : à l'ouverture, comme avant |
| D17 | Que laisser partir en 4G ou 5G ? (demande du 27/12/2026) | Au choix, dans Réglages : **copie légère, puis haute qualité en Wi-Fi** (au départ, le moins cher) ; copie légère, puis haute qualité sans attendre le Wi-Fi ; haute qualité seulement, sans copie légère. Dans le deuxième cas, la haute qualité part **quand la prise est finie** : pendant qu'on filme, tout le réseau va à la copie légère, qui met les dernières secondes à l'abri. Copie légère en **720p** au départ, ou 360p. L'écran dit le prix d'une minute. Le choix vaut aussitôt, même pour les vidéos qui attendent déjà. « Renvoyer » attend toujours le Wi-Fi : la vidéo part d'un bloc et repartirait de zéro à chaque coupure. En Wi-Fi tout part comme avant, mais « haute qualité seulement » se passe aussi de la copie légère qui y rattrapait un réseau faible |
| D18 | Quel geste, et que voit-on téléphone verrouillé ? (réponses du 28/12/2026) | **Volet rapide**, et une icône « Filmer » facultative, à donner à la touche latérale, à la touche Bixby (Galaxy S10) ou aux raccourcis de l'écran verrouillé. Un seul mécanisme pour tous les téléphones ; un bouton qui ne filme pas vraiment sur le Galaxy ne sera pas proposé. **Vibration** : courte quand la première image est enregistrée, longue si rien n'est filmé, ou si la prise s'arrête seule (téléphone plein), même en mode silencieux. Jamais ouvert pendant des mois, Témoin perdrait la caméra : l'écran « Bouton rapide » propose de l'empêcher. Par-dessus l'écran verrouillé, une fenêtre à part : l'image, l'état et l'arrêt, puis prêt à refilmer. « Mes vidéos » et « Réglages » demandent le code du téléphone (S2). L'icône ne filme aussitôt que si le téléphone lui-même l'ouvre (S5) ; sinon, Témoin s'ouvre, prêt à filmer |
| D19 | Qui peut changer d'ordinateur ? (relecture de sécurité demandée le 28/12/2026) | **Seulement la personne, avec son empreinte ou le code du téléphone** (le code d'arrêt s'il existe : D26). Même pour le premier, et même pour relire le code du sien : un faux code couperait l'envoi. Un autre que le sien : « C'est un autre ordinateur que le vôtre », puis l'empreinte. « Retirer » la demande aussi. Sans verrouillage sur le téléphone, la confirmation à l'écran suffit |
| D20 | Que devient une vidéo déjà faite sur l'ordinateur quand autre chose arrive sous le nom de sa prise ? (même relecture) | **Elle ne disparaît jamais du dossier Videos, et garde son nom**, sauf si la nouvelle contient tout ce qu'elle montrait. Sinon la nouvelle va à côté, « arrivee ensuite ». Conséquence acceptée : après une longue coupure en pleine prise, la copie légère d'avant peut rester à côté de la vidéo complète. Pour les prises ordinaires, le téléphone annonce sa haute qualité avant d'envoyer la copie légère : une seule vidéo. Une vidéo faite par une version d'avant la 1.5.1, dont le contenu n'est pas noté, n'est jamais remplacée : si sa suite arrive après la mise à jour, il y a deux vidéos ; si la prise avait été interrompue, elle peut passer à côté, sous un autre nom. Une vidéo entière envoyée seule (« Renvoyer ») ne remplace jamais une copie légère : rien ne prouve qu'elle la contient. Limite : voir la partie 7 |
| D21 | Que faire quand le téléphone est presque plein ? (même relecture) | Ordinateur relié : **filmer jusqu'au bout**, la vidéo part par morceaux. S'il ne reste pas la place d'en faire une seule sur le téléphone, elle est montrée « pas encore terminée » et se finit une fois la place faite. Tant que tout n'est pas arrivé sur l'ordinateur, il doit rester de quoi filmer après elle (quatre fois sa taille, 1 Go au plus), et elle s'interrompt dès qu'une prise commence. Sans ordinateur : s'arrêter tant qu'il reste cette place |
| D22 | Quand le téléphone vibre-t-il ? (demande du 29/12/2026 ; complète D18) | Au choix, dans Réglages : **toujours**, **seulement en cas de problème**, ou **jamais**. Pour toute prise, lancée dans Témoin ou par le bouton rapide (essai du 29/12/2026) : courte quand la première image est enregistrée et quand la personne arrête, longue si rien n'est filmé, **deux fois si la vidéo est terminée et gardée, mais ne part pas vers l'ordinateur** (éteint, injoignable, plein, ou pas de réseau ; essai du 01/01/2027). L'envoi doit être arrêté depuis 12 s, prise comprise : il reprend souvent seul, par un autre réseau. Rien pour un envoi simplement en train de finir, une copie légère déjà arrivée, ou sans ordinateur relié. Demander le code ne vibre pas : la vidéo continue. « Jamais » a un prix, écrit sous le choix : un départ raté ne se voit que sur l'écran. Le diagnostic note chaque vibration, même tue |
| D23 | Quel code pour arrêter, et s'il est oublié ? (réponses du 29/12/2026) | **De 4 à 8 chiffres, propres à Témoin**, et **l'empreinte demandée d'abord** à chaque arrêt, le code ensuite si elle n'est pas lue (essai du 29/12/2026). Cinq essais libres, puis une attente qui grandit : 30 s, 1, 2, 4, puis 5 min au plus ; l'empreinte reste possible pendant ce temps. **Le code du téléphone n'arrête jamais la vidéo** (choix du 29/12/2026, après essai d'un secours par ce code) : un proche peut le connaître. Créer, changer ou retirer le code suit la même règle ; téléphone sans empreinte enregistrée : pas de code possible. Le code n'est jamais écrit en clair, ni noté au diagnostic |
| D24 | Comment se passe le premier lancement ? (étape 7, 29/12/2026) | **Quatre pages, chacune avec une seule chose à faire**, que l'on peut passer. Sans ordinateur relié, la vidéo d'essai est sautée : elle n'aurait nulle part où arriver. Elle s'arrête d'elle-même après 5 secondes, ne peut arrêter aucune autre prise (S6), et reste dans « Mes vidéos ». **Une mise à jour ne montre jamais ces pages à qui se sert déjà de Témoin** ; elles se revoient depuis Réglages, « Aide ». Une vraie prise, même faite par le bouton rapide sans ouvrir Témoin, les ferme pour de bon ; toucher le bouton rapide pendant la vidéo d'essai en fait une vraie prise, qui ne s'arrête plus seule. « Pas encore installé ? M'envoyer le lien » ouvre le partage d'Android avec l'adresse de la page, rien de plus |
| D25 | Quel code pour supprimer, quand l'empreinte n'est pas lue ? (essai du 01/01/2027 ; complète D15) | **Le code d'arrêt de Témoin, à la place du code du téléphone, dès qu'il existe** : un proche peut connaître celui du téléphone (même raison que D23). Même clavier, mêmes essais comptés ensemble, même attente qui grandit. Sans code d'arrêt, le code du téléphone reste demandé, **même lecteur bloqué** : le Galaxy répondait alors « erreur 7 » sans rien proposer, et neuf suppressions de suite ont été refusées. Écartés : les deux codes au choix (le proche passerait), le code du téléphone seul. Changer d'ordinateur : D26 |
| D26 | Quel code pour changer d'ordinateur ? (réponse du 02/01/2027 ; complète D19) | **Comme pour supprimer : l'empreinte, sinon le code d'arrêt dès qu'il existe**, jamais le code du téléphone. Relier, relire le code du sien, remplacer et retirer. Qui connaît le code du téléphone enverrait sinon toutes les vidéos suivantes chez lui. Une seule et même demande pour les deux (`OwnerAsk`). Sans code d'arrêt, rien ne change (D19) |

Logo : gardé tel quel, seulement adapté aux formes d'icônes d'Android.

## 10. Technique

- **D'Android 11 à la version la plus récente** (Android 17 aujourd'hui). Chaque étape est essayée sur émulateur aux deux bouts. Pour descendre plus bas : l'enregistrement demande au moins Android 9 ou 10, l'empreinte digitale serait alors à passer par la bibliothèque `androidx.biometric`. L'étape 6 garde le composant d'Android, déjà éprouvé sur le Galaxy et suffisant dès Android 11.
- Android seul, en Kotlin et Jetpack Compose. Modules et règles dans `CLAUDE.md`.
- **Le logiciel d'ordinateur (1.3.1 au départ, 1.5.1 aujourd'hui), version Windows, est gardé tel quel pendant la V1**, sauf la suppression des vidéos (D15), l'avis au téléphone (D16), demandés par la personne, et à l'étape 4 deux règles sur la copie légère. On ne refait qu'un côté à la fois. L'échange entre les deux est écrit dans un document et dans le module `contrat`.
- **Le moteur actuel est repris** (prise de vue, découpage, envoi, assemblage) : il a réussi l'essai réel de l'étape 0. Les écrans, les réglages et l'état de l'application sont refaits.
- Pendant la construction, l'application s'appelle `org.temoin.essai` : elle s'installe **à côté** de la 0.9.1 sans toucher à ses vidéos. Le nom définitif `org.temoin` et la clé de signature actuelle reviennent à la V1 acceptée.
- **Même dépôt GitHub**, nouveau dossier `temoin/`. La clé de signature, son réglage et l'historique y sont déjà.
