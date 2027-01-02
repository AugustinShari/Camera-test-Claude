# Sécurité de Témoin

Aucune application ne résiste à toutes les attaques. Cette page dit ce que Témoin 1.0 protège, et ce qu'il ne protège pas.
**Personne d'extérieur au projet n'a encore vérifié son code.**

## Versions suivies
| Version | Suivie ? |
|---|---|
| La dernière de la [page de téléchargement](https://github.com/AugustinShari/Camera-test-Claude/releases/latest), et le logiciel Windows qui l'accompagne | oui |
| 0.9.1 et avant, versions d'essai, logiciels pour Mac et Linux | non |

## Signaler une faille
**N'écrivez aucun détail en public.** Une faille connue de tous avant d'être corrigée met des personnes en danger.

1. Sur la page du projet, ouvrez l'onglet « Security », puis « Report a vulnerability ». Seuls les responsables du projet vous lisent.
2. Ce bouton n'apparaît pas ? Ouvrez une demande publique (« Issues ») **sans aucun détail** : dites seulement que vous cherchez un moyen de contact privé.

Dites la version, le modèle du téléphone, ce que vous avez fait et ce qui s'est passé. N'envoyez ni vidéo, ni photo du carré de votre ordinateur : il contient un mot de passe.

## Ce qui est protégé
| Situation | Ce que fait Témoin |
|---|---|
| Téléphone arraché, cassé ou éteint pendant la vidéo | Ce qui est « à l'abri » est sur l'ordinateur, et lisible |
| Téléphone pris par quelqu'un | Il ne permet ni de lire, ni de modifier, ni d'effacer ce qui est arrivé sur l'ordinateur |
| Wi-Fi ou réseau hostile | L'envoi est chiffré. Un faux ordinateur est refusé, et rien ne lui est envoyé |
| Fausse mise à jour | Android refuse celle qui n'est pas signée avec la clé du projet |
| Autre application du téléphone | Elle ne peut ni lire les vidéos de Témoin, ni lancer une vidéo |
| Quelqu'un de pressé veut arrêter la vidéo | Un appui court n'arrête rien. Le code d'arrêt est demandé, si vous l'avez créé |

## Limites connues
**Le téléphone**
- Éteindre le téléphone ou forcer l'arrêt de Témoin arrête la vidéo. Ouvrir l'appareil photo coupe l'image. Le code d'arrêt n'y peut rien.
- Les secondes pas encore envoyées sont perdues avec le téléphone. Sans réseau, rien ne part.
- Le point vert et la notification d'Android restent visibles : Témoin ne cache pas qu'il filme.
- Qui connaît le code du téléphone peut y ajouter son doigt, puis arrêter, supprimer ou changer d'ordinateur avec.
- Sans code d'arrêt, un appui long suffit pour arrêter, et le code du téléphone suffit pour supprimer ou changer d'ordinateur.
- Sur certains téléphones, Android juge le visage aussi sûr que l'empreinte : votre visage arrête alors aussi la vidéo.
- Téléphone sans verrouillage ni code d'arrêt : changer d'ordinateur ne demande aucune preuve. Supprimer y est refusé.
- Les vidéos encore présentes sur un téléphone pris déverrouillé ne sont pas protégées. Désinstaller Témoin les efface, sans empreinte.
- Après une 0.9.1, les vidéos de celle-ci restent dans le téléphone sans se voir, tant que ses données ne sont pas effacées (voir la [page d'accueil](README.md#installer)).
- Qui tient le téléphone verrouillé peut filmer avec le bouton rapide, et arrêter une vidéo lancée ainsi s'il n'y a pas de code d'arrêt.
- Android 11 ne sait pas effacer le faux écran qu'une autre application poserait sur Témoin. Seul un toucher qui le traverse y est refusé.
- L'accès à la caméra, coupé dans le volet d'Android pendant une vidéo, donnerait des images noires sans alerte. Pas encore essayé.
- Témoin ne résiste pas à un téléphone piraté en profondeur.

**L'ordinateur**
- Un ordinateur volé ou piraté n'est pas protégé : les vidéos y sont lisibles. Activez le chiffrement du disque de Windows.
- Un voleur peut continuer d'envoyer depuis le téléphone. Dans les deux minutes qui suivent une coupure, il peut recouvrir les dernières secondes par de fausses images dans le dossier « Videos ». Les vraies restent dans le dossier « Temoin ».
- Qui obtient le carré de l'ordinateur et atteint son réseau peut y déposer de fausses vidéos et remplir le disque, sauf les 500 derniers Mo. Il ne peut rien y lire ni effacer.
- Le logiciel Windows n'est pas signé : Windows demande une confirmation.

**La preuve et les services extérieurs**
- Témoin ne prouve pas que la scène est vraie, et ne garantit aucune valeur devant un tribunal. Le « rapport de preuve » du logiciel d'ordinateur n'y change rien.
- Google transmet au téléphone l'avis qu'une vidéo a quitté l'ordinateur. Il voit qu'un message passe, et quand, pas son contenu.
- Dehors, la liaison dépend de Tailscale et du compte que vous y créez.
