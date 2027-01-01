# Témoin en deux diagrammes

Ils décrivent la première version (V1), telle qu'elle est définie dans `CAHIER-DES-CHARGES.md`. En cas de différence, c'est le cahier des charges qui compte.
GitHub les affiche tout seul. Pour les modifier, voir la fin de cette page.

## 1. Ce que fait Témoin

De haut en bas : la vidéo part du téléphone pendant que l'on filme, et finit en un seul fichier sur l'ordinateur.
La couleur dit où l'on en est. Les numéros F1 à F13 sont ceux du cahier des charges.

```mermaid
flowchart TB
    subgraph TEL["📱 Sur le téléphone"]
        direction TB
        qr["<b>Relier l'ordinateur</b><br/>en scannant son QR code<br/>F5 · étape 2"]
        lancer["<b>Lancer en un geste</b><br/>même téléphone verrouillé<br/>F3 · étape 5"]
        filmer["<b>Filmer</b><br/>droit ou couché, écran éteint<br/>F1, F2 · étape 1"]
        arreter["<b>Arrêter</b><br/>appui long<br/>F4 · étape 1"]
        code["<b>Code d'arrêt</b><br/>facultatif<br/>F12 · étape 6"]
        envoyer["<b>Envoyer pendant la prise</b><br/>F6 · étape 2"]
        rattraper["<b>Rattraper après une coupure</b><br/>ou un redémarrage<br/>F7 · étape 3"]
        videos["<b>Mes vidéos</b><br/>lire, supprimer, renvoyer<br/>F11 · étapes 3 bis et 7"]
        diag["<b>Fichier de diagnostic</b><br/>partagé par vous seul<br/>F13 · étape 1"]
    end

    subgraph TRAJET["🔒 Le trajet, toujours chiffré"]
        direction LR
        maison["<b>À la maison</b><br/>par le Wi-Fi<br/>F6 · étape 2"]
        dehors["<b>Dans la rue</b><br/>4G ou 5G, avec Tailscale<br/>copie légère d'abord,<br/>ou haute qualité : au choix<br/>F8 · étape 4"]
    end

    subgraph PC["💻 Sur l'ordinateur Windows"]
        direction TB
        recevoir["<b>Recevoir et garder</b><br/>le téléphone ne peut rien y effacer<br/>étape 2"]
        etat["<b>Dire au téléphone<br/>que c'est à l'abri</b><br/>F10 · étapes 3 et 7"]
        assembler["<b>Une seule vidéo par prise</b><br/>F9 · étape 2"]
    end

    lancer --> filmer
    filmer --> arreter
    code -.->|protège| arreter
    filmer --> envoyer
    filmer -.->|raconte la prise| diag
    arreter --> videos
    envoyer --> TRAJET
    envoyer <-->|réseau perdu, puis revenu| rattraper
    TRAJET --> PC
    qr -.->|une seule fois| envoyer
    recevoir --> assembler
    recevoir --> etat

    classDef afaire fill:#e8eaed,stroke:#6b7280,color:#111827
    classDef encours fill:#ffe3b3,stroke:#b45309,color:#111827,stroke-width:3px
    classDef valide fill:#c7f0d2,stroke:#15803d,color:#111827,stroke-width:3px

    class filmer,arreter,diag,envoyer,maison,qr,recevoir,assembler,rattraper,videos,dehors,lancer valide
    class code,etat encours
```

⬜ gris : à faire · 🟧 orange : étape en cours · 🟩 vert : « validé » par vous sur votre téléphone

## 2. Ce que vous pouvez faire

Chaque losange est un choix. Dès que la caméra est autorisée, vous pouvez filmer, même si rien d'autre n'est réglé.

```mermaid
flowchart TB
    debut(["Vous ouvrez Témoin"]) --> premiere{"Première fois ?"}

    premiere -->|oui| droits["Autoriser la caméra et le micro"]
    droits --> relier{"Relier votre<br/>ordinateur ?"}
    relier -->|maintenant| qr["Scanner son QR code"]
    qr --> essai["Vidéo d'essai de 5 secondes :<br/>« bien arrivée »"]
    essai -->|"ou « Plus tard »"| rapide["Ajouter le bouton rapide"]
    relier -->|plus tard| rapide
    rapide --> accueil

    premiere -->|non| accueil["<b>Écran Filmer</b>"]
    accueil --> choix{"Que voulez-vous<br/>faire ?"}

    choix -->|filmer| camera["Choisir la caméra :<br/>arrière ou avant"]
    camera --> prise["<b>La prise est en cours</b>"]
    geste(["Bouton rapide : caméra arrière,<br/>même téléphone verrouillé"]) --> prise
    prise --> reseau{"L'ordinateur<br/>est joignable ?"}
    reseau -->|oui| vert["🟢 1 min 12 s déjà à l'abri"]
    reseau -->|pas en ce moment| orange["🟠 Gardé sur le téléphone,<br/>partira tout seul"]
    reseau -->|aucun ordinateur relié| rouge["🔴 Attention :<br/>rien n'est envoyé"]

    orange -->|le réseau revient| vert
    prise --> geste2{"Vous touchez le<br/>bouton rouge"}
    geste2 -->|appui court| continue["La prise continue"]
    geste2 -->|appui long| aCode{"Code d'arrêt<br/>créé ?"}
    aCode -->|non| fin["<b>La prise s'arrête</b>"]
    aCode -->|oui| doigt{"Votre empreinte<br/>digitale"}
    doigt -->|reconnue| fin
    doigt -->|pas lue, ou « Taper mon code »| saisie{"Vous entrez<br/>le code"}
    saisie -->|bon code| fin
    saisie -->|mauvais code| continue

    fin -->|prêt à recommencer| accueil
    choix -->|retrouver| liste["<b>Mes vidéos</b>"]
    liste --> lire["Lire"]
    liste --> abri{"Retirer du téléphone :<br/>déjà à l'abri ?"}
    abri -->|oui| doigt1["Votre empreinte digitale,<br/>sinon votre code d'arrêt"] --> retirer["Retirée du téléphone,<br/>la copie de l'ordinateur reste"]
    abri -->|"non, c'est la seule copie"| doigt2["Votre empreinte digitale,<br/>sinon votre code d'arrêt"] --> perdue["Retirée : elle est perdue"]
    liste --> partager["Partager le diagnostic"]

    choix -->|régler| reglages["<b>Réglages</b>"]
    reglages --> r1["Mon ordinateur :<br/>relier, vérifier, retirer"]
    reglages --> r2["Bouton rapide"]
    reglages --> r4["Vibration : toujours,<br/>seulement en cas de problème, ou jamais"]
    reglages --> r3["Code d'arrêt : créer ou changer,<br/>avec votre empreinte digitale"]
    reglages --> r5["Aide : les signes « à l'abri »,<br/>revoir les quatre pages,<br/>ce que Témoin ne peut pas faire"]
    reglages --> partager

    vert --> regarder(["Sur l'ordinateur :<br/>double-clic pour regarder"])

    classDef ecran fill:#dbe7ff,stroke:#1d4ed8,color:#111827,stroke-width:2px
    classDef question fill:#fff3c4,stroke:#a16207,color:#111827
    classDef action fill:#f3f4f6,stroke:#6b7280,color:#111827
    classDef depart fill:#1f2937,stroke:#1f2937,color:#ffffff
    classDef bon fill:#c7f0d2,stroke:#15803d,color:#111827
    classDef attente fill:#ffe3b3,stroke:#b45309,color:#111827
    classDef alerte fill:#ffd0d0,stroke:#b91c1c,color:#111827

    class accueil,prise,liste,reglages ecran
    class premiere,relier,choix,reseau,geste2,aCode,saisie,doigt,abri question
    class camera,droits,qr,essai,rapide,continue,fin,doigt,doigt2,perdue,lire,retirer,partager,r1,r2,r3,r4,r5 action
    class debut,geste,regarder depart
    class vert bon
    class orange attente
    class rouge alerte
```

🟦 bleu : un écran · 🟨 jaune : un choix · ⬜ gris : une action · ⬛ noir : le départ ou l'arrivée

## Mettre à jour

- **Une étape avance ou est validée :** dans le premier diagramme, déplacer le nom de la case de la ligne `afaire` vers une ligne `class … encours` ou `class … valide`.
- **Une fonction change :** corriger d'abord le cahier des charges, puis la case, dans la même modification.
- **Sans rien installer :** ouvrir ce fichier sur GitHub, cliquer sur le crayon, puis sur « Preview » pour voir le résultat avant d'enregistrer. Ou simplement demander le changement dans la conversation.
