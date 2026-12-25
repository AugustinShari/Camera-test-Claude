package org.temoin.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.io.path.createTempDirectory

/** Images des écrans du logiciel, sans affichage : ./gradlew :desktop:captures (dossier desktop/build/captures). */
object DesktopScreens {
    private fun shot(name: String, w: Int = 940, h: Int = 760, waitMs: Long = 300, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(w * 3 / 2, h * 3 / 2, Density(1.5f)) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFF453A), onPrimary = Color.White)) { Surface(Modifier.fillMaxSize()) { androidx.compose.foundation.layout.Box(Modifier.padding(16.dp)) { content() } } }
        }
        val t = System.nanoTime(); var img = scene.render(0)
        while (System.nanoTime() - t < waitMs * 1_000_000) { Thread.sleep(50); img = scene.render(System.nanoTime() - t) }
        File("build/captures").mkdirs(); File("build/captures/$name.png").writeBytes(img.encodeToData()!!.bytes); scene.close()
    }

    @JvmStatic fun main(args: Array<String>) {
        val cfg = createTempDirectory().toFile(); val app = AppState(cfg); app.receiver.folder = File(cfg, "reception")
        val dir = File(cfg, "x"); fun v(vararg n: String) = n.map { File(dir, it) }
        val list = listOf(
            Assembler.Recording("2026-12-22_18-42-10", dir, Assembler.State.RECEIVING, detail = "Enregistrement en cours : 3 min 12 s déjà en sécurité ici.", durationMs = 192_000),
            Assembler.Recording("2026-12-22_14-03-55", dir, Assembler.State.WORKING, v("a.mp4"), "Assemblage en cours…", 640_000, progress = 0.55f),
            Assembler.Recording("2026-12-21_22-10-05", dir, Assembler.State.COMPLETE, v("a.mp4"), "Vidéo complète, empreintes vérifiées.", 4_325_000),
            Assembler.Recording("2026-12-21_09-30-00", dir, Assembler.State.LIGHT, v("a.mp4"), "Vidéo complète en version légère ; la haute qualité la remplacera dès qu'elle sera arrivée en entier (35 morceaux sur 152).", 304_000),
            Assembler.Recording("2026-12-20_17-12-44", dir, Assembler.State.PARTIAL, v("a.mp4", "a - haute qualite, incomplete.mp4", "a - camera avant.mp4"), "Enregistrement interrompu ou téléphone hors réseau : tout ce qui est arrivé est assemblé, la suite sera ajoutée si elle arrive. La vidéo est en version légère, celle qui montre le plus ; les passages arrivés en haute qualité sont à côté, dans « a - haute qualite, incomplete.mp4 ».", 75_000),
            Assembler.Recording("2026-12-19_08-00-12", dir, Assembler.State.LOCKED, detail = "Vidéo chiffrée : entrez votre clé de secours pour l'assembler.", durationMs = 60_000))
        shot("1-enregistrements") { RecordingsTab(app, list) }
        File(list[0].dir, Receiver.GONE).apply { parentFile.mkdirs(); writeText("") }
        shot("1-supprimer") { DeleteBar(app, list, list.take(2), asked = true) {} }
        shot("2-aucun-enregistrement") { RecordingsTab(app, emptyList()) }
        shot("3-relier-${args.getOrElse(0) { "sans-tailscale" }}", waitMs = 2500) { ReceiveTab(app) }
        fun net(state: Tailscale.State, vararg phones: Tailscale.Phone, expiry: java.time.Instant? = null) = NetState(Tailscale.Status(state, "mon-pc.tail1.ts.net", phones.toList(), expiry), emptyList())
        shot("4-dehors", h = 1150) { androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
            OutsideCard(net(Tailscale.State.ABSENT)); OutsideCard(net(Tailscale.State.DISCONNECTED)); OutsideCard(net(Tailscale.State.CONNECTED))
            OutsideCard(net(Tailscale.State.CONNECTED, Tailscale.Phone("pixel", true, false))); OutsideCard(net(Tailscale.State.CONNECTED, Tailscale.Phone("pixel", true, true), expiry = java.time.Instant.parse("2027-06-20T10:00:00Z")))
        } }
        kotlin.system.exitProcess(0)
    }
}
