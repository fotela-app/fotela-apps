package app.fotela.android.ui.viewer

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import app.fotela.android.R
import app.fotela.android.ui.Icons
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How many players are made and not yet released: the tests look at it to see that none is left. */
internal val playersOpen = AtomicInteger()

/** The first picture of a video, [width] by [height] at most; null while it is read, and when it cannot be. */
@Composable
fun rememberStill(uri: Uri, width: Int, height: Int): androidx.compose.ui.graphics.ImageBitmap? {
    val context = LocalContext.current
    return produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, uri, width, height) {
        value = withContext(Dispatchers.IO) {
            try {
                val bitmap: Bitmap? = if (Build.VERSION.SDK_INT >= 29) {
                    context.contentResolver.loadThumbnail(uri, Size(width.coerceAtLeast(1), height.coerceAtLeast(1)), null)
                } else {
                    val reader = MediaMetadataRetriever()
                    try {
                        reader.setDataSource(context, uri)
                        reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width.coerceAtLeast(1), height.coerceAtLeast(1))
                    } finally {
                        reader.release()
                    }
                }
                bitmap?.asImageBitmap()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }.value
}

/** The still picture of a video, with the button that starts it. */
@Composable
fun VideoStill(uri: Uri, width: Int, height: Int, description: String, onPlay: (() -> Unit)?, modifier: Modifier = Modifier) {
    val still = rememberStill(uri, width, height)
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (still != null) Image(still, description, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        if (onPlay != null) PlayButton(onPlay)
    }
}

/** The round button over a video's still picture. */
@Composable
fun PlayButton(onPlay: () -> Unit, modifier: Modifier = Modifier) = Box(
    modifier.size(64.dp).background(Stage.copy(alpha = 0.6f), CircleShape).clickable(role = Role.Button, onClick = onPlay),
    contentAlignment = Alignment.Center,
) {
    Icon(Icons.Play, stringResource(R.string.viewer_play), Modifier.size(32.dp), tint = OnStage)
}

/**
 * Plays [uri] from the start, and releases the player when it leaves the screen. [controls] adds
 * play and pause, a slider and the time; [onEnded] is called when it has played to its end.
 * [dataSource] reads the bytes: the phone's own files by default. [onFailed] is called when the
 * video cannot be played, and the picture is then left bare.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayingVideo(
    uri: Uri,
    aspect: Float,
    mute: Boolean,
    controls: Boolean,
    modifier: Modifier = Modifier,
    onEnded: (() -> Unit)? = null,
    dataSource: DataSource.Factory? = null,
    onFailed: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val failedNow by rememberUpdatedState(onFailed)
    val player = remember(uri) {
        playersOpen.incrementAndGet()
        val builder = ExoPlayer.Builder(context)
        if (dataSource != null) builder.setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(dataSource))
        builder.build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            volume = if (mute) 0f else 1f
            playWhenReady = true
            prepare()
        }
    }
    var playing by remember(player) { mutableStateOf(true) }
    var failed by remember(player) { mutableStateOf(false) }
    var position by remember(player) { mutableLongStateOf(0L) }
    var length by remember(player) { mutableLongStateOf(0L) }
    var shape by remember(player) { mutableFloatStateOf(aspect) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                length = player.duration.coerceAtLeast(0)
                if (playbackState == Player.STATE_ENDED) {
                    position = length
                    onEnded?.invoke()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    shape = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                failed = true
                failedNow?.invoke()
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
            playersOpen.decrementAndGet()
        }
    }
    LaunchedEffect(player, playing) {
        while (playing) {
            position = player.currentPosition
            delay(200)
        }
    }
    val state = stringResource(if (playing) R.string.viewer_playing else R.string.viewer_paused)
    Box(modifier.fillMaxSize().semantics { stateDescription = state }, contentAlignment = Alignment.Center) {
        if (!failed) PlayerSurface(player, Modifier.aspectRatio(shape.coerceAtLeast(0.01f)), SURFACE_TYPE_TEXTURE_VIEW)
        if (controls) {
            var dragged by remember(player) { mutableStateOf<Float?>(null) }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton({
                    if (playing) {
                        player.pause()
                    } else {
                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                        player.play()
                    }
                }) {
                    Icon(if (playing) Icons.Pause else Icons.Play, stringResource(if (playing) R.string.viewer_pause else R.string.viewer_play), tint = OnStage)
                }
                Text(clock(dragged?.toLong() ?: position), color = OnStage, style = MaterialTheme.typography.labelMedium)
                val slider = stringResource(R.string.viewer_position)
                Slider(
                    value = (dragged ?: position.toFloat()).coerceIn(0f, length.coerceAtLeast(1).toFloat()),
                    onValueChange = { dragged = it },
                    onValueChangeFinished = {
                        dragged?.let { player.seekTo(it.toLong()) }
                        dragged = null
                    },
                    modifier = Modifier.weight(1f).semantics { contentDescription = slider },
                    valueRange = 0f..length.coerceAtLeast(1).toFloat(),
                )
                Text(clock(length), color = OnStage, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** 1:05, or 1:02:03 from an hour on. */
fun clock(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    val rest = seconds % 60
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, rest) else String.format(Locale.ROOT, "%d:%02d", minutes, rest)
}
