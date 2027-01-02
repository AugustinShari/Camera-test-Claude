package org.temoin.essai

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.temoin.capture.Facing
import org.temoin.capture.Problem
import org.temoin.envoi.Link
import org.temoin.essai.first.Trial
import org.temoin.essai.quick.Quick
import org.temoin.essai.quick.Vibration
import org.temoin.essai.send.Mobile
import org.temoin.essai.send.MobileChoice
import org.temoin.essai.send.Outside
import org.temoin.essai.send.Shelter
import org.temoin.essai.stop.Why
import org.temoin.essai.take.Failure
import org.temoin.essai.take.TakeState
import org.temoin.essai.take.Unfinished
import org.temoin.essai.take.Video
import org.temoin.essai.take.Whereabouts
import org.temoin.essai.ui.ComputerOffers
import org.temoin.essai.ui.ComputerPage
import org.temoin.essai.ui.DeleteScreen
import org.temoin.essai.ui.DiagnosticCard
import org.temoin.essai.ui.DiagnosticScreen
import org.temoin.essai.ui.FilmActions
import org.temoin.essai.ui.FilmScreen
import org.temoin.essai.ui.HelpScreen
import org.temoin.essai.ui.NewCodeScreen
import org.temoin.essai.ui.OwnerCodeScreen
import org.temoin.essai.ui.PermissionScreen
import org.temoin.essai.ui.PermissionsPage
import org.temoin.essai.ui.QuickPage
import org.temoin.essai.ui.ScanScreen
import org.temoin.essai.ui.Seen
import org.temoin.essai.ui.SettingsActions
import org.temoin.essai.ui.MobileScreen
import org.temoin.essai.ui.QuickActions
import org.temoin.essai.ui.QuickScreen
import org.temoin.essai.ui.SettingsScreen
import org.temoin.essai.ui.StopCodeScreen
import org.temoin.essai.ui.StrangerScreen
import org.temoin.essai.ui.TemoinTheme
import org.temoin.essai.ui.TrialPage
import org.temoin.essai.ui.VideoActions
import org.temoin.essai.ui.VideosScreen
import java.io.File
import java.time.LocalDateTime

/** Chaque écran en image, à la taille du Galaxy S25 Ultra, téléphone droit puis couché. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class ScreensTest(private val sense: String, private val size: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(name: String, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers("+fr-$size-hdpi")
        rule.activityRule.scenario.recreate()
        rule.mainClock.autoAdvance = false
        rule.setContent { TemoinTheme(content) }
        rule.mainClock.advanceTimeBy(500)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$sense-$name.png")
    }

    private fun film(name: String, state: TakeState, shelter: Shelter = Shelter(null)) = show(name) {
        FilmScreen(state, shelter, Facing.BACK, Facing.entries, FilmActions()) {
            Box(Modifier.fillMaxSize().background(Color(0xFF8FA3B5)))
        }
    }

    @Test fun ready() = film("1-pret", TakeState.Ready)
    @Test fun starting() = film("2-demarrage", TakeState.Starting())
    @Test fun anotherComputer() = show("9-autre-ordinateur") { StrangerScreen {} }
    @Test fun recording() = film("3-en-cours", TakeState.Recording(0))
    @Test fun safe() = film("3-a-l-abri", TakeState.Recording(0), Shelter(Link.GOOD, safeUntilMs = 72_000))
    @Test fun late() = film("3-en-retard", TakeState.Recording(-90_000), Shelter(Link.GOOD, safeUntilMs = 12_000))
    @Test fun offline() = film("3-sans-reseau", TakeState.Recording(0), Shelter(Link.SILENT, online = false))
    @Test fun readyLinked() = film("1-pret-relie", TakeState.Ready, Shelter(Link.GOOD))
    @Test fun readySilent() = film("1-pret-muet", TakeState.Ready, Shelter(Link.SILENT))
    @Test fun readyMute() = film("1-pret-sans-son", TakeState.Ready, Shelter(null, mute = true))
    @Test fun sending() = film("6-envoi", TakeState.Done("a"), Shelter(Link.GOOD, take = "a", safeUntilMs = 9))
    @Test fun arrived() = film("6-a-l-abri", TakeState.Done("a"), Shelter(Link.GOOD, take = "a", arrived = setOf("a")))
    @Test fun trouble() = film("4-incident", TakeState.Recording(0, setOf(Problem.CAMERA_LOST)))
    @Test fun finishing() = film("5-fin", TakeState.Finishing())
    @Test fun done() = film("6-terminee", TakeState.Done("a"))
    @Test fun failed() = film("7-echec", TakeState.Failed(Failure.CAMERA))
    @Test fun videos() = show("8-videos") {
        val at = LocalDateTime.of(2026, 12, 24, 14, 32)
        val videos = listOf(
            Video("c", at, File("c"), 76_000, Whereabouts.SAFE),
            Video("d", at.minusHours(1), File("d"), 42_000, Whereabouts.LIGHT),
            Video("b", at.minusHours(3), File("b"), 42_000, Whereabouts.WAITING),
            Video("a", at.minusHours(30), File("a"), 3_700_000),
            Video("e", at.minusMonths(13), File("e"), 9_000_000, unfinished = Unfinished.ROOM),
        )
        VideosScreen(videos, true, VideoActions(), at.toLocalDate())
    }
    private fun settings(
        name: String, shelter: Shelter, outside: Outside? = null, code: Boolean = false,
    ) = show(name) {
        SettingsScreen(BuildConfig.VERSION_NAME, shelter, false, outside, MobileChoice(), Vibration.ALWAYS, code,
            null, SettingsActions())
    }
    @Test fun diagnosticKept() = show("18-diagnostic") { DiagnosticCard(true, SettingsActions()) }
    @Test fun diagnosticCut() = show("18-diagnostic-coupe") { DiagnosticCard(false, SettingsActions()) }
    @Test fun outsideInstall() = settings("14-dehors-installer", Shelter(Link.GOOD), Outside.NOT_INSTALLED)
    @Test fun outsideOff() = settings("14-dehors-eteint", Shelter(Link.GOOD), Outside.OFF)
    @Test fun outsideScan() = settings("14-dehors-code", Shelter(Link.GOOD), Outside.COMPUTER_WITHOUT)
    @Test fun outsideReady() = settings("14-dehors-pret", Shelter(Link.GOOD), Outside.READY)
    private fun mobile(name: String, choice: MobileChoice) = show(name) { MobileScreen(choice, {}, {}) }
    @Test fun mobileLight() = mobile("15-mobile-legere", MobileChoice())
    @Test fun mobileBoth() = mobile("15-mobile-les-deux", MobileChoice(Mobile.BOTH, hd = false))
    @Test fun mobileHigh() = mobile("15-mobile-haute", MobileChoice(Mobile.HIGH))
    private fun quick(name: String, quick: Quick, samsung: Boolean) =
        show(name) { QuickScreen(quick, QuickActions(tile = {}, samsung = samsung), {}) }
    @Test fun quickNone() = quick("16-rapide-aucun", Quick(), true)
    @Test fun quickBoth() = quick("16-rapide-samsung", Quick(tile = true, icon = true), true)
    @Test fun quickAwake() = show("16-rapide-pret") { QuickScreen(Quick(tile = true), QuickActions(awake = {}), {}) }
    @Test fun quickOther() = quick("16-rapide-autre", Quick(icon = true), false)
    private fun code(name: String, wrong: Boolean = false, wait: Int = 0, alert: Int? = null) =
        show(name) { StopCodeScreen(alert?.let { stringResource(it) }, wrong, wait, false, {}, {}, {}) }
    @Test fun codeAlert() = code("17-code-image-coupee", wrong = true, alert = R.string.problem_camera)
    @Test fun codeAsked() = code("17-code")
    @Test fun codeWrong() = code("17-code-mauvais", wrong = true)
    @Test fun codeWait() = code("17-code-attente", wait = 28)
    private fun deleteCode(name: String, count: Int, wrong: Boolean = false) =
        show(name) { OwnerCodeScreen(Why.DELETE, count, wrong, 0, false, {}, {}, {}) }
    @Test fun codeToDelete() = deleteCode("17-code-supprimer", 1)
    @Test fun codeToDeleteAll() = deleteCode("17-code-supprimer-tout", 12, wrong = true)
    private fun linkCode(name: String, why: Why) =
        show(name) { OwnerCodeScreen(why, 0, false, 0, false, {}, {}, {}) }
    @Test fun codeToLink() = linkCode("17-code-relier", Why.LINK)
    @Test fun codeToUnlink() = linkCode("17-code-retirer", Why.UNLINK)
    @Test fun codeNew() = show("17-code-nouveau") { NewCodeScreen({}, {}) }
    @Test fun codeThere() = settings("17-code-reglages", Shelter(null), code = true)
    @Test fun arrivedLightNext() = film("6-copie-legere-suite", TakeState.Done("a"),
        Shelter(Link.GOOD, take = "a", light = setOf("a")))
    @Test fun arrivedLight() = film("6-copie-legere", TakeState.Done("a"),
        Shelter(Link.GOOD, take = "a", waitsWifi = true, light = setOf("a")))
    @Test fun settingsNone() = settings("9-reglages-sans", Shelter(null))
    @Test fun settingsGood() = settings("9-reglages-relie", Shelter(Link.GOOD))
    @Test fun settingsSilent() = settings("9-reglages-muet", Shelter(Link.SILENT))
    @Test fun settingsStranger() = settings("9-reglages-autre", Shelter(Link.STRANGER))
    @Test fun scan() = show("9-relier") { ScanScreen({}, {}) { seen -> LaunchedEffect(Unit) { seen(Seen.Wrong) } } }
    private fun some(n: Int, where: Whereabouts) =
        List(n) { Video("$where$it", LocalDateTime.of(2026, 12, 24, 14, it), File("a"), 60_000, where) }
    @Test fun deleteSafe() = show("13-supprimer") { DeleteScreen(some(1, Whereabouts.SAFE), false, {}, {}) }
    @Test fun deleteOnly() = show("13-supprimer-unique") { DeleteScreen(some(1, Whereabouts.WAITING), false, {}, {}) }
    @Test fun deleteLight() = show("13-supprimer-legere") { DeleteScreen(some(1, Whereabouts.LIGHT), false, {}, {}) }
    @Test fun deleteAll() = show("13-tout") {
        val all = some(5, Whereabouts.SAFE) + some(3, Whereabouts.LIGHT) + some(2, Whereabouts.PHONE_ONLY)
        DeleteScreen(all, true, {}, {})
    }
    @Test fun diagnostic() = show("10-diagnostic") {
        DiagnosticScreen(List(40) { "15:00:0$it.120 | +$it.120 s | relevé | 300 images, 0 perdues" }) {}
    }
    @Test fun permission() = show("11-autorisation") { PermissionScreen(false, {}, {}) }
    @Test fun permissionRefused() = show("12-autorisation-refusee") { PermissionScreen(true, {}, {}) }

    @Test fun help() = show("18-aide") { HelpScreen({}, {}, {}) }
    @Test fun welcomePermissions() = show("19-page-1") { PermissionsPage(false, false, {}, {}) }
    @Test fun welcomeRefused() = show("19-page-1-refusee") { PermissionsPage(true, false, {}, {}) }
    private fun computer(name: String, link: Link?) =
        show("19-page-2-$name") { ComputerPage(Shelter(link), false, ComputerOffers()) }
    @Test fun welcomeComputer() = computer("sans", null)
    @Test fun welcomeAsking() = computer("appel", Link.UNKNOWN)
    @Test fun welcomeLinked() = computer("reliee", Link.GOOD)
    @Test fun welcomeSilent() = computer("muette", Link.SILENT)
    private fun trial(name: String, trial: Trial, shelter: Shelter = Shelter(Link.GOOD)) =
        show("19-page-3-$name") { TrialPage(trial, TakeState.Ready, shelter, {}, {}, {}) }
    @Test fun trialFirst() = trial("avant", Trial.None)
    @Test fun trialSending() = trial("envoi", Trial.Filmed("a"))
    @Test fun trialArrived() = trial("arrivee", Trial.Filmed("a"), Shelter(Link.GOOD, arrived = setOf("a")))
    @Test fun trialLight() =
        trial("legere", Trial.Filmed("a"), Shelter(Link.GOOD, waitsWifi = true, light = setOf("a")))
    @Test fun trialWaiting() = trial("attend", Trial.Filmed("a"), Shelter(Link.SILENT))
    @Test fun trialFailed() = trial("ratee", Trial.Failed(Failure.CAMERA))
    @Test fun trialRefused() = trial("refusee", Trial.Filmed("a"), Shelter(Link.PASSWORD))
    @Test fun welcomeAgain() = show("19-page-1-revue") { PermissionsPage(false, true, {}, {}) }
    @Test fun welcomePassword() = computer("refus", Link.PASSWORD)
    @Test fun trialFilming() = show("20-essai-en-cours") {
        FilmScreen(TakeState.Recording(0), Shelter(Link.GOOD), Facing.BACK, Facing.entries, FilmActions(), true) {}
    }

    /** Écriture d'Android au plus grand : la consigne pour arrêter et les boutons restent entiers. */
    private fun big(name: String, content: @Composable () -> Unit) = show("21-grand-$name") {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, 2f), content = content)
    }
    private fun bigFilm(name: String, state: TakeState) = big(name) {
        FilmScreen(state, Shelter(Link.GOOD), Facing.BACK, Facing.entries, FilmActions()) {}
    }
    @Test fun bigReady() = bigFilm("pret", TakeState.Ready)
    @Test fun bigFilming() = bigFilm("filme", TakeState.Recording(0))
    @Test fun bigComputer() = big("page-2") { ComputerPage(Shelter(null), false, ComputerOffers()) }
    @Test fun bigSilent() =
        big("page-3") { TrialPage(Trial.Filmed("a"), TakeState.Ready, Shelter(Link.SILENT), {}, {}, {}) }

    @Test fun welcomeQuick() = show("19-page-4") { QuickPage(false, {}, {}) }
    @Test fun welcomeQuickThere() = show("19-page-4-pose") { QuickPage(true, {}, {}) }
    @Test fun welcomeQuickOldCode() = show("19-page-4-ancien-code") { QuickPage(false, {}, {}, lostCode = true) }
    @Test fun welcomeQuickByHand() = show("19-page-4-a-la-main") { QuickPage(false, null, {}) }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun senses() = listOf(arrayOf("droit", "w412dp-h892dp-port"), arrayOf("couche", "w892dp-h412dp-land"))
    }
}
