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
    val WhoIsThis = icon("who is this", circle(8.0, 7.0, 3.0), "M2.5 16.5a5.5 5.5 0 0 1 9-4.2M13.6 12.2a1.9 1.9 0 1 1 2.6 1.8c-.6.3-.8.6-.8 1.2M15.4 17.4v.01")
    val Merge = icon("merge", "M5 3.5v3a4 4 0 0 0 4 4h1M15 3.5v3a4 4 0 0 1-4 4h-1M10 10.5v6M7 13.5l3 3 3-3")
    val Undo = icon("undo", "M7 4L3.5 7.5 7 11M3.5 7.5H12a4.5 4.5 0 0 1 0 9H7", mirrored = true)
    val Back = icon("back", "M16 10H4M9 5l-5 5 5 5", mirrored = true)
    val Close = icon("close", "M5 5l10 10M15 5L5 15")
    val Next = icon("next", "M8 4.5L13.5 10 8 15.5", mirrored = true)
    val Down = icon("down", "M6 8l4 4 4-4")
    val Info = icon("info", circle(10.0, 10.0, 7.5), "M10 9.2v4.3M10 6.5v.01")
    val Folder = icon("folder", "M3 5.5h5l1.5 2H17v8.5H3z")
    val CloudUp = icon("cloud up", CLOUD, "M10 13V8.6M8 10.4l2-2 2 2")
    val CloudDone = icon("cloud done", CLOUD, "M7.6 10.8l1.7 1.7 3.2-3.4")
    val CloudOff = icon("cloud off", "M7.2 5.2a5 5 0 0 1 7.7 3.3 3.5 3.5 0 0 1 1.7 5.9M14.5 15.5h-9a3.5 3.5 0 0 1-.4-7l.2-.8M3 3l14 14")
    val NoNetwork = icon("no network", "M3 7.5a10 10 0 0 1 14 0M5.8 10.5a6 6 0 0 1 8.4 0M8.6 13.4a2 2 0 0 1 2.8 0M3 3l14 14")
    val Heart = icon("heart", HEART)
    val HeartFull = icon("heart full", HEART, filled = true)
    val Select = icon("select", "M10 17.5a7.5 7.5 0 1 0 0-15 7.5 7.5 0 0 0 0 15zM6.8 10.2l2.2 2.2 4.2-4.4")
    val Tag = icon("tag", "M3 3h7l7 7-7 7-7-7zM7 7v.01")
    val Trash = icon("trash", "M4 6h12M8 6V4h4v2M6 6l.7 10h6.6L14 6")
    val Menu = icon("menu", "M10 4.5v.01M10 10v.01M10 15.5v.01")
    val Plus = icon("plus", "M10 4v12M4 10h12")
    val Pencil = icon("pencil", "M4 16l.8-3.4L13.2 4.2l2.6 2.6-8.4 8.4z")
    val AddToAlbum = icon("add to album", rect(3.0, 6.0, 14.0, 11.0, 2.0), "M5.5 3.5h9M10 9v5M7.5 11.5h5")
    val Restore = icon("restore", "M4.5 10a5.5 5.5 0 1 1 1.6 3.9M4.3 14.6v-3h3")
    val NoDate = icon("no date", "M5 4.5h10a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2zM3 8.5h14M7 3v3M13 3v3M8.5 11l3 3M11.5 11l-3 3")
    val Clock = icon("clock", circle(10.0, 10.0, 7.5), "M10 6v4l2.5 2")
    val Check = icon("check", "M4 10.5l4 4L16 6")
    val Phone = icon("phone", "M8 2.5h4a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2zM9 15h2")
    val Motion = icon("motion", "M10 12a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM10 15a5 5 0 1 0 0-10 5 5 0 0 0 0 10zM10 2.2v.01M15.5 4.5v.01M17.8 10v.01M15.5 15.5v.01M10 17.8v.01M4.5 15.5v.01M2.2 10v.01M4.5 4.5v.01")
    val Share = icon("share", "M5 12a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM15 7a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM15 17a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM6.8 9l6.4-3M6.8 11l6.4 3")
    val Calendar = icon("calendar", "M5 4.5h10a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2zM3 8.5h14M7 3v3M13 3v3")
    val Camera = icon("camera", "M4.5 6h2L8 4h4l1.5 2h2A1.5 1.5 0 0 1 17 7.5v7a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 3 14.5v-7A1.5 1.5 0 0 1 4.5 6zM10 13.5a2.8 2.8 0 1 0 0-5.6 2.8 2.8 0 0 0 0 5.6z")
    val File = icon("file", "M5 2.5h6.5L15.5 6.5v11H5zM11.5 2.5v4h4")
    val Place = icon("place", "M10 17.5s5.5-4.6 5.5-9a5.5 5.5 0 0 0-11 0c0 4.4 5.5 9 5.5 9zM10 10.2a1.8 1.8 0 1 0 0-3.6 1.8 1.8 0 0 0 0 3.6z")
    val Pause = icon("pause", "M7 5v10M13 5v10")
    val Play = icon("play", "M7 4.5l8.5 5.5L7 15.5z")
    val Lock = icon("lock", "M6 9h8a1.5 1.5 0 0 1 1.5 1.5v5A1.5 1.5 0 0 1 14 17H6a1.5 1.5 0 0 1-1.5-1.5v-5A1.5 1.5 0 0 1 6 9zM7 9V6.5a3 3 0 0 1 6 0V9")
    val Hot = icon("hot", "M8 11.5V5a2 2 0 1 1 4 0v6.5a3.5 3.5 0 1 1-4 0zM10 8v6")
    val Battery = icon("battery", "M4.5 6h9A1.5 1.5 0 0 1 15 7.5v5a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 3 12.5v-5A1.5 1.5 0 0 1 4.5 6zM17.2 9v2M6 8.5v3")
    val People = icon("people", circle(7.5, 7.0, 2.8), "M2 16.5c.8-3 2.8-4.5 5.5-4.5s4.7 1.5 5.5 4.5M13 4.5a2.8 2.8 0 0 1 0 5M15 12.3c1.6.7 2.6 2.1 3 4.2")
    val Copy = icon("copy", rect(7.0, 7.0, 10.0, 10.0, 2.0), "M13 7V5a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h2")
    val Large = icon("large", "M12 3.5h4.5V8M8 16.5H3.5V12M16.5 3.5l-5 5M3.5 16.5l5-5")
    val Server = icon("server", rect(3.0, 3.5, 14.0, 5.5, 1.5), rect(3.0, 11.0, 14.0, 5.5, 1.5), "M6 6.2v.01M6 13.7v.01")
    val Devices = icon("devices", "M12 14.5H2.5M4 12V5.5A1.5 1.5 0 0 1 5.5 4h8A1.5 1.5 0 0 1 15 5.5M14 8h3a1 1 0 0 1 1 1v6.5a1 1 0 0 1-1 1h-3a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1z")
    val Key = icon("key", circle(6.5, 13.5, 3.5), "M9 11l7.5-7.5M13.5 6.5l2.5 2.5")
    val LogOut = icon("log out", "M8 3.5H5A1.5 1.5 0 0 0 3.5 5v10A1.5 1.5 0 0 0 5 16.5h3M8.5 10H17M13.5 6.5L17 10l-3.5 3.5", mirrored = true)
    val Scan = icon("scan", "M3 7V4.5A1.5 1.5 0 0 1 4.5 3H7M13 3h2.5A1.5 1.5 0 0 1 17 4.5V7M17 13v2.5a1.5 1.5 0 0 1-1.5 1.5H13M7 17H4.5A1.5 1.5 0 0 1 3 15.5V13M6.5 10h7")
    val Processor = icon("processor", rect(5.5, 5.5, 9.0, 9.0, 1.5), "M8 5.5V3M12 5.5V3M8 17v-2.5M12 17v-2.5M5.5 8H3M5.5 12H3M17 8h-2.5M17 12h-2.5")
    val CloudBad = icon("cloud bad", CLOUD, "M10 8.5v3M10 13.3v.01")

    private const val HEART = "M10 16.8S3.2 12.7 3.2 8.1A3.6 3.6 0 0 1 10 6.4a3.6 3.6 0 0 1 6.8 1.7c0 4.6-6.8 8.7-6.8 8.7z"
    private const val CLOUD = "M5.5 15.5a3.5 3.5 0 0 1-.4-7 5 5 0 0 1 9.8 0 3.5 3.5 0 0 1-.4 7z"

    private fun circle(x: Double, y: Double, r: Double) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

    private fun rect(x: Double, y: Double, w: Double, h: Double, r: Double) =
        "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 ${-r} ${r}" +
            "h${2 * r - w}a$r $r 0 0 1 ${-r} ${-r}v${2 * r - h}a$r $r 0 0 1 $r ${-r}z"

    private fun icon(name: String, vararg paths: String, mirrored: Boolean = false, filled: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 20f, 20f, autoMirror = mirrored).apply {
            for (path in paths) {
                addPath(
                    addPathNodes(path), fill = if (filled) SolidColor(Color.Black) else null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
