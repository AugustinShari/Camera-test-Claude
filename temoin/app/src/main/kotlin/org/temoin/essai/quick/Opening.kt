package org.temoin.essai.quick

/** Ce que doit faire la fenêtre rapide quand elle s'ouvre. */
enum class Opening {
    /** Filmer aussitôt. */
    FILM,
    /** Montrer la prise en cours, par exemple depuis sa notification. */
    SHOW,
    /** Ouvrir Témoin comme d'habitude, prêt à filmer. */
    READY,
    ;

    companion object {
        /**
         * [byIcon] : ouverte par l'icône « Filmer », que toute application peut ouvrir. Elle ne filme aussitôt que si
         * la demande vient du téléphone lui-même ([bySystem] : touche latérale, écran d'accueil), donc de la personne
         * (S5). Verrouillé ou non : une application autorisée à s'afficher par-dessus les autres ouvre aussi des
         * fenêtres téléphone verrouillé. [film] : la tuile, que seul Android peut toucher.
         */
        fun of(byIcon: Boolean, film: Boolean, bySystem: Boolean) = when {
            byIcon -> if (bySystem) FILM else READY
            film -> FILM
            else -> SHOW
        }
    }
}
