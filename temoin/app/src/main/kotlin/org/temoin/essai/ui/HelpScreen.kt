package org.temoin.essai.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R

/** « Aide » : ce que veulent dire les signes, où regarder ses vidéos, et ce que Témoin ne promet pas. */
@Composable
fun HelpScreen(onBack: () -> Unit, onWelcome: () -> Unit, onInstaller: () -> Unit) = Column(
    Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding().verticalScroll(rememberScrollState()),
) {
    ScreenTitle(stringResource(R.string.help), onBack)
    Panel {
        Heading(R.string.help_safe)
        Sign(Icons.Shield, Colors.Good, R.string.help_safe_yes)
        Sign(Icons.Clock, Colors.Wait, R.string.help_safe_soon)
        Sign(Icons.Warning, Colors.Record, R.string.help_safe_no)
    }
    Panel {
        Heading(R.string.help_computer)
        Text(stringResource(R.string.help_computer_text), fontSize = 16.sp, lineHeight = 22.sp)
        SecondButton(stringResource(R.string.welcome_installer), Modifier.fillMaxWidth(), onInstaller)
    }
    Panel {
        Heading(R.string.help_welcome)
        SecondButton(stringResource(R.string.help_welcome_open), Modifier.fillMaxWidth(), onWelcome)
    }
    Panel {
        Heading(R.string.help_limits)
        for (limit in LIMITS) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("•", fontSize = 16.sp)
            Text(stringResource(limit), fontSize = 16.sp, lineHeight = 22.sp)
        }
    }
}

@Composable
private fun Sign(icon: ImageVector, color: Color, text: Int) =
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(24.dp), color)
        Text(stringResource(text), fontSize = 16.sp, lineHeight = 22.sp)
    }

/** Section 7 du cahier des charges, « Ce que l'application ne promet pas ». */
private val LIMITS = listOf(
    R.string.limit_off, R.string.limit_last, R.string.limit_hidden, R.string.limit_phone, R.string.limit_thief,
    R.string.limit_computer, R.string.limit_hacked, R.string.limit_proof,
)
