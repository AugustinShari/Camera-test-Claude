package org.temoin

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/** État partagé entre le service d'enregistrement et l'interface. */
object RecorderState {
    val recording = MutableStateFlow(false)
    val startedAt = MutableStateFlow(0L)
    val segments = MutableStateFlow(0)
    val pending = MutableStateFlow(0)
    val uploaded = MutableStateFlow(0)
    val uploadError = MutableStateFlow<String?>(null)
    val error = MutableStateFlow<String?>(null)
    val codec = MutableStateFlow("")
    val waitingWifi = MutableStateFlow(false)
    val lightActive = MutableStateFlow(false)
    val dual = MutableStateFlow(false)
    /** Nom du dossier de la prise en cours (null hors enregistrement). */
    val currentSession = MutableStateFlow<String?>(null)
    /** Prises arrêtées mais encore en finalisation (derniers morceaux, fichier complet, horodatage). */
    val finalizing = MutableStateFlow<Set<String>>(emptySet())
    /** Prises que personne d'autre ne doit toucher (ni nettoyage, ni chiffrement après coup) : en cours, ou en finalisation. */
    val busy get() = finalizing.value + setOfNotNull(currentSession.value)
    val encrypted = MutableStateFlow(false)
    /** Code de contrainte saisi : l'écran fait croire à l'arrêt, l'enregistrement et l'envoi continuent. */
    val decoy = MutableStateFlow(false)
    /** Démarrages refusés par le téléphone (caméra prise, mémoire pleine) : l'écran ne doit pas rester au-dessus du verrouillage. */
    val failedStarts = MutableStateFlow(0)

    /** Ce que l'écran montre pendant le faux arrêt : des compteurs qui ne font que se vider, comme après un vrai arrêt. */
    data class Shown(val pending: Int, val uploaded: Int, val error: String?)
    private var frozen = Shown(0, 0, null)
    fun beginDecoy() {
        frozen = Shown(pending.value, uploaded.value, error.value)
        fakes.value += Fake(startedAt.value, System.currentTimeMillis(), counted, counted + segments.value)
        decoy.value = true
    }

    /**
     * Prise que l'historique montre comme terminée alors qu'elle continue : morceaux de [from] exclu à [to] inclus. Absente, elle trahirait le
     * faux arrêt, puisqu'une vraie prise arrêtée est toujours en tête de liste. [removed] : « retirée du téléphone », pour l'écran seulement,
     * avec ce qui manquait alors à chaque destination : après un vrai retrait, ce nombre ne bouge plus.
     */
    data class Fake(val startedAt: Long, val endedAt: Long, val from: Int, val to: Int, val removed: Map<String, Int>? = null)
    val fakes = MutableStateFlow<List<Fake>>(emptyList())
    /** Autres prises qu'on a fait semblant de retirer du téléphone avec le code de contrainte. Oublié au vrai code d'arrêt seulement : si elles revenaient à la fermeture de l'app, elles trahiraient le code. */
    val hidden = MutableStateFlow<Map<String, Map<String, Int>>>(emptyMap())
    private fun store(c: Context) = c.getSharedPreferences("historique", Context.MODE_PRIVATE)
    private fun saved(c: Context): Map<String, Map<String, Int>> = runCatching {
        val j = JSONObject(store(c).getString("retirees", "{}")!!)
        j.keys().asSequence().associateWith { n -> j.getJSONObject(n).let { d -> d.keys().asSequence().associateWith(d::getInt) } }
    }.getOrDefault(emptyMap())
    fun loadHidden(c: Context) { hidden.value = saved(c) }
    /** [now] : la cacher dès maintenant. Faux pour la prise en cours, que l'écran déguise déjà autrement (voir [Fake]) tant que l'app est ouverte. */
    fun hide(c: Context, name: String, missing: Map<String, Int>, now: Boolean) {
        store(c).edit().putString("retirees", JSONObject((saved(c) + (name to missing)).mapValues { JSONObject(it.value) }).toString()).commit()
        if (now) hidden.value += name to missing
    }
    fun unhide(c: Context) { hidden.value = emptyMap(); store(c).edit().clear().apply() }
    /** Morceaux filmés avant le départ affiché (« Filmer » touché pendant un faux arrêt). */
    var counted = 0; private set
    /** Vrai départ, ou vrai arrêt : plus rien à cacher. */
    fun reset() { fakes.value = emptyList(); counted = 0 }

    /**
     * Compteurs à afficher. Les vrais remonteraient à chaque nouveau morceau et trahiraient la prise. Il reste toujours « 1 en attente » :
     * Android laisse la notification d'envoi affichée tant que la prise continue, les deux doivent dire la même chose.
     */
    fun shown(pending: Int, uploaded: Int, error: String?): Shown {
        if (!decoy.value) return Shown(pending, uploaded, error)
        val left = maxOf(1, minOf(frozen.pending, pending))
        return Shown(left, uploaded = frozen.uploaded + maxOf(0, frozen.pending - left), frozen.error).also { frozen = it }
    }

    /** « Filmer » touché pendant le faux arrêt : simuler un nouveau départ (chrono à zéro), l'enregistrement n'a jamais cessé. */
    fun resumeFromDecoy() { startedAt.value = System.currentTimeMillis(); counted += segments.value; segments.value = 0; decoy.value = false }
}
