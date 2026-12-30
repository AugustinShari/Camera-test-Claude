package org.temoin.essai

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.temoin.essai.ui.lengthText
import org.temoin.essai.ui.whenText
import java.time.LocalDate
import java.time.LocalDateTime

/** Les dates et les durées de « Mes vidéos », dites comme on les dit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WhenTest {
    @get:Rule val screen = createComposeRule()

    private fun <T> said(items: List<T>, say: @Composable (T) -> String): List<String> {
        var all = emptyList<String>()
        screen.setContent { all = items.map { say(it) } }
        screen.waitForIdle()
        return all
    }

    @Test fun days() {
        val today = LocalDate.of(2027, 1, 1)
        val at = listOf("2027-01-01T00:01", "2026-12-31T23:59", "2026-12-30T09:05", "2025-03-02T18:00")
        assertEquals(
            listOf("Aujourd'hui, 00:01", "Hier, 23:59", "30 décembre 2026, 09:05", "2 mars 2025, 18:00"),
            said(at) { whenText(LocalDateTime.parse(it), today) },
        )
    }

    @Test fun sameYear() = assertEquals(
        listOf("22 décembre, 09:20"),
        said(listOf(LocalDateTime.of(2026, 12, 22, 9, 20))) { whenText(it, LocalDate.of(2026, 12, 29)) },
    )

    @Test fun lengths() = assertEquals(
        listOf("0 s", "1 s", "42 s", "1 min 00 s", "1 min 16 s", "59 min 59 s", "1 h 02 min"),
        said(listOf(0L, 300L, 42_900L, 60_000L, 76_000L, 3_599_000L, 3_720_000L)) { lengthText(it) },
    )
}
