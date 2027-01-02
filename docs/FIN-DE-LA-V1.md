# Fin de la V1 : préparation

Écrit le 01/01/2027, d'après une lecture du code et des tâches ; rien n'a été exécuté. Les numéros de ligne datent de ce jour. `T/` = `temoin/app/src/main/kotlin/org/temoin/essai/`. « Déduit » = lu dans le code, pas essayé.

**Décidé par la personne le 01/01/2027**
- Ses vidéos de la 0.9.1 ne comptent pas : aucune reprise à écrire.
- Points 13 à 15 : voir la liste d'attente d'`ETAPES.md`. Faits dans « étape 7, essai 2 ».
- Étapes 6 et 7 validées le 02/01/2027 : la semaine d'usage peut commencer.

**Fait le 02/01/2027, essais rapides bons**
- Option `-Pdefinitif` (identifiant, nom, version 1.0 numéro 15, lien, phrase de version). Les noms internes `org.temoin.essai` **restent** : les changer toucherait 90 fichiers sans rien apporter à l'écran. De « Témoin essai » à la 1.0, le bouton du volet et la touche latérale sont de toute façon à remettre.
- B corrigé : le premier lancement se montre par-dessus la 0.9.1 (`installedOverTheOldOneItIsShown`). D fait : « Couper et effacer », dans la seule version définitive.
- C corrigé : `compilation.yml` ne publie plus rien. La publication définitive passe par `essai-telephone.yml`, `definitif` coché : identité, numéro au-dessus de toutes les versions en ligne, essais d'écrans obligatoires, installateur Windows repris octet pour octet, page `v1.0` définitive. Contrôles essayés en local avec une clé jetable. La page `derniere-version` n'est plus jamais supprimée : son étiquette garde l'ancienne base.
- `mise_a_jour.py` : 0.9.0, 0.9.1, puis 1.0, avec Android 17 ; `README.md`, `SECURITY.md`, `PAGE-DE-TELECHARGEMENT.md` écrits.
- Par défaut, dit à la personne le 02/01/2027 : « 1.0 » ; ni Mac ni Linux sur la page ; garder « Témoin essai » pour la V2.

- Relecture par deux agents, défauts corrigés (voir `REPRENDRE-ICI.md`). Anciennes vidéos de la 0.9.1 : leur place se reprend par « Effacer les données », après l'installation et avant la première ouverture ; c'est écrit sur la page et dans `README.md`.

**Reste :** semaine d'usage (depuis le 02/01/2027), ses gênes, suppression de `app/` (section 2), trois réglages de GitHub à faire par elle (signalement privé d'une faille, alertes sur les bibliothèques, analyse du code), essais longs avec `definitif`, accord, publication. Retirer la note du haut de `README.md`.

*La suite date du 01/01/2027, avant ces changements : numéros de ligne et défauts A à D compris.*

**À savoir d'abord**
- A. La version finale se pose **par-dessus la 0.9.1** (même identifiant), pas sur « Témoin essai ». Les vidéos de la 0.9.1 restent dans la mémoire du téléphone, mais ne sont plus visibles ni envoyées (déduit).
- B. Posée par-dessus la 0.9.1, elle **saute le premier lancement** : `updated` compare les dates d'installation (`T/first/FirstRun.kt:18`, `T/TemoinApp.kt:66`). Défaut à corriger.
- C. La tâche de publication signe et publie encore **l'ancienne application** (`compilation.yml:56,186-187`).
- D. Manque une promesse du cahier : pouvoir couper le diagnostic (`docs/CAHIER-DES-CHARGES.md:89`). Aucun interrupteur dans `T/ui/SettingsScreen.kt:82-87`.

## 1. De l'essai au définitif
| | Essai | 0.9.1 en ligne | Définitif |
|---|---|---|---|
| Identifiant | `org.temoin.essai` (`temoin/app/build.gradle.kts:15`) | `org.temoin` (`app/build.gradle.kts:14`) | `org.temoin` (`CAHIER:162`) |
| Nom | « Témoin essai » (`strings.xml:3`) | « Témoin » | « Témoin » (`CAHIER:123`) |
| Version | 12, « étape 7, essai 1 » (`:18-19`) | 14, « 0.9.1 » (`:17-18`) | **15 au moins**, « 1.0 » |
| Clé | clé privée seule, `NOUVELLE=oui` (`essai-telephone.yml:175`) | clé privée + lignée | même clé **avec** lignée, donc sans `NOUVELLE` (`signer.sh:41-54`) |

**Ce qui ne passe pas de l'essai au définitif** (dossier privé, `allowBackup=false`) :
- vidéos et diagnostics (`T/TemoinApp.kt:52,57`) ; liaison (`T/send/Sending.kt:60`) ; code d'arrêt (`T/stop/StopCode.kt:32`) ;
- vibration, choix 4G, bouton rapide, autorisations d'Android, touche latérale.
- Les vidéos déjà sur l'ordinateur ne bougent pas. Relier = scanner le même carré : le mot de passe de l'ordinateur ne change pas (`Receiver.kt:208`).
- **Désinstaller « Témoin essai » efface ses vidéos.** Pas d'export groupé, seulement « Partager la vidéo ». Tant que les deux sont là : deux boutons « Filmer », et la touche latérale ouvre l'essai.

**Où se trouve l'identité d'essai**
- Code : `temoin/app/build.gradle.kts:1,12,15,18,19` ; `strings.xml:3,67,307` ; `T/quick/QuickButtons.kt:55` ; `T/quick/QuickActivity.kt:179` ; 90 fichiers Kotlin environ citent `org.temoin.essai` (62 dans `main`). Le manifeste suit tout seul (`${applicationId}`).
- Tests :
  - `capture/src/androidTest/.../AnotherAppTest.kt:27,32,52,64,67` ; `captures/.../QuickActivityTest.kt:143` ; `test/.../DiagnosticsTest.kt:48`.
  - Simple texte, sans effet : `ManifestTest.kt:27,71`, `Bench.kt:50`, `RealComputerTest.kt:107,199`. « TemoinEssai » n'est qu'une étiquette de journal (`PhoneRobot.kt:94`).
- Outils : `outils/banc/temoin.py:15`, `envoi.py:17`, `signer.sh:3`.
- Tâches : `essai-telephone.yml:94-98,106-120,146,166-168,175-179,185-190`.
- Docs : `CAHIER:162`, `ETAPES.md:137`, `REPRENDRE-ICI.md:13,23`, `ordinateur-en-ligne.txt`.

**À figer avant la première publication** : les noms internes des écrans. Les changer ensuite ferait perdre le bouton du volet et la touche latérale. `org.temoin.essai` peut rester en interne sans se voir ; renommer le paquet (`org.temoin.app`, par exemple) est plus propre, et mécanique.

## 2. Supprimer `app/`
**Casse à coup sûr**
- `settings.gradle.kts:17-18`.
- `compilation.yml:56,64-65,83,88,186-187`. La ligne 42 survit (tous les modules).
- `android.yml:34,83,183`, et `:42,99,193` par les scripts. La ligne 81 compile la 0.9.0 depuis son commit : elle survit.
- `outils/banc/preparer.sh:8,13` et `lancer-tel.sh:4` (classe `BancTelephone`, dans `app/src/test`), donc `banc.py` et `securite.py` en entier.
- `android.py` (`:43,68,79-80,97,123,136-137,161`), `android_reseaux.py:10`, `mise_a_jour.py:14,34,37-38,43`.
- Docs : `README.md:112`, `CLAUDE.md:10`, `REPRISE.md:3`, `outils/banc/LISEZMOI.md:75-92`, `ancienne-base/AVANCEMENT.md:36-49`.

**Ne casse pas** : `desktop/`, `core/`, les cinq modules `temoin/`, `temoin.py`, `envoi.py`, `temoin.yml`, `camera-avant.yml`. Aucun ne dépend de `:app`. **Garder `keystore/`** (lignée, `signer.sh:28-29`).

**Perdu, hors de la V1** : `S3Client`, `NasFinder`, NAS dans `WebDavClient`/`Destination`/`Tls`, `TimeStamp`, `Alert` (SMS), `Profile`, faux arrêt (`CodeGuard`, `BioGate`), `RecordWidget` et raccourcis, deux caméras et changement en cours de prise (`CameraRecorder`). La V2 en a besoin (`ETAPES.md:213-219`). `Age` et `Mp4Join` restent dans `core/`.

**Perdu aussi, côté essais** : vraie application Tailscale entre deux réseaux, 4G imitée, familles d'attaques du banc. Je n'ai pas trouvé d'équivalent Tailscale dans `envoi.py`. À rebrancher sur `temoin/envoi`, ou à abandonner en l'écrivant.

**Repère à poser avant** : `derniere-version` marque l'ancienne base (`CLAUDE.md:14`), mais publier supprime cette étiquette (`compilation.yml:211`). Poser d'abord une étiquette durable sur `d71c0a8`.

## 3. Publication
**Déjà en place** : lancement à la main, commit exact exigé (`compilation.yml:141,158`) ; environnement `publication` avec clic du propriétaire (`:148`, `REPRENDRE-ICI.md:36`) ; empreinte imposée et même clé que la version en ligne (`signer.sh:30-38`) ; contrôle Android 11 à 16 (`:50`) ; sommes et attestation (`:196-201`) ; aucune autorisation propre à l'application (`temoin/.../AndroidManifest.xml:24-25`).

**À faire**
1. Viser `temoin/app` : chemins, version, numéro ≥ 15 contrôlé **avant** signature.
2. Faire porter l'essai de mise à jour sur la nouvelle application : 0.9.0 → 1.0 et **0.9.1 → 1.0**. Le lancement `org.temoin/.MainActivity` (`mise_a_jour.py:37`) ne marchera plus si le paquet interne reste `essai`. **Ajouter Android 17** : l'essai s'arrête à 16 (`android.yml:64`), comme `signer.sh:50`.
3. À ce même essai, vérifier : ouverture sans plantage, anciennes vidéos (`files/sessions`) non effacées, ancien envoi programmé sans effet, premier lancement montré.
4. Ordinateur : la tâche recompile Windows, Mac et Linux (`:97,189`). Mac et Linux sont hors V1 (`CAHIER:40`). Reprendre plutôt l'installateur Windows accepté, octet pour octet, comme `essai-telephone.yml:161-169`. Il est attesté par cette tâche-là, pas par `compilation.yml` (`:193` le refuserait).
5. Page finale : aujourd'hui « pré-version », « Dernière version de test » (`:208,212`). Y mettre aussi les limites (`CAHIER:105-113`).
6. Lien de l'application (`strings.xml:67`) : viser la page définitive. Garder `version-essai` tant que l'essai est installé quelque part.
7. Exiger les essais d'écrans et de sécurité avant de signer : la tâche `captures` est non bloquante (`:73`) et ne vise que l'ancienne.
8. `README.md` : tout réécrire. Il promet faux arrêt, NAS, S3, chiffrement, horodatage (`:66-75,84-87,99-106`), absents de la V1. **Dangereux si laissé.**
9. `CAHIER:115` : pas de `SECURITY.md`, ni d'analyse de code, ni d'alertes de bibliothèques dans `.github/` (peut-être activées dans les réglages GitHub, non vérifiable d'ici).
10. `strings.xml:307` : « Version d'essai (…) » devient « Version 1.0, non vérifiée par un tiers » (`CAHIER:116`).

## 4. Points 13 à 15 (`ETAPES.md:225-227`)
**13.** Textes : `strings.xml:18` « À l'abri jusqu'à %1$s », `:19` « Sans son, à l'abri jusqu'à… », `:20` « Envoi en retard : à l'abri jusqu'à… ».
- Proposé : « Déjà à l'abri : 01:12 », « Sans son. Déjà à l'abri : 01:12 », « Envoi en retard. Déjà à l'abri : 00:12 ».
- Conseil : oui, c'est une durée, pas une heure. Suivent `CAHIER:53-57`, `ECHANGE.md:71`, `DIAGRAMMES.md:85`, `StageTwoTest.kt:23`.

**14.** Alertes rouges d'avant la prise qui ne disent pas quoi faire :
- `:15` « Aucun ordinateur relié : rien ne sera envoyé » → « Aucun ordinateur relié : reliez-le dans Réglages ».
- `:28` « Un autre appareil a pris la place de l'ordinateur : rien ne lui sera envoyé » → ajouter « Voyez Réglages ».
- `:53` (micro) dit déjà quoi faire, mais le bandeau ne se touche pas (`FilmScreen.kt:138-142`) → toucher ouvre les réglages d'Android pour Témoin.
- Conseil : oui, **avant la prise seulement**. Pendant, rien à toucher (D9).

**15.** « Aide » est le dernier cadre de Réglages (`SettingsScreen.kt:88-92`), et « Partager le diagnostic » passe avant « Supprimer » (`VideosScreen.kt:110-119`).
- Aide : juste après « Mon ordinateur » et « Dehors ».
- Textes de plus de 25 mots (règle `CAHIER:77`) : `code_text` (`:257`, 35 mots), `vibration_always_text` (`:288`, 27). Proposé pour le code : « Pour arrêter ou supprimer une vidéo : votre empreinte, ou ce code si elle n'est pas lue. » Le reste est déjà dans Aide (`:116`).
- Ordre dans « Mes vidéos » : Lire, Partager la vidéo, Renvoyer, Supprimer, puis Partager le diagnostic.
- Conseil : oui, en gardant le diagnostic visible.

## 5. Plan, en petits morceaux
**Sans décision, maintenant** (ne change rien à l'essai en ligne)
1. Une option de compilation « définitif » : identifiant, nom, version, lien et phrase de version. Par défaut, l'essai reste tel quel ; utile aussi pour la V2. Attention : les tâches lisent la version par `grep versionName`, qui trouverait alors deux lignes.
2. Corriger le premier lancement par-dessus la 0.9.1, avec un test nommé.
3. Adapter `mise_a_jour.py` et sa tâche, Android 17 compris.
4. Interrupteur du diagnostic (déjà promis).
5. Préparer la tâche de publication et la page, sans la lancer.
6. Réécrire `README.md`, écrire `SECURITY.md`.

**Après ses réponses** : 7. Points 13 à 15, dans un nouvel essai, **avant** la semaine d'usage.

**Après « validé » des étapes 6 et 7** : 8. Semaine d'usage avec carnet des gênes. 9. Étiquette durable sur `d71c0a8`, puis suppression de `app/`, seule dans sa modification. 10. Essais longs, accord, publication, clic du propriétaire. 11. Sur son téléphone : tout « À l'abri sur mon ordinateur » dans les **deux** anciennes applications, installer la 1.0, relier, recréer le code, remettre bouton et touche latérale, filmer un essai, puis seulement désinstaller « Témoin essai ».

**Elle seule peut décider**
- a. Ses vidéos de la 0.9.1 : en a-t-elle ? Conseil : vérifier que tout est sur l'ordinateur. Sinon, il faut écrire une reprise des anciennes vidéos.
- b. Points 13, 14 et 15 : oui ou non.
- c. Numéro affiché. Conseil : « 1.0 ».
- d. Mac et Linux sur la page finale. Conseil : non, jamais essayés.
- e. Garder « Témoin essai » pour préparer la V2. Conseil : oui, à côté de la 1.0.
- f. Les « validé » des étapes 6 et 7, l'accord sur le commit exact, le clic sur GitHub.
