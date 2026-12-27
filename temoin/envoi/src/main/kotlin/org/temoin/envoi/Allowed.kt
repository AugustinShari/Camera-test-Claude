package org.temoin.envoi

/** Ce qui a le droit de partir maintenant, d'après le réseau et ce que la personne a choisi (décision D17). */
enum class Allowed {
    /** Wi-Fi : tout. */
    ALL,
    /** Données mobiles : la copie légère seule pendant la prise, la haute qualité dès que la prise est finie. */
    LIGHT_FIRST,
    /** Données mobiles : la haute qualité, sans la copie légère. */
    HIGH_ONLY,
    /** Données mobiles : la copie légère. La haute qualité attend le Wi-Fi. */
    LIGHT_ONLY,
}
