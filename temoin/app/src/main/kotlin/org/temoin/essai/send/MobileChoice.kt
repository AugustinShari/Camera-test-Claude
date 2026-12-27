package org.temoin.essai.send

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.temoin.envoi.Allowed

/** Ce qui part en 4G ou 5G : la copie légère seule, elle puis la haute qualité, ou la haute qualité seule. */
enum class Mobile { LIGHT, BOTH, HIGH }

/** Le choix de la personne (décision D17). [hd] : la copie légère est en 720p, sinon en 360p. */
data class MobileChoice(val what: Mobile = Mobile.LIGHT, val hd: Boolean = true) {
    /** Largeur de la copie légère. Null : il n'en faut pas. */
    val lightWidth get() = if (what == Mobile.HIGH) null else if (hd) 1280 else 640

    /** La haute qualité attend un Wi-Fi. */
    val waitsWifi get() = what == Mobile.LIGHT

    fun allowed(metered: Boolean) = when {
        !metered -> Allowed.ALL
        what == Mobile.HIGH -> Allowed.HIGH_ONLY
        what == Mobile.BOTH -> Allowed.LIGHT_FIRST
        else -> Allowed.LIGHT_ONLY
    }

    /** Environ ce que coûte une minute de vidéo, en mégaoctets. Mesuré sur le Galaxy S25 Ultra, 720p excepté. */
    val megabytes get() = (if (what == Mobile.HIGH) 0 else if (hd) 22 else 6) + if (what == Mobile.LIGHT) 0 else 55

    override fun toString() = "$what, copie légère ${lightWidth?.let { "de $it points" } ?: "absente"}"
}

/** Garde le choix d'une ouverture à l'autre. */
class MobileChoices(context: Context) {
    private val saved = context.getSharedPreferences("mobile", Context.MODE_PRIVATE)
    private val flow = MutableStateFlow(read())
    val state: StateFlow<MobileChoice> = flow.asStateFlow()

    private fun read() = MobileChoice(
        Mobile.entries.find { it.name == saved.getString(WHAT, null) } ?: Mobile.LIGHT, saved.getBoolean(HD, true),
    )

    fun choose(choice: MobileChoice) {
        saved.edit().putString(WHAT, choice.what.name).putBoolean(HD, choice.hd).apply()
        flow.value = choice
    }

    private companion object {
        const val WHAT = "ce qui part"
        const val HD = "hd"
    }
}
