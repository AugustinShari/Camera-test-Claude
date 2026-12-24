package org.temoin.essai.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Les signes de la maquette, dessinés au trait. */
object Icons {
    private fun draw(path: String): ImageVector = ImageVector.Builder(path, 24.dp, 24.dp, 24f, 24f).addPath(
        addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()

    val Back = draw("M15 5l-7 7 7 7")
    val Shield = draw("M12 3l8 3v6c0 5-3.5 8-8 9.5C7.5 20 4 17 4 12V6zM8.5 12l2.5 2.5 4.5-5")
    val Clock = draw("M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18zM12 7v5l3.5 2")
    val Warning = draw("M12 3.5L22 20.500H2zM12 10v4.500M12 17.500v.01")
    val Film = draw("M6 5h12a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3zM10 9.500l5 2.500-5 2.500z")
    val Sliders = draw("M4 7h9M19 7h1M4 17h1M11 17h9" +
        "M16 4a3 3 0 1 1 0 6a3 3 0 1 1 0-6zM8 14a3 3 0 1 1 0 6a3 3 0 1 1 0-6z")
    val Next = draw("M9 5l7 7-7 7")
}
