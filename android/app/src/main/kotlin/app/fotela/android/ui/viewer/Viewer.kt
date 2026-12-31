package app.fotela.android.ui.viewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.fotela.android.R
import app.fotela.android.ui.Icons
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.size.Size as CoilSize
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// The viewer is black in the light theme too, so these two are not the theme's.
internal val Stage = Color.Black
internal val OnStage = Color.White
internal val OnStageMuted = Color.White.copy(alpha = 0.66f)

private const val DOUBLE_TAP_SCALE = 2.5f
private const val MAX_SCALE = 5f
private val PULL_TO_CLOSE = 120.dp

/** How far a picture is zoomed and where it was moved to, measured from the middle of the page. */
@Stable
class ZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    /** How far the picture was pulled down towards closing. */
    var pull by mutableFloatStateOf(0f)

    private var page = Size.Zero
    private var picture = Size.Zero

    val zoomed: Boolean get() = scale > 1.01f

    /** [page] is the room there is; [aspect] the picture's width over its height, 0 when not known. */
    fun fit(page: IntSize, aspect: Float) {
        this.page = Size(page.width.toFloat(), page.height.toFloat())
        picture = when {
            aspect <= 0f || page.width == 0 || page.height == 0 -> this.page
            aspect > page.width.toFloat() / page.height -> Size(page.width.toFloat(), page.width / aspect)
            else -> Size(page.height * aspect, page.height.toFloat())
        }
        offset = clamp(offset, scale)
    }

    /** The picture never leaves the page's edges bare; one smaller than the page stays in the middle. */
    private fun clamp(at: Offset, scale: Float): Offset {
        val x = max(0f, (picture.width * scale - page.width) / 2)
        val y = max(0f, (picture.height * scale - page.height) / 2)
        return Offset(at.x.coerceIn(-x, x), at.y.coerceIn(-y, y))
    }

    private fun around(centre: Offset, newScale: Float, pan: Offset): Offset =
        clamp(centre - (centre - offset) * (newScale / scale) + pan, newScale)

    /** Zooms by [zoom] around [centre] (from the page's middle) and moves by [pan]. Returns how far it moved. */
    internal fun gesture(centre: Offset, pan: Offset, zoom: Float): Offset {
        val newScale = (scale * zoom).coerceIn(1f, MAX_SCALE)
        val moved = around(centre, newScale, pan)
        val before = offset
        scale = newScale
        offset = moved
        return moved - before
    }

    /** A double tap: to 2.5 times around [at], or back to the whole picture. */
    internal suspend fun toggle(at: Offset) {
        val from = scale
        val fromOffset = offset
        val to = if (zoomed) 1f else DOUBLE_TAP_SCALE
        val toOffset = clamp(at - (at - offset) * (to / scale), to)
        animate(0f, 1f, animationSpec = tween(180)) { t, _ ->
            scale = from + (to - from) * t
            offset = fromOffset + (toOffset - fromOffset) * t
        }
        scale = to
        offset = toOffset
    }

    internal suspend fun letGo() {
        val from = pull
        animate(from, 0f, animationSpec = tween(150)) { value, _ -> pull = value }
    }
}

/** What the two detectors of a page tell each other about the finger that is down. */
private class Finger {
    /** Too far from where it came down to be held, or not the only one. */
    var moved = false

    /** Held down on a page that takes a hold: until it lifts it moves nothing. */
    var held = false
}

/**
 * A page whose picture is zoomed by pinching and double tapping, moved by dragging while zoomed
 * (the pager around it turns only once the picture is at its edge), and pulled down to close.
 */
@Composable
fun Zoomable(
    state: ZoomState,
    aspect: Float,
    onTap: () -> Unit,
    onPulledDown: () -> Unit,
    modifier: Modifier = Modifier,
    /** False for a page that is only pulled down, as a video's. */
    zooms: Boolean = true,
    /** Told true when a finger is held down and false when it lifts; null: a long press is a tap. */
    onHold: ((Boolean) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val tapped by rememberUpdatedState(onTap)
    val pulled by rememberUpdatedState(onPulledDown)
    val hold by rememberUpdatedState(onHold)
    val finger = remember { Finger() }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val zoomedIn = stringResource(R.string.viewer_zoomed_in)
    val fits = stringResource(R.string.viewer_fits_screen)
    var middle by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged {
                middle = Offset(it.width / 2f, it.height / 2f)
                state.fit(it, aspect)
            }
            .then(if (zooms) Modifier.semantics { stateDescription = if (state.zoomed) zoomedIn else fits } else Modifier)
            .pointerInput(state, zooms, onHold != null) {
                detectTapGestures(
                    onTap = { tapped() },
                    onDoubleTap = if (zooms) ({ at -> scope.launch { state.toggle(at - middle) } }) else null,
                    // A slow swipe that nobody takes, as one upwards, comes here too.
                    onLongPress = if (onHold == null) null else ({
                        if (!finger.moved) {
                            finger.held = true
                            // A light tick: LongPress is a heavy one.
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            hold?.invoke(true)
                        }
                    }),
                    onPress = {
                        tryAwaitRelease()
                        if (finger.held) {
                            finger.held = false
                            hold?.invoke(false)
                        }
                    },
                )
            }
            .pointerInput(state, zooms) { zoomGestures(state, zooms, scope, finger, { middle }) { pulled() } },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = state.scale
                scaleY = state.scale
                translationX = state.offset.x
                translationY = state.offset.y + state.pull
            },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

private suspend fun PointerInputScope.zoomGestures(state: ZoomState, zooms: Boolean, scope: CoroutineScope, finger: Finger, middle: () -> Offset, onPulled: () -> Unit) {
    val slop = viewConfiguration.touchSlop
    val limit = PULL_TO_CLOSE.toPx()
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var zoomTotal = 1f
        var panTotal = Offset.Zero
        finger.moved = false
        // 0: not decided, 1: the picture is being pulled down, 2: left to the pager
        var pulling = 0
        do {
            val event = awaitPointerEvent()
            // Somebody else (the pager, a button, a hold) has the gesture.
            if (finger.held || event.changes.any { it.isConsumed }) break
            val many = event.changes.count { it.pressed } > 1
            val zoom = event.calculateZoom()
            val pan = event.calculatePan()
            if (!finger.moved) {
                zoomTotal *= zoom
                panTotal += pan
                val motion = max(abs(1 - zoomTotal) * event.calculateCentroidSize(useCurrent = false), panTotal.getDistance())
                finger.moved = many || motion > slop
            }
            if (!finger.moved) continue
            if (zooms && (many || state.zoomed)) {
                val centre = event.calculateCentroid()
                // The last finger has left: there is nothing to move around any more.
                if (centre == Offset.Unspecified) continue
                val moved = state.gesture(centre - middle(), pan, zoom)
                // Dragging a zoomed picture that is already at its edge goes on to the pager.
                val along = if (abs(pan.x) >= abs(pan.y)) moved.x != 0f else moved.y != 0f
                if (many || along) event.changes.forEach { it.consume() }
            } else {
                if (pulling == 0) pulling = if (panTotal.y > 0 && panTotal.y > abs(panTotal.x)) 1 else 2
                if (pulling == 1) {
                    state.pull = max(0f, state.pull + pan.y)
                    event.changes.forEach { it.consume() }
                }
            }
        } while (event.changes.any { it.pressed })
        if (state.pull > limit) onPulled() else if (state.pull > 0f) scope.launch { state.letGo() }
    }
}

/**
 * A picture from [data], at the page's size, with [thumbnail] standing there until it is ready.
 * [onShown] is called once the picture itself is on the screen.
 */
@Composable
fun ZoomableImage(
    data: Any,
    thumbnail: Any,
    aspect: Float,
    description: String,
    state: ZoomState,
    onTap: () -> Unit,
    onPulledDown: () -> Unit,
    modifier: Modifier = Modifier,
    onShown: () -> Unit = {},
    /** Null: the app's own. */
    imageLoader: ImageLoader? = null,
    /** As [Zoomable] has it. */
    onHold: ((Boolean) -> Unit)? = null,
) {
    var failed by remember(data) { mutableStateOf(false) }
    Zoomable(state, aspect, onTap, onPulledDown, modifier, onHold = onHold) {
        if (failed) {
            Text(
                stringResource(R.string.viewer_cannot_show),
                Modifier.padding(32.dp),
                color = OnStageMuted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val context = LocalPlatformContext.current
                val loader = imageLoader ?: SingletonImageLoader.get(context)
                val full = remember(data, constraints.maxWidth, constraints.maxHeight) {
                    ImageRequest.Builder(context).data(data).size(CoilSize(constraints.maxWidth, constraints.maxHeight)).build()
                }
                val small = remember(thumbnail) { ImageRequest.Builder(context).data(thumbnail).size(CoilSize(THUMBNAIL, THUMBNAIL)).build() }
                AsyncImage(
                    model = full,
                    contentDescription = description,
                    imageLoader = loader,
                    modifier = Modifier.fillMaxSize(),
                    placeholder = rememberAsyncImagePainter(small, imageLoader = loader),
                    contentScale = ContentScale.Fit,
                    onSuccess = { onShown() },
                    onError = { failed = true },
                )
            }
        }
    }
}

private const val THUMBNAIL = 256

/** Pages that turn sideways: only the one shown and its neighbours are made. */
@Composable
fun ViewerPager(state: PagerState, key: (Int) -> Any, modifier: Modifier = Modifier, page: @Composable (Int) -> Unit) =
    HorizontalPager(
        state, modifier.fillMaxSize(),
        pageSpacing = 12.dp, beyondViewportPageCount = 1, key = key,
    ) { page(it) }

/** A name and a line under it (none when [subtitle] is null), on a gradient from the top, with the way back. [end] stands after them. */
@Composable
fun ViewerTopBar(
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    end: (@Composable RowScope.() -> Unit)? = null,
) = Row(
    modifier.fillMaxWidth()
        .background(Brush.verticalGradient(listOf(Stage.copy(alpha = 0.7f), Color.Transparent)))
        .windowInsetsPadding(WindowInsets.statusBars)
        .padding(start = 4.dp, end = if (end == null) 16.dp else 4.dp, top = 4.dp, bottom = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    IconButton(onBack) { Icon(Icons.Back, stringResource(R.string.back), tint = OnStage) }
    Column(if (end == null) Modifier else Modifier.weight(1f)) {
        Text(title, color = OnStage, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium))
        if (subtitle != null) Text(subtitle, color = OnStageMuted, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp))
    }
    end?.invoke(this)
}

class ViewerAction(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/** What can be done with the picture, icon over label, evenly spread on a gradient from the bottom. */
@Composable
fun ViewerBottomBar(actions: List<ViewerAction>, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth()
        .background(Brush.verticalGradient(listOf(Color.Transparent, Stage.copy(alpha = 0.7f))))
        .windowInsetsPadding(WindowInsets.navigationBars)
        .padding(top = 16.dp, bottom = 4.dp),
    horizontalArrangement = Arrangement.SpaceEvenly,
) {
    // Four actions share the width, so that none is squeezed out when the text is large; two keep their room.
    val shared = actions.size > 2
    for (action in actions) {
        Column(
            (if (shared) Modifier.weight(1f) else Modifier).heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = action.onClick).padding(horizontal = if (shared) 4.dp else 24.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(action.icon, contentDescription = null, tint = OnStage)
            Text(
                action.label, color = OnStage, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            )
        }
    }
}

/** Light icons in the status and navigation bars while the viewer is open, the old ones after. */
@Composable
fun LightBarIcons() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.window
        if (window == null) return@DisposableEffect onDispose {}
        val bars = WindowCompat.getInsetsController(window, view)
        val status = bars.isAppearanceLightStatusBars
        val navigation = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = status
            bars.isAppearanceLightNavigationBars = navigation
        }
    }
}

/** Whether a screen reader is touching the screen: the bars then stay, as nobody can tap them away. */
@Composable
fun rememberScreenReaderOn(): Boolean {
    val manager = LocalContext.current.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    var on by remember { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return on
}
