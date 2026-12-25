package org.temoin.essai.diagnostic

/**
 * Dernière barrière avant le fichier de diagnostic : ce qui ressemble à une adresse, un numéro ou une position est
 * remplacé, même s'il arrive dans le message d'une erreur d'Android.
 */
internal object Scrubber {
    private val rules = listOf(
        Regex("[a-zA-Z][a-zA-Z0-9+.-]*://\\S+") to "[adresse]",
        Regex("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+") to "[courriel]",
        Regex("(?i)\\b[\\w-]+(\\.[\\w-]+)*\\.(ts\\.net|local|lan|home|internal)\\b") to "[adresse]",
        Regex("(?i)\\b[0-9a-f]{2}([:-][0-9a-f]{2}){5}\\b") to "[adresse]",
        Regex("(?<![\\d.])\\d{1,3}(\\.\\d{1,3}){3}(?![\\d.])") to "[adresse]",
        Regex("(?i)(?<![\\w:])([0-9a-f]{0,4}:){3,7}[0-9a-f]{1,4}(?![\\w:])") to "[adresse]",
        Regex("-?\\d{1,3}[.,]\\d{4,}\\s*[,;/ ]\\s*-?\\d{1,3}[.,]\\d{4,}") to "[position]",
        Regex("(?<![\\w.+-])(\\+\\d{1,3}|0)[ .-]?\\d([ .-]?\\d{2}){4}(?![\\w-])") to "[numéro]",
        Regex("(?i)\\b(ssid|password|passwd|secret|token|pin)\\b\\s*[=:]\\s*\\S+") to "$1=[retiré]",
    )

    fun clean(text: String): String = rules.fold(text) { t, (pattern, by) -> pattern.replace(t, by) }
}
