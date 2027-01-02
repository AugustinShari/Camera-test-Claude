# Étapes, essais et validations

Une étape s'ouvre quand la précédente porte « validé ». Un essai raté se corrige avant tout ajout.
Matériel de référence : Samsung Galaxy S25 Ultra (Android 17, One UI 9.0) et ordinateur Windows.

**Après chaque essai**, à partir de l'étape 1 : Réglages › « Partager le diagnostic », puis joindre le fichier à la conversation. À partir de l'étape 2, joindre aussi `journal-reception.txt`, qui se trouve sur l'ordinateur dans le dossier de la vidéo (il contient l'adresse réseau interne du téléphone : ne pas le publier). L'assistant les lit avant de corriger ou de proposer la suite.

## V1

### Étape 0 : savoir d'où l'on part *(validée le 24/12/2026)*
Les décisions sont prises, l'essai de la 0.9.1 est fait, la maquette des écrans est validée : https://claude.ai/artifact/AR3ejspkzStMqnCndqyqqn (privée).

**Résultats de la 0.9.1, le 24/12/2026, sur Galaxy S25 Ultra (Android 17, One UI 9.0) et ordinateur Windows**

| N° | Essai | Résultat |
|---|---|---|
| 1 | Téléphone droit, puis couché | ✅ La vidéo est bonne. ❌ Couché : l'aperçu est étiré sur le téléphone, et la vidéo ne se lit pas à l'horizontale sur l'ordinateur |
| 2 | Relier l'ordinateur, filmer | ✅ Liaison par QR code. ✅ Continue téléphone verrouillé. ✅ Vidéo entière sur l'ordinateur. 🟡 Envoi **pendant** la prise très probable, voir ci-dessous. Extinction forcée non essayée |
| 3 | Mode avion | ✅ Filme, puis tout arrive une fois le réseau revenu |
| 4 | Écran verrouillé ou assombri | ✅ Filme toujours |
| 5 | Tuile, téléphone verrouillé | Pas encore essayé |

**Ce que disent les fichiers de l'ordinateur** (8 prises, toutes complètes, aucun morceau manquant ni abîmé)

| Prise du 24/12 | Durée | Taille | Vidéo prête après la fin |
|---|---|---|---|
| 08:34 | 81 s | 64 Mo | 3,6 s |
| 08:36 | 35 s | 27 Mo | 2,1 s |
| 08:39 | 49 s | 39 Mo | 2,5 s |
| 08:41 | 53 s | 42 Mo | 3,2 s |

- Tout envoyer après la fin demanderait plus de 100 Mbit/s, assemblage compris. C'est possible en très bon Wi-Fi : indice fort, pas preuve. L'extinction forcée de l'étape 2 tranchera.
- Quatre prises faites avant la liaison (22 et 23/12) sont arrivées en quelques secondes dès l'ordinateur relié.
- Morceaux d'environ 6 s et **aucune version légère** : ce sont les réglages de l'ancien profil « Créateur ». On perdrait donc jusqu'à 6 s de plus, et rien de léger ne partirait en 4G. La nouvelle application n'a qu'un réglage : morceaux de 2 s, copie légère toujours active.
- Changer de caméra pendant la prise a bien donné trois vidéos : confirme la décision D6.
- Deux caméras à la fois : une prise de 10 s a donné deux vidéos complètes. Encourageant pour la V2.
- Plus longue prise vue : 81 s. Les 3 minutes restent à essayer (étape 1).

**Ce que l'on en déduit.** Le moteur fonctionne en vrai : on le garde. On refait ce qui l'entoure, dans un nouveau dossier du même dépôt.
Causes trouvées dans le code des deux défauts : `CameraRecorder.orientationFor` suppose toujours le téléphone droit ; `CameraPreview` (`MainActivity`) étire l'image à la taille du cadre.

### Étape 1 : « Je filme et je relis » *(validée le 25/12/2026)*
Un écran, un bouton, tout reste sur le téléphone. Le fichier de diagnostic existe dès cette étape. *(F1, F2, F4, F13)*
« Partager la vidéo » est ajouté pour cette étape : c'est le seul moyen de la voir sur l'ordinateur avant l'étape 2.
**Essai :** filmer 3 minutes téléphone droit, puis 3 minutes couché, en éteignant l'écran au milieu. Relire.
**Validé si :** image dans le bon sens et sans déformation, sur le téléphone et sur l'ordinateur, son calé, jusqu'au bout, à chaque fois, et le diagnostic s'est partagé en un geste.

**Essai réel n° 1, le 24/12/2026, sur Galaxy S25 Ultra (Android 17)** : 4 prises, d'après leurs diagnostics

| Prise | Durée | Images perdues | Trous dans le son | Constat |
|---|---|---|---|---|
| Droit, écran éteint 15 s | 91 s | 1 sur 2 730 | 0 s | ✅ bon sens, jusqu'au bout |
| Droit | 6 s | 1 | 0 s | ✅ image et son vérifiés sur le fichier |
| Couché | 17 s | 1 | 0 s | ✅ vidéo dans le bon sens. ❌ Aperçu absent pendant la prise |
| Couché, écran éteint 6 s | 38 s | 24 | 0 s | ❌ Au réveil, écran repassé droit, aperçu absent, 0,8 s d'image perdue |

- Cause, lue dans le diagnostic (« liée : écran false, vidéo true ») : quand le téléphone tournait, l'ancien aperçu effaçait le nouveau en partant. Corrigé dans l'essai 2.
- Première image entre 0,5 et 1 s après l'appui. La durée de 3 minutes par prise n'a pas encore été essayée en vrai.

**Essai réel n° 2, le 25/12/2026, même téléphone** (« étape 1, essai 2 ») : 2 prises courtes, diagnostics et vidéos examinés par l'assistant

| Prise | Durée | Images perdues | Trous dans le son | Constat |
|---|---|---|---|---|
| Couché, écran éteint 1,7 s | 8,2 s | 1 | 0 s | ✅ Bon sens. Au réveil, aperçu toujours relié, sens couché repris, aucune coupure |
| Droit, écran éteint 1,7 s | 6,5 s | 1 | 0 s | ✅ Bon sens, aucune coupure |
| Droit, écran éteint 1 min 15 s | 187,5 s | 1 sur 5 625 | 0 s | ✅ Bon sens, aucune coupure, image et son finissent ensemble. 25,7 °C, 1 % de batterie. D'après la personne : tout semblait bien, son calé |

Les défauts de l'essai n° 1 ne sont pas réapparus. Pas encore fait en vrai : 3 minutes couché. Lecture parfaite dans Google Drive d'après la personne ; pas encore ouverte sur l'ordinateur Windows.

### Étape 2 : « La vidéo arrive ailleurs pendant que je filme », à la maison *(validée le 25/12/2026)*
QR code, envoi pendant la prise, une seule vidéo sur l'ordinateur. *(F5, F6, F9, S1, S2, S3)*
**Essai :** relier, filmer 1 minute, forcer l'extinction du téléphone sans arrêter la prise.
**Validé si :** la vidéo reçue s'ouvre et il manque moins de 10 secondes.
**À vérifier en même temps :** une vidéo faite téléphone couché, lue sur l'ordinateur Windows ; si possible, une prise de 3 minutes couchée.
Deux points à savoir : éteint de force, le téléphone laisse l'ordinateur attendre 2 minutes avant d'assembler ce qu'il a reçu. Et l'envoi application fermée ou téléphone redémarré, sans rouvrir Témoin, est l'étape 3.

**Essai réel n° 1, le 25/12/2026, Galaxy S25 Ultra et ordinateur Windows** (« étape 2, essai 1 ») : d'après trois rapports du logiciel d'ordinateur et le récit de la personne. Diagnostic du téléphone lu ensuite.

| Prise | Morceaux reçus | Arrivée du premier et du dernier, après le nom de la prise | Constat |
|---|---|---|---|
| 18:42:02 | 11 sur 11 | 4 s, 23 s | ✅ complète, rien de modifié |
| 18:43:53, téléphone éteint en pleine prise | 10 sur 10 | 4 s, 21 s | ✅ lisible sur l'ordinateur, environ 20 s, durée au moment de l'extinction d'après la personne |
| 18:47:44 | 17 sur 17 | 3 s, 35 s | ✅ complète, rien de modifié |

- D'après la personne : son et image calés, l'enregistrement continue téléphone verrouillé.
- Prise coupée : aucun morceau n'est arrivé après l'extinction, donc le téléphone n'en gardait aucun de plus. Sa liste a été refermée à la réouverture.
- Diagnostic du téléphone : prise coupée, première image à 18:43:54,5, dernière ligne écrite à 18:44:15,9, soit 21,4 s ; vidéo de 20,0 s : **environ 1,4 s manquante**. À chaque relevé, 1,3 s environ entre ce qui est filmé et ce qui est à l'abri. Aucun échec d'envoi, 1 image perdue par prise, aucun trou dans le son. Code QR lu 2 s après l'ouverture du lecteur.
- La prise de 18:47 a été faite téléphone couché, écran éteint 15 s : 33 s, rotation 0°, entière. Son sens sur Windows n'a pas été confirmé par la personne.
- Pour l'étape 3 : Android a fermé l'application en arrière-plan deux fois dans la journée (« mémoire insuffisante »), hors de toute prise.
- Pas fait : une minute avant l'extinction (21 s ici), 3 minutes couché.

### Étape 3 : « Une coupure ne perd rien » *(validée le 25/12/2026)*
*(F7, F10)*
**Essai :** filmer 3 minutes avec 1 minute de mode avion au milieu, arrêter, redémarrer le téléphone.
**Validé si :** une seule vidéo complète arrive sans rien toucher, et « à l'abri » ne s'affiche qu'à ce moment.

**Essai réel n° 1, le 25/12/2026, Galaxy S25 Ultra et ordinateur Windows** (« étape 3, essai 1 ») : diagnostic du téléphone et trois rapports de l'ordinateur

| Prise | Durée | Coupure | Constat |
|---|---|---|---|
| 20:15, couché | 161 s | 46 s de mode avion au milieu | ✅ 81 morceaux sur 81. Envoi repris 8 s après le retour du Wi-Fi, tout arrivé 2,5 s après l'arrêt |
| 23:19, droit | 51 s | réseau coupé après 21 s, arrêt sans réseau, téléphone redémarré vers 23:21:08 | ✅ 26 sur 26. Réveillé par Android à 23:22:02, tout arrivé à 23:22:07, **Témoin jamais affiché** |
| 23:24, caméra avant | 25 s | aucune, écran éteint 10 s | ✅ 13 sur 13, l'image continue. Le gel vu sur téléphone virtuel n'est pas apparu |

- 1 image perdue par prise, aucun trou dans le son. Le redémarrage se lit dans l'horloge du téléphone (7 307 s, puis 190 s).
- Batterie : de 20:20 à 23:19, Témoin fermé sans rien à envoyer, aucune ligne au diagnostic : ni réveil, ni contact avec l'ordinateur. Chiffre d'Android pas encore donné.
- À l'ouverture de 20:14, l'ordinateur n'a pas répondu en 4 s ; joint 16 s plus tard. Sans suite.
- Pas fait : ordinateur éteint plusieurs heures avec une vidéo en attente.

### Étape 3 bis : « Je supprime mes vidéos, sans erreur » *(validée le 26/12/2026)*
Ajoutée le 25/12/2026 à la demande de la personne, avant l'étape 4. Règles : décision D15 du cahier des charges. Deux morceaux, l'un après l'autre : le téléphone, puis l'ordinateur et l'avis au téléphone.
**Essai :** supprimer une vidéo à l'abri, puis une copie unique ; refuser l'empreinte ; tout supprimer. Sur l'ordinateur, supprimer une vidéo, puis ouvrir Témoin sur le téléphone.
**Validé si :** rien ne part sans l'empreinte ou le code, le message dit vrai à chaque fois, et le téléphone prévient quand l'ordinateur n'a plus la vidéo.

**Essai réel n° 1, le 26/12/2026, Galaxy S25 Ultra et ordinateur Windows** (« étape 3 bis, essai 1 », ordinateur 1.4.0) : diagnostic du téléphone et récit de la personne
- 17 vidéos supprimées en cinq demandes, chacune après l'empreinte ou le code ; une demande refusée, rien supprimé.
- Vidéo supprimée de l'ordinateur : vue à l'ouverture suivante, en moins de 0,1 s, notification reçue. « Renvoyer » : revenue en 0,2 s.
- Demande de la personne : être prévenue **à tout moment**, plus vite, sans que Témoin tourne en boucle. Faite au début de l'étape 4 (décision D16).

### Étape 4 : « Ça marche dans la rue » *(validée le 28/12/2026)*
Tailscale guidé, copie légère d'abord. *(F8)*
**Préparation :** le compte Tailscale, une seule fois. **Essai :** Wi-Fi coupé, filmer 1 minute en 4G ou 5G.
**Validé si :** la copie légère est arrivée pendant la prise (heure notée par l'ordinateur), et la haute qualité au retour en Wi-Fi.

**Essai réel n° 1, le 27/12/2026, Galaxy S25 Ultra** (« étape 4, essai 1 », ordinateur 1.5.0) : **raté**, diagnostic du téléphone lu
- Huit prises sur huit sans une seule image, en Wi-Fi sans Tailscale, en Wi-Fi avec, et en 4G avec : le réseau n'y est pour rien.
- Cause : pour la copie légère, l'application demandait une troisième image à la caméra (écran, haute qualité, petite image). Le téléphone répond « possible », l'accepte, puis n'en donne plus aucune. Seule différence avec l'étape 3 bis, qui filmait bien.
- Pas vu avant : les caméras virtuelles donnent les trois, et l'ancienne application n'avait jamais fait de copie légère sur ce téléphone.
- Bon pendant ce même essai : ordinateur joint par Tailscale en 4G en 0,2 s, réseau « compté » reconnu derrière Tailscale.
- Correction : la petite image est tirée de la vidéo déjà encodée, à part. La caméra retrouve le réglage de l'étape 3 bis, et une panne de la copie légère ne peut plus empêcher de filmer.

**Essai réel n° 2, le 27/12/2026, Galaxy S25 Ultra et ordinateur Windows** (« étape 4, essai 2 », ordinateur 1.5.0) : **bon**, diagnostic du téléphone lu et récit de la personne
- Trois prises, aucune image perdue après la première seconde : 6 s et 25 s chez soi (la seconde avec la caméra avant, écran éteint au milieu), 18 s dehors. La consigne était d'une minute : à refaire plus long.
- Dehors, en 4G avec Tailscale : copie légère envoyée pendant la prise, complète 1,3 s après l'arrêt, rien de la haute qualité. Au retour, Wi-Fi rallumé et Tailscale toujours actif : 16,5 Mo de haute qualité en une seconde environ.
- La copie légère coûte 1 ms par image au téléphone, sans aucun retard.
- À surveiller : le débit mesuré en 4G à travers Tailscale est d'environ 1 à 1,5 Mbit/s, attentes comprises. C'est assez pour la petite copie (0,8) ; **rien ne prouve encore que la HD (2,9) ou la haute qualité (7,4) suivent la prise**.
- Pas donnés : pourcentages de batterie de Tailscale et de « Témoin essai ».
- Demande de la personne, avant l'étape 5 : choisir ce qui part en 4G ou 5G, et une copie légère au moins en HD. Faite dans l'étape 4 (décision D17), puisqu'elle porte sur la rue.

**Essai de la version « étape 4, essai 3 » :** dehors, Wi-Fi coupé, une minute avec chaque choix.
**Validé si :** chaque choix fait ce qu'il dit, sans Wi-Fi pour les deux derniers.

**Essai réel n° 3, le 28/12/2026, Galaxy S25 Ultra et ordinateur Windows** (« étape 4, essai 3 », ordinateur 1.5.0) : **bon**, diagnostic du téléphone lu, « validé » écrit par la personne
- Cinq prises en 4G avec Tailscale, de 7 à 18 s, chacune avec un choix différent. Toutes complètes, aucune image perdue après la première seconde, aucun envoi en échec.
- Copie légère, puis Wi-Fi (360p et HD) : entière 0,3 à 0,4 s après la fin de la prise ; la haute qualité au retour du Wi-Fi.
- Copie légère, puis haute qualité sans attendre (360p et HD) : tout arrivé environ 4 s après la fin de la prise, sans Wi-Fi.
- Haute qualité seulement : 1,4 s de retard pendant la prise, tout arrivé 0,6 s après la fin. La 4G du jour portait environ 30 Mbit/s, bien plus que la veille : **en réseau lent, ce n'est toujours pas prouvé.**
- La HD coûte 1 ms par image au téléphone, sans retard.
- Pas fait : une minute par prise. Pas donnés : pourcentages de batterie, avis sur la netteté de la HD.

### Étape 5 : « Je filme en un geste, téléphone verrouillé » *(validée le 29/12/2026)*
*(F3, S5)*
**Essai :** verrouiller, lancer 5 fois en comptant à voix haute.
**Validé si :** 5 départs sur 5, en moins de 3 secondes. Un bouton du téléphone n'est proposé que s'il filme vraiment.
**D'abord :** attendre que toutes les vidéos soient « à l'abri » avant d'installer l'ordinateur 1.5.1 (sinon, une prise en route peut finir en deux vidéos), quitter l'ancien Témoin (clic droit sur le point rouge près de l'horloge, puis Quitter), et installer les deux versions le même jour.
**Préparation, dans Réglages, « Bouton rapide » :** « Toujours prêt », puis ajouter « Filmer » au volet rapide ; créer l'icône « Filmer », puis la donner au double appui de la touche latérale (décision D18).
**Gestes :** téléphone verrouillé, 5 départs par le volet rapide, puis 5 par la touche latérale, dont un téléphone couché et un écran éteint. Après un arrêt, toucher « Mes vidéos » : le téléphone doit demander le code. Noter si la touche latérale demande de déverrouiller avant de filmer.

**Essai réel n° 1, le 29/12/2026, Galaxy S25 Ultra et ordinateur Windows** (« étape 5, essai 1 », ordinateur 1.5.1) : **bon**, diagnostic du téléphone et quatre rapports de l'ordinateur lus, « validé tel quel » choisi par la personne

| Prise | Départ | Première image, après l'ouverture de Témoin | Durée | Constat |
|---|---|---|---|---|
| 11:34:29 | volet rapide, déverrouillé | 1,2 s | 9,2 s | ✅ 5 morceaux sur 5 |
| 11:35:01 | volet rapide, déverrouillé | 0,6 s | 2,9 s | ✅ 2 sur 2 |
| 11:35:20 | volet rapide, **verrouillé** | 0,6 s | 6,9 s | ✅ 4 sur 4 |
| 11:35:55, caméra avant, couché | dans Témoin | 0,7 s | 23,9 s, écran éteint trois fois | ✅ 12 sur 12, l'image continue |

- 1 image perdue par prise, aucun trou dans le son, tout arrivé 0,1 à 0,2 s après la fin de chaque prise.
- D'après la personne : téléphone verrouillé, le volet rapide lance Témoin et filme directement.
- **Pas prouvé :** un seul départ verrouillé dans le diagnostic, sur les cinq prévus ; aucun départ par la touche latérale (aucune ligne « icône ouverte par »), alors que l'icône existe depuis 11:30:21. À essayer avec l'étape 6 ; si elle ne filme pas, retirer ce bouton de l'écran.
- Demande de la personne : pouvoir couper la vibration, pour rester discret. Décision D22, livrée avec l'étape 6.

### Étape 6 : « Mon code protège l'arrêt » *(validée le 02/01/2027)*
*(F12, S6)*
**Essai :** créer le code avec l'empreinte digitale. Pendant une prise : un mauvais code, puis « Code oublié ? » avec l'empreinte. Recommencer, et arrêter avec le bon code. Une fois téléphone verrouillé. Enfin, six mauvais doigts : si le téléphone demande son propre code, le donner ; la vidéo doit continuer.
**Validé si :** le mauvais code n'arrête rien, et les deux autres moyens arrêtent à chaque fois.

**Essai réel n° 1, le 29/12/2026, Galaxy S25 Ultra** (« étape 6, essai 1 ») : « tout a l'air de fonctionner », diagnostic lu. Pas encore validé : deux changements demandés
- Huit prises, toutes entières. Arrêts : six par l'empreinte, deux par le bon code, dont un de chaque **téléphone verrouillé**. Cinq mauvais codes n'arrêtent rien et font attendre 30 s ; l'empreinte arrête pendant l'attente. Cinq mauvais doigts : Samsung bloque le lecteur (erreur 7) sans demander le code du téléphone, la vidéo continue, le bon code arrête.
- Volet rapide : quatre départs de plus, dont deux verrouillés, première image en 0,6 à 0,7 s. Touche latérale : fonctionne d'après la personne ; pas réessayée, et jamais vue dans un diagnostic.
- Envois plus lents que d'habitude, par le Wi-Fi de la maison, sans aucun échec : 3 à 16 s par morceau, au lieu de 0,2 s le matin. L'ordinateur téléchargeait autre chose au même moment.
- **Demandé :** l'empreinte d'abord, le code ensuite (D23) ; vibrer aussi pour une prise lancée dans Témoin (D22). Livré dans « étape 6, essai 2 ».

**Essai n° 2 :** appui long, puis le doigt, sans rien toucher d'autre ; une fois avec « Taper mon code ». Sur « Toujours », sentir le départ et l'arrêt d'une vidéo lancée dans Témoin ; sur « Jamais », ne rien sentir.
**À vérifier en même temps :** les trois choix de vibration (D22), dans Réglages ; la touche latérale, téléphone verrouillé (reste de l'étape 5) ; quatre départs de plus par le volet rapide, téléphone verrouillé.

**Essai réel n° 2, le 01/01/2027, Galaxy S25 Ultra, sans ordinateur** (« étape 7, essai 1 ») : « tout le reste fonctionne », diagnostic lu. Pas encore validé : un changement demandé
- Cinq prises, toutes entières, première image en 0,8 à 1,2 s. Arrêts : trois par l'empreinte demandée d'abord, deux par le bon code après « Taper mon code ».
- Vibration : les trois choix sont respectés (courte au départ et à l'arrêt sur « Toujours », rien sur les deux autres, aucune prise n'ayant échoué).
- **Demandé :** avec le deuxième choix, vibrer quand la vidéo est enregistrée mais pas envoyée (D22). Le choix s'appelle désormais « Seulement en cas de problème ». Livré dans « étape 7, essai 2 ».

### Étape 7 : « Je retrouve mes vidéos, et un proche y arrive seul » *(validée le 02/01/2027)*
Ouverte le 29/12/2026 à la demande de la personne, avant la validation de l'étape 6.
Mes vidéos, premier lancement en quatre pages. *(F10, F11)*
**Essai :** retirer une vidéo, vérifier que la galerie et la copie de l'ordinateur sont intactes. Essayer de retirer une vidéo pas encore à l'abri : rien ne part sans l'empreinte digitale. Puis donner le téléphone à un proche, sans l'aider. Témoin étant déjà installé, ouvrir pour lui Réglages, « Aide », « Revoir les quatre pages ». **Avant de lui donner le téléphone, retirer le code d'arrêt** (Réglages, « Code d'arrêt ») : sinon il ne pourra pas arrêter sa vidéo, ce qui est voulu (S6). Le remettre ensuite.
**Validé si :** la seule copie n'a pas pu être retirée sans l'empreinte et, en moins de 10 minutes, le proche filme, relit et sait dire si sa vidéo est à l'abri.

**Essai réel n° 1, le 01/01/2027, Galaxy S25 Ultra** (« étape 7, essai 1 »), ordinateur indisponible ce jour-là : bon pour ce qui a été essayé, diagnostic lu. Pas encore validé : un défaut et un changement
- Supprimer avec l'empreinte fonctionne. « Revoir les quatre pages » ouvert deux fois, sans la vidéo d'essai, faute d'ordinateur.
- **Demandé :** empreinte pas lue, proposer le code de Témoin, pas seulement le modèle du téléphone. Décision D25.
- **Défaut lu dans le diagnostic :** cinq doigts non reconnus, puis neuf suppressions refusées d'un coup, de 18:35:35 à 18:35:47, par « erreur 7 » (lecteur bloqué) : ce Galaxy ne propose alors plus rien, et Témoin en faisait un refus.
- Pas essayé : avec un ordinateur (la personne considère que cela marche comme avant), ni la suppression d'une vidéo à l'abri, copie de l'ordinateur intacte.

**Ajouté à sa demande, même version :** « 1 min 12 s déjà à l'abri » pendant la prise ; les alertes rouges d'avant la prise disent quoi faire et se touchent.

**Essai n° 2 :** ordinateur éteint, sur « Seulement en cas de problème », filmer 15 secondes et arrêter : deux vibrations, une ou deux secondes après. Ordinateur allumé : aucune. Supprimer une vidéo : « Taper mon code », un mauvais code, puis le bon. Une autre fois, cinq mauvais doigts, puis le code. Enfin, ordinateur allumé, supprimer une vidéo à l'abri : elle reste sur l'ordinateur.

**Essai réel n° 2, le 02/01/2027, Galaxy S25 Ultra et ordinateur Windows** (« étape 7, essai 2 ») : **bon**, diagnostic lu. Mots de la personne : « L'étape 6 et l'étape 7 sont pour moi terminées », nommées toutes les deux : noté comme validation de chacune
- Ordinateur éteint : « deux fois, gardée mais pas envoyée », 4,7 s après l'arrêt (envoi à bout d'attente). Ordinateur allumé, 11 s filmées : rien ne vibre, tout est arrivé 1,3 s après l'arrêt.
- Supprimer : un mauvais code puis le bon ; cinq doigts non reconnus, lecteur bloqué (« erreur 7 »), puis le bon code. Vidéo supprimée du téléphone, gardée sur l'ordinateur, d'après la personne.
- Un proche, sans aide : a su se servir de l'application et du logiciel d'ordinateur, d'après la personne. « Revoir les quatre pages », avec vidéo d'essai reçue, fait deux fois.
- Quatre prises, toutes entières et arrivées, première image en 0,9 à 1,1 s.
- Jamais vu dans un diagnostic : un départ par la touche latérale (il fonctionne d'après la personne). À regarder pendant la semaine d'usage.

### Fin de la V1 *(en cours)*
Plan détaillé : `FIN-DE-LA-V1.md`.
Une semaine d'usage normal, avec un carnet des gênes. Ensuite : nom définitif, clé de signature actuelle, accord manuel, publication *(S4)*.

## Tableau des validations

| Étape | Version essayée | Téléphone et Android | Date | Résultat | « Validé » |
|---|---|---|---|---|---|
| 0 | 0.9.1 | S25 Ultra, Android 17 | 24/12/2026 | moteur bon, deux défauts téléphone couché ; maquette acceptée | validé le 24/12/2026 |
| 1 | étape 1, essai 2 | S25 Ultra, Android 17 | 25/12/2026 | bon ; 3 min couché et lecture sur l'ordinateur Windows à vérifier à l'étape 2 | validé le 25/12/2026 |
| 2 | étape 2, essai 1 | S25 Ultra, Android 17, ordinateur Windows | 25/12/2026 | bon, environ 1,4 s manquante ; 3 min couché à faire à l'étape 3 | validé le 25/12/2026 |
| 3 | étape 3, essai 1 | S25 Ultra, Android 17, ordinateur Windows | 25/12/2026 | bon : coupure de 46 s et redémarrage, vidéos entières | validé le 25/12/2026 |
| 3 bis | étape 3 bis, essai 1 ; ordinateur 1.4.0 | S25 Ultra, Android 17, ordinateur Windows | 26/12/2026 | bon ; avis à tout moment demandé en plus | validé le 26/12/2026 |
| 4 | étape 4, essais 2 et 3 ; ordinateur 1.5.0 | S25 Ultra, Android 17, ordinateur Windows | 27 et 28/12/2026 | bon, après un premier essai raté (caméra) ; choix de ce qui part en 4G ajouté | validé le 28/12/2026 |
| 5 | étape 5, essai 1 ; ordinateur 1.5.1 | S25 Ultra, Android 17, ordinateur Windows | 29/12/2026 | bon par le volet rapide, un départ verrouillé prouvé ; touche latérale à vérifier à l'étape 6 | validé le 29/12/2026 |
| 6 | étape 6, essai 1 ; étape 7, essais 1 et 2 | S25 Ultra, Android 17 | 29/12/2026, 01 et 02/01/2027 | bon ; empreinte d'abord et vibration demandées en plus | validé le 02/01/2027 |
| 7 | étape 7, essais 1 et 2 ; ordinateur 1.5.1 | S25 Ultra, Android 17, ordinateur Windows | 01 et 02/01/2027 | bon ; un proche y arrive seul | validé le 02/01/2027 |

## Liste d'attente

**V2, dans cet ordre conseillé, une étape validée à la fois**
1. Récepteur Témoin installé sur le NAS, si le modèle l'accepte ; sinon envoi vers le NAS comme aujourd'hui, signalé « copie effaçable ».
2. Remplacement du serveur du logiciel d'ordinateur par un composant éprouvé.
3. Alerte aux proches par SMS, avec la position.
4. Zoom, lampe, mise au point au doigt.
5. Changer de caméra pendant la prise en gardant une seule vidéo, puis deux caméras à la fois, en deux fichiers.
6. Logiciel pour Mac et Linux (déjà compilé, jamais essayé).
7. Google Drive, avec chiffrement obligatoire et clé de secours que l'application fait relire.
8. Allumer Tailscale tout seul au début d'une prise hors du Wi-Fi, puis l'éteindre : des utilisateurs disent qu'il use la batterie, laissé allumé. À décider d'après le pourcentage mesuré sur le téléphone de référence.
9. Plus de discrétion que la vibration : écran noir pendant la prise, notification plus neutre. À revoir après la V1 (réponse du 29/12/2026). Le point vert d'Android ne peut pas être caché.
10. Relecture du 29/12/2026 : vibrer quand l'image reste coupée plusieurs secondes (aujourd'hui, seule une phrase le dit).
11. Même relecture : « Accès à la caméra » coupé dans le volet d'Android pendant une prise. D'après sa documentation, Android envoie alors des images noires sans erreur, et Témoin ne le verrait pas. À essayer sur le téléphone, puis à dire à l'écran.
12. Refuser un doigt ajouté au téléphone après la création du code d'arrêt : fermerait le passage à qui connaît le code du téléphone, mais aussi le dernier recours de la personne (29/12/2026).
13. *(Décidé le 01/01/2027 : « 1 min 12 s déjà à l'abri ». Livré dans « étape 7, essai 2 ».)*
14. *(Décidé le 01/01/2027 : les alertes disent quoi faire et se touchent, avant la prise seulement. Livré dans « étape 7, essai 2 ».)*
15. *(Décidé le 01/01/2027 : l'ordre des écrans ne change pas.)*
16. Relier un autre ordinateur, ou retirer le sien, se fait encore avec le code du téléphone, qu'un proche peut connaître. Demander là aussi le code d'arrêt dès qu'il existe ? À décider avec la personne (01/01/2027, suite de D25).
17. **Code de contrainte, comme dans la bêta** (choix de la personne, 01/01/2027 ; place dans cet ordre à fixer avec elle à la fin de la V1) : ce code montre un arrêt, et Témoin continue de filmer et d'envoyer. Elle sait que le point vert d'Android reste visible et peut trahir ; un avertissement clair le dira en créant le code. Variante proposée, non retenue : arrêter vraiment de filmer, finir l'envoi sans rien afficher, et faire semblant de supprimer.
    - À reprendre de l'ancienne application (commit `d71c0a8`) : `CodeGuard`, `BioGate`, `SessionSummary.disguised`, `RecorderState.hide`, la notification qui ment de la même façon. Ce code ne remet jamais à zéro le compte des essais, est accepté partout où l'autre l'est (D25 comprise) sans rien changer, et n'efface rien.
    - À régler avant : règle 6 de `CLAUDE.md` (menace, phrase, composant, essai), et un essai sur le Galaxy de tout ce qu'Android montre : point vert, volet, applications actives, chaleur, batterie.

**V3, à décider après plusieurs mois d'usage**
Direct vers une plateforme, commande vocale, horodatage certifié et rapport de preuve, C2PA, mode Pro, micros externes, S3, iPhone (demande un Mac et un compte Apple payant).

**Seulement après des essais avec des personnes concernées**
Conseiller le code de contrainte (point 17) à d'autres que la personne : la ruse découverte peut mettre en danger.
