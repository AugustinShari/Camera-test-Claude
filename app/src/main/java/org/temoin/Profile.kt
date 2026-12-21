package org.temoin

/**
 * Profils d'utilisation (Q2D), choisis au premier lancement et modifiables ensuite.
 * Un profil ne règle que le comportement : il ne touche jamais aux adresses de stockage, aux mots de passe,
 * et ne désactive jamais en silence une protection déjà en place (clé de chiffrement, codes).
 */
enum class Profile(val key: String, val title: String, val summary: String, val details: List<String>) {
    SIMPLE("simple", "Simple", "Filmer en un geste et mettre la vidéo à l'abri, sans rien gérer.", listOf(
        "Morceaux de 2 s envoyés pendant la prise, version légère d'abord",
        "Pleine qualité envoyée en Wi-Fi",
        "Vidéos Témoin gardées aussi sur le téléphone",
    )),
    PROTEGE("protege", "Protégé", "Situations à risque : téléphone arraché ou saisi, pression pour arrêter ou effacer.", listOf(
        "Chiffrement de bout en bout : ni le NAS ni un téléphone saisi ne peuvent relire les vidéos",
        "Code d'arrêt (et code de contrainte facultatif)",
        "Vidéos Témoin retirées de ce téléphone dès que toutes les destinations les ont reçues (rien d'autre n'est touché)",
        "Alerte SMS aux proches en un appui",
    )),
    CREATEUR("createur", "Créateur", "Qualité maximale pour vos vidéos et, bientôt, vos directs.", listOf(
        "Pleine qualité uniquement (pas de version légère), aussi en données mobiles",
        "Morceaux de 6 s, moins de fichiers",
        "Double caméra activée si le téléphone le permet",
    ));

    fun apply(s: Settings, dualSupported: Boolean) {
        when (this) {
            SIMPLE -> { s.segmentSeconds = 2; s.lightFirst = true; s.fullOnMobile = false; s.deleteAfterUpload = false; s.dualCamera = false }
            PROTEGE -> { s.segmentSeconds = 2; s.lightFirst = true; s.fullOnMobile = false; s.deleteAfterUpload = true; s.dualCamera = false }
            CREATEUR -> { s.segmentSeconds = 6; s.lightFirst = false; s.fullOnMobile = true; s.deleteAfterUpload = false; s.dualCamera = dualSupported }
        }
        s.profile = key
    }

    /** Ce qu'il reste à faire pour que le profil protège vraiment (affiché dans les réglages). */
    fun missing(s: Settings): List<String> = buildList {
        if (!s.storageConfigured) add("configurer au moins une destination (NAS, ordinateur ou S3)")
        if (this@Profile == PROTEGE) {
            if (!s.encrypt) add("créer votre clé de secours (chiffrement)")
            if (s.stopPin.isEmpty()) add("choisir un code d'arrêt")
            if (s.alertNumbers.isBlank()) add("indiquer les numéros de vos proches pour l'alerte (facultatif)")
        }
    }

    companion object {
        fun of(key: String): Profile? = entries.firstOrNull { it.key == key }
    }
}
