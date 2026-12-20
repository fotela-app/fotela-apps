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
    val Back = icon("back", "M16 10H4M9 5l-5 5 5 5", mirrored = true)
    val Close = icon("close", "M5 5l10 10M15 5L5 15")
    val Next = icon("next", "M8 4.5L13.5 10 8 15.5", mirrored = true)
    val Down = icon("down", "M6 8l4 4 4-4")
    val Info = icon("info", circle(10.0, 10.0, 7.5), "M10 9.2v4.3M10 6.5v.01")
    val Folder = icon("folder", "M3 5.5h5l1.5 2H17v8.5H3z")
    val CloudUp = icon("cloud up", CLOUD, "M10 13V8.6M8 10.4l2-2 2 2")
    val CloudDone = icon("cloud done", CLOUD, "M7.6 10.8l1.7 1.7 3.2-3.4")

    private const val CLOUD = "M5.5 15.5a3.5 3.5 0 0 1-.4-7 5 5 0 0 1 9.8 0 3.5 3.5 0 0 1-.4 7z"

    private fun circle(x: Double, y: Double, r: Double) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

    private fun rect(x: Double, y: Double, w: Double, h: Double, r: Double) =
        "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 ${-r} ${r}" +
            "h${2 * r - w}a$r $r 0 0 1 ${-r} ${-r}v${2 * r - h}a$r $r 0 0 1 $r ${-r}z"

    private fun icon(name: String, vararg paths: String, mirrored: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 20f, 20f, autoMirror = mirrored).apply {
            for (path in paths) {
                addPath(
                    addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
