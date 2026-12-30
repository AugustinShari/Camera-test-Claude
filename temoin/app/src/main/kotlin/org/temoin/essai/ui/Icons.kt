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
    /** Les deux dessins de la page « Relier mon ordinateur », dans le même cadre. */
    private fun large(path: String): ImageVector = ImageVector.Builder(path, 230.dp, 170.dp, 230f, 170f).addPath(
        addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 4f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()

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
    val Computer = large("M14 14H150a10 10 0 0 1 10 10V52M158 118H14a10 10 0 0 1-10-10V24a10 10 0 0 1 10-10" +
        "M58 146h48M82 118v28M170 52h38a12 12 0 0 1 12 12v90a12 12 0 0 1-12 12h-38a12 12 0 0 1-12-12V64" +
        "a12 12 0 0 1 12-12zM52 36h20v20H52zM92 36h20v20H92zM52 76h20v20H52z" +
        "M92 76h4M108 76h4M100 86h4M92 96h4M108 96h4")
    val Aim = large("M172 92v-10h10M196 82h10v10M206 116v10h-10M182 126h-10v-10")
}
