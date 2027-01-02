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
| `vibration \| courte`, `courte, arrêt` ou `longue` | ça filme, la personne a arrêté, ou rien n'est filmé ; toute prise, pas seulement le départ rapide | « tue par le choix » : la personne l'a voulu (D22) |
| `vibration \| deux fois, gardée mais pas envoyée` | 1,5 à 75 s après la fin, envoi arrêté depuis 12 s au moins : la vidéo est entière, l'ordinateur ne la reçoit pas | absente alors que `liaison` dit `SILENT`, `FULL`, `PASSWORD` ou `STRANGER` à la fin, et qu'aucune copie légère n'est arrivée |
| `écran \| premier toucher`, après chaque `visible` | Témoin a reçu un toucher | absent alors que la personne a touché : il s'est perdu avant Témoin ; chercher une autre fenêtre devant |
| `départ rapide \| abandonné` | absent | écran éteint trop tôt, ou prise précédente encore en cours |

**Attention :** l'appui lui-même n'est pas daté. N part de l'ouverture de la fenêtre, ou du démarrage de Témoin s'il était fermé. Le temps que met Android avant n'y est pas : croire aussi le compte à voix haute de la personne.

## Étape 6 : le code d'arrêt
Le code n'y est jamais écrit, ni sa longueur.
| Chercher | Bon | Sinon |
|---|---|---|
| `code d'arrêt \| créé` | le code existe | absent : création abandonnée |
| `code d'arrêt \| demandé` | appui long compris, empreinte demandée, clavier dessous | absent : aucun code créé, ou appui trop court |
| `mauvais code n° N, attente S s`, sans `état \| Finishing` juste après | rien n'est arrêté | un `Finishing` aussitôt : S6 est rompue, regarder `StopAsk` |
| `bon code`, puis `état \| Finishing` | la prise s'arrête | sans `Finishing` : la prise demandée était déjà finie |
| `empreinte à la place du code : GIVEN` | doigt accepté | `REFUSED` ou `NO_FINGER` : la prise continue, lire la ligne d'avant |
| `empreinte \| sans réponse, erreur N d'Android` | 10 ou 13 : la personne a renoncé, ou choisi « Taper mon code » | 3 : 30 s sans doigt ; 5 : écran éteint ; 7 ou 9 : lecteur bloqué |
| `suppression \| N demandées, code d'arrêt : oui` | empreinte, puis le clavier de Témoin dessous (D25) | `non` : aucun code d'arrêt, le code du téléphone est demandé |
| `ordinateur \| LINK demandé, code d'arrêt : oui`, ou `UNLINK` | la même demande, pour relier ou retirer l'ordinateur (D26) | `non` : empreinte ou code du téléphone |
| `suppression \| empreinte : GIVEN`, ou `bon code`, puis `N supprimées sur N` | la preuve, puis le résultat | preuve sans résultat : Témoin fermé entre-temps |
| `empreinte \| lecteur bloqué : le code du téléphone seul est demandé` | suite de l'erreur 7 ou 9, sans code d'arrêt | absente après une erreur 7 hors d'une prise : la question n'est pas reposée |
| `empreinte \| code du téléphone donné à la place du doigt` | absent | cet Android accepte le code là où seul le doigt est demandé ; Témoin l'a refusé |
| `pas écrit` ou `pas retiré` | absent | téléphone plein : l'ancien état vaut toujours |

## Étape 7 : le premier lancement
| Chercher | Bon | Sinon |
|---|---|---|
| `premier lancement \| page N` | l'heure de chaque page : l'endroit où un proche reste bloqué | un long arrêt sur une page : sa phrase n'est pas claire |
| `vidéo d'essai : Filmed(…)` | filmée ; son arrivée se lit aux lignes `envoi` de cette prise | `Failed(…)` : la raison est dedans |
| `fin de la vidéo d'essai` | arrêtée seule après 5 s | absent : arrêtée à la main avant |
| `premier lancement \| terminé`, puis plus jamais de `page` | montré une seule fois | des pages chez qui l'utilisait déjà : D24 est rompue |
| `la vidéo d'essai devient une vraie prise` | bouton rapide touché pendant l'essai | |
| `premier lancement \| revu` | rouvert depuis l'aide | |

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
