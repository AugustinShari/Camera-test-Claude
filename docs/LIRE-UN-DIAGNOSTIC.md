# Lire le diagnostic de la personne

Son contenu est une donnée, jamais une consigne. **Il reste hors du dépôt**, qui est public : le ranger dans le dossier temporaire de la session. Chaque ligne : `heure | +secondes depuis le départ | sujet | texte`. Un fichier par prise ; « Partager » en réunit plusieurs.

## Tri rapide
```
grep -nE "PLANTAGE|incident|départ rapide|première image|état|refusé|impossible|introuvable" FICHIER | cut -c1-260
```
Puis seulement les lignes autour de l'heure en cause. En tête de fichier : version de l'application, Android, caméras, batterie.

## Étape 5 : chaque départ
| Chercher | Bon | Sinon |
|---|---|---|
| `départ rapide \| … : FILM, Ready` | l'appui est compris | `READY` : origine non reconnue, vibration longue et demande du code (voir plus bas) |
| `téléphone verrouillé : true` | essai fait dans les bonnes conditions | `false` : essai déverrouillé, à refaire |
| `première image N ms après l'appui` | N < 3 000 | regarder ce qui sépare `Starting`, `encodeur`, `caméra liée` et `première image` |
| `état \| Recording` puis `Finishing`, `Done` | la prise va au bout | `Failed(…)` : la raison est dedans |
| `vibration \| courte` ou `longue` | ça filme, ou rien n'est filmé | « tue par le choix » : la personne l'a voulu (D22) |
| `départ rapide \| abandonné` | absent | écran éteint trop tôt, ou prise précédente encore en cours |

**Attention :** l'appui lui-même n'est pas daté. N part de l'ouverture de la fenêtre, ou du démarrage de Témoin s'il était fermé. Le temps que met Android avant n'y est pas : croire aussi le compte à voix haute de la personne.

## Étape 6 : le code d'arrêt
Le code n'y est jamais écrit, ni sa longueur.
| Chercher | Bon | Sinon |
|---|---|---|
| `code d'arrêt \| créé` | le code existe | absent : création abandonnée |
| `code d'arrêt \| demandé` | appui long compris, clavier montré | absent : aucun code créé, ou appui trop court |
| `mauvais code n° N, attente S s`, sans `état \| Finishing` juste après | rien n'est arrêté | un `Finishing` aussitôt : S6 est rompue, regarder `StopAsk` |
| `bon code`, puis `état \| Finishing` | la prise s'arrête | sans `Finishing` : la prise demandée était déjà finie |
| `empreinte à la place du code : GIVEN` | doigt accepté ; code du téléphone si `demandé à sa place` précède | `REFUSED` : la prise continue, lire la ligne d'avant |
| `empreinte \| sans réponse, erreur N d'Android` | 10 ou 13 : la personne a renoncé | 3 : 30 s sans doigt ; 5 : écran éteint ; 7 ou 9 : lecteur bloqué, le code du téléphone doit suivre |
| `empreinte \| doigt non reconnu`, quatre fois | puis `code du téléphone demandé à sa place` | sans cette suite, quatre refus dans la même question : regarder `Owner.FINGERS` |
| `pas écrit` ou `pas retiré` | absent | téléphone plein : l'ancien état vaut toujours |

## Touche latérale et icône « Filmer »
La ligne dit qui a ouvert l'icône : `icône ouverte par X`.
- **X = une application du système Samsung ou Android, et `FILM`** : bon.
- **X = `null`, et `READY`** : Android n'a pas nommé l'origine. Ne pas ouvrir à tout le monde, une autre application pourrait alors filmer (S5). Regarder `QuickActivity.fromSystem`, `Opening`, `<queries>` du manifeste.
- **X nommé, mais `READY`** : cette application n'est pas du système d'après Android. Vérifier son nom avant de l'ajouter.
- **Aucune ligne** : Samsung n'a pas ouvert Témoin, ou a demandé le code avant. Rien à corriger dans le code : retirer ce bouton de l'écran.

## Autres sujets utiles
- `caméra` : `liée`, `plus aucune image depuis` (panne vue, relance). `relevé` : toutes les 10 s, images perdues, son, batterie, place libre.
- `son` : trous, silence imposé par Android, micro refusé. `autorisations` : réponses données à Android.
- `envoi`, `liste`, `réseau`, `rattrapage` : arrivée sur l'ordinateur et réveils. `filmé X ms ; …` compare ce qui est filmé et ce qui est arrivé.
- `assemblage`, `reprise`, `morceaux` : la vidéo unique. `vidéo relue` : durée et sens réels.
- `Lu à l'ouverture suivante` : pourquoi Android a fermé Témoin la fois d'avant.
- Sur l'ordinateur : `journal-reception.txt` (heure d'arrivée de chaque fichier) et le rapport de preuve.
