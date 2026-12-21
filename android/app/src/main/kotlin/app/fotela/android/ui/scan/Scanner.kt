package app.fotela.android.ui.scan

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.ui.Icons
import app.fotela.android.ui.viewer.LightBarIcons

/** A QR code that was read and logs no phone in. */
enum class WrongCode {
    /** It is the one of a browser that wants to be signed in. */
    SignsIn,
    Other,
}

/** The camera over the whole screen, and at its foot what to point it at, or why it did not work. */
@Composable
internal fun Scanner(wrong: WrongCode?, onText: (String) -> Unit, onClose: () -> Unit, camera: CodeCamera) {
    var trouble by remember { mutableStateOf<CameraTrouble?>(null) }
    val (title, detail) = when {
        trouble == CameraTrouble.InUse -> R.string.scan_in_use to R.string.scan_in_use_detail
        trouble == CameraTrouble.DoesNotStart -> R.string.scan_does_not_start to R.string.scan_does_not_start_detail
        wrong == WrongCode.SignsIn -> R.string.scan_signs_in to R.string.scan_signs_in_detail
        wrong == WrongCode.Other -> R.string.scan_other to R.string.scan_other_detail
        else -> R.string.scan_point to R.string.scan_point_detail
    }
    // Dark by where the text begins: what is behind it is often a white page.
    val shade = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)), endY = with(LocalDensity.current) { SHADE.toPx() })
    LightBarIcons()
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        camera(Modifier.fillMaxSize(), onText) { trouble = it }
        FrameAboveText({ if (trouble == null) Box(Modifier.border(3.dp, Color.White, RoundedCornerShape(24.dp))) }) {
            Column(
                Modifier.fillMaxWidth()
                    .background(shade)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(start = 24.dp, end = 24.dp, top = SHADE, bottom = 24.dp)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
            ) {
                Text(stringResource(title), color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
                Text(stringResource(detail), color = Color(0xFFE4E1DA), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            }
        }
        IconButton(onClose, Modifier.safeDrawingPadding().padding(8.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape)) {
            Icon(Icons.Close, stringResource(R.string.close), tint = Color.White)
        }
    }
}

private val SHADE = 48.dp

/** The text at the foot, and the square in the middle, or higher and smaller where the two would meet. */
@Composable
private fun FrameAboveText(frame: @Composable () -> Unit, text: @Composable () -> Unit) {
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    Layout(listOf(frame, text), Modifier.fillMaxSize()) { (frames, texts), room ->
        val below = texts.single().measure(room.copy(minHeight = 0))
        val free = room.maxHeight - below.height
        val high = (top + 8.dp).roundToPx()
        val side = minOf(268.dp.roundToPx(), room.maxWidth - 64.dp.roundToPx(), free - high).coerceAtLeast(0)
        val square = frames.map { it.measure(Constraints.fixed(side, side)) }
        layout(room.maxWidth, room.maxHeight) {
            square.forEach { it.place((room.maxWidth - side) / 2, minOf((room.maxHeight - side) / 2, free - side)) }
            below.place(0, free)
        }
    }
}
