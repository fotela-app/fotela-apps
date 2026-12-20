package app.fotela.android.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The app's icons: thin lines on a square of 20, as the web page draws them. */
object Icons {
    val Photos = icon("photos", rect(2.5, 3.5, 15.0, 13.0, 2.5), "M2.5 13l4-4 3.5 3.5 2.5-2.5 5 5")
    val Search = icon("search", circle(9.0, 9.0, 5.5), "M13 13l4 4")
    val Albums = icon("albums", rect(3.0, 6.0, 14.0, 11.0, 2.0), "M5.5 3.5h9")
    val Person = icon("person", circle(10.0, 7.0, 3.0), "M4 17c1-3.3 3.3-5 6-5s5 1.7 6 5")

    private fun circle(x: Double, y: Double, r: Double) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

    private fun rect(x: Double, y: Double, w: Double, h: Double, r: Double) =
        "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 ${-r} ${r}" +
            "h${2 * r - w}a$r $r 0 0 1 ${-r} ${-r}v${2 * r - h}a$r $r 0 0 1 $r ${-r}z"

    private fun icon(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 20f, 20f).apply {
            for (path in paths) {
                addPath(
                    addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
