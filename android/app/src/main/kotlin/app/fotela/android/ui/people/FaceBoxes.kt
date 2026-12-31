package app.fotela.android.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fotela.android.R
import kotlin.math.max
import kotlin.math.roundToInt
import uniffi.fotela_app_core.AssetFace
import uniffi.fotela_app_core.FaceBox
import uniffi.fotela_app_core.FaceState

/** Whether the viewer draws boxes over the faces: kept in memory for as long as the app runs, for the next viewer too. */
internal object ViewerFaces {
    var shown by mutableStateOf(false)
}

private val Amber = Color(0xFFF0D9A6)
private val Corner = 10.dp
private val Line = 2.dp
private val Touch = 48.dp
private val Gap = 4.dp

/** A box is given in whole units of this many parts of the picture's width and height. */
private const val PARTS = 10_000f

/**
 * Where the boxes that ask are, for the tap that [askingFaces] looks for. It is set by [FaceBoxes]
 * and empty while they are not drawn.
 */
internal class FaceTouch {
    /** Where the picture is, in the page's own coordinates; empty until it has been laid out. */
    var picture: Rect = Rect.Zero
    var asks: List<AssetFace> = emptyList()
    var onAsk: (AssetFace) -> Unit = {}
    var density = 1f

    /** The finger that is down plays the photo's video, so its lifting asks nothing. */
    var held = false

    fun faceAt(at: Offset): AssetFace? = asks.firstOrNull { touchArea(frame(it.faceBox, picture, density), density).contains(at) }
}

/** The box as it lies over [picture]; never so small that it is only a dot. */
private fun frame(box: FaceBox, picture: Rect, density: Float): Rect {
    val least = 8 * density
    val left = picture.left + box.x.toInt() / PARTS * picture.width
    val top = picture.top + box.y.toInt() / PARTS * picture.height
    return Rect(left, top, left + max(least, box.w.toInt() / PARTS * picture.width), top + max(least, box.h.toInt() / PARTS * picture.height))
}

/** What is pressed for a box: at least 48 dp each way, about its middle. */
private fun touchArea(frame: Rect, density: Float): Rect {
    val least = Touch.value * density
    val w = max(frame.width, least)
    val h = max(frame.height, least)
    return Rect(frame.center.x - w / 2, frame.center.y - h / 2, frame.center.x + w / 2, frame.center.y + h / 2)
}

/**
 * Boxes over the faces of the picture fitted into the page, which this fills: a named face solid
 * with its name, one suggested for somebody amber and a question mark, one nobody knows dashed with
 * "Who is this?". The boxes that ask are buttons to TalkBack; touch reaches them through [touch].
 * [aspect] is the picture's width over its height, 0 when it is not known.
 */
@Composable
internal fun FaceBoxes(faces: List<AssetFace>, aspect: Float, writer: Boolean, touch: FaceTouch, onAsk: (AssetFace) -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    var picture by remember { mutableStateOf(Rect.Zero) }
    var page by remember { mutableStateOf(IntSize.Zero) }
    val asking = remember(faces, writer) { if (writer) faces.filter { it.state != FaceState.ASSIGNED } else emptyList() }
    DisposableEffect(touch, asking, onAsk, density.density, picture) {
        touch.picture = picture
        touch.asks = asking
        touch.onAsk = onAsk
        touch.density = density.density
        onDispose { touch.asks = emptyList() }
    }
    // From the left in either direction of writing: the picture's rectangle is in plain coordinates.
    Box(modifier.fillMaxSize().onSizeChanged { page = it }, contentAlignment = AbsoluteAlignment.TopLeft) {
        // Laid out as the picture is, by the same fit, so that the boxes are placed by what it measures.
        Box(
            Modifier.align(Alignment.Center).then(if (aspect > 0f) Modifier.aspectRatio(aspect) else Modifier.fillMaxSize())
                .onGloballyPositioned { picture = it.boundsInParent() },
        )
        if (picture.isEmpty) return@Box
        for (face in faces) {
            val place = frame(face.faceBox, picture, density.density)
            val asks = asking.contains(face)
            val width = with(density) { place.width.toDp() }
            val height = with(density) { place.height.toDp() }
            Box(
                Modifier.absoluteOffset { IntOffset(place.left.roundToInt(), place.top.roundToInt()) }.size(width, height)
                    .drawBehind { drawFrame(face.state) }
                    .clearAndSetSemantics { testTag = "face-${face.faceBox.x}-${face.faceBox.y}" },
            )
            Name(face, place, page.width, asks)
            if (asks) {
                val area = touchArea(place, density.density)
                val words = if (face.state == FaceState.UNKNOWN) stringResource(R.string.face_name_this) else stringResource(R.string.is_this, face.name.orEmpty())
                Box(
                    Modifier.absoluteOffset { IntOffset(area.left.roundToInt(), area.top.roundToInt()) }
                        .size(with(density) { area.width.toDp() }, with(density) { area.height.toDp() })
                        .semantics {
                            role = Role.Button
                            contentDescription = words
                            onClick { onAsk(face); true }
                        }
                        .testTag("ask-${face.faceBox.x}-${face.faceBox.y}"),
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFrame(state: FaceState) {
    val line = Line.toPx()
    val dashed = state == FaceState.UNKNOWN
    drawRoundRect(
        color = when (state) {
            FaceState.ASSIGNED -> Color.White
            FaceState.SUGGESTED -> Amber
            FaceState.UNKNOWN -> Color.White.copy(alpha = 0.7f)
        },
        topLeft = Offset(line / 2, line / 2),
        size = Size(size.width - line, size.height - line),
        cornerRadius = CornerRadius(Corner.toPx() - line / 2),
        style = Stroke(line, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) else null),
    )
}

/** The words under a box on a black pill: its left edge is the box's, moved in where the page ends. */
@Composable
private fun Name(face: AssetFace, place: Rect, pageWidth: Int, asks: Boolean) {
    val words = when (face.state) {
        FaceState.ASSIGNED -> face.name.orEmpty()
        FaceState.SUGGESTED -> stringResource(R.string.face_suggested_label, face.name.orEmpty())
        FaceState.UNKNOWN -> stringResource(R.string.who_is_this)
    }
    val gap = with(LocalDensity.current) { Gap.roundToPx() }
    Layout(
        {
            Text(
                words,
                Modifier.background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 2.dp)
                    // The box says it for a button; for a named face this is what TalkBack reads.
                    .then(if (asks) Modifier.semantics { hideFromAccessibility() } else Modifier),
                color = Color.White, maxLines = 1,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            )
        },
        Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val pill = measurables.single().measure(Constraints())
        val left = place.left.roundToInt().coerceIn(0, max(0, pageWidth - pill.width))
        layout(constraints.maxWidth, constraints.maxHeight) { pill.place(left, place.bottom.roundToInt() + gap) }
    }
}

/**
 * Presses on the boxes that ask, seen from above the page: the page's own zooming and turning get
 * every touch as before, and a tap that is inside a box (not one beside it) opens its question
 * and is not also a tap that hides the bars.
 */
internal fun Modifier.askingFaces(touch: FaceTouch): Modifier = pointerInput(touch) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val face = touch.faceAt(down.position) ?: return@awaitEachGesture
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            // A second finger, or a finger that moves, is a pinch or a swipe, and one held plays: not for the box.
            if (event.changes.size > 1 || touch.held || (change.position - down.position).getDistance() > slop) return@awaitEachGesture
            if (!change.pressed) {
                change.consume()
                touch.onAsk(face)
                return@awaitEachGesture
            }
        }
    }
}
