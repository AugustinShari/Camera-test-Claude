package org.temoin.essai.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.temoin.essai.R
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** « Aujourd'hui, 14:32 », « Hier, 18:47 », « 22 décembre, 09:20 », et l'année quand ce n'est plus la même. */
@Composable
fun whenText(at: LocalDateTime, today: LocalDate): String {
    val time = TIME.format(at)
    return when (at.toLocalDate()) {
        today -> stringResource(R.string.when_today, time)
        today.minusDays(1) -> stringResource(R.string.when_yesterday, time)
        else -> (if (at.year == today.year) DAY else DAY_AND_YEAR).format(at)
    }
}

/** « 42 s », « 1 min 16 s », « 1 h 02 min ». Moins d'une seconde se dit une seconde : elle existe. */
@Composable
fun lengthText(ms: Long): String {
    val s = if (ms <= 0) 0 else (ms / 1000).coerceAtLeast(1)
    return when {
        s < 60 -> stringResource(R.string.length_seconds, s)
        s < 3600 -> stringResource(R.string.length_minutes, s / 60, s % 60)
        else -> stringResource(R.string.length_hours, s / 3600, s / 60 % 60)
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.FRENCH)
private val DAY = DateTimeFormatter.ofPattern("d MMMM, HH:mm", Locale.FRENCH)
private val DAY_AND_YEAR = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", Locale.FRENCH)
