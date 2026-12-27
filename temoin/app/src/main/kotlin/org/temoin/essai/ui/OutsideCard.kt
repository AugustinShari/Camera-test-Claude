package org.temoin.essai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R
import org.temoin.essai.send.MobileChoice
import org.temoin.essai.send.Outside

/** « Dehors, en 4G ou 5G » : une phrase, la seule chose à faire maintenant, et ce qui partira. */
@Composable
fun OutsideCard(
    outside: Outside, choice: MobileChoice, onTailscale: () -> Unit, onScan: () -> Unit, onChoose: () -> Unit,
) = Panel {
    Text(stringResource(R.string.outside), fontSize = 19.sp, fontWeight = FontWeight.Bold)
    val text = when (outside) {
        Outside.NOT_INSTALLED -> R.string.outside_install_text
        Outside.OFF -> R.string.outside_off_text
        Outside.COMPUTER_WITHOUT -> R.string.outside_scan_text
        Outside.READY -> summary(choice)
    }
    if (outside == Outside.READY) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Shield, null, Modifier.size(22.dp), Colors.Good)
            Text(stringResource(R.string.outside_ready), color = Colors.Good, fontSize = 17.sp,
                fontWeight = FontWeight.Medium)
        }
    }
    Text(stringResource(text), fontSize = 16.sp)
    val wide = Modifier.fillMaxWidth()
    when (outside) {
        Outside.NOT_INSTALLED -> SecondButton(stringResource(R.string.outside_install), wide, onTailscale)
        Outside.OFF -> SecondButton(stringResource(R.string.outside_open), wide, onTailscale)
        Outside.COMPUTER_WITHOUT -> SecondButton(stringResource(R.string.outside_scan), wide, onScan)
        Outside.READY -> Unit
    }
    SecondButton(stringResource(R.string.mobile_open), wide, onChoose)
}
