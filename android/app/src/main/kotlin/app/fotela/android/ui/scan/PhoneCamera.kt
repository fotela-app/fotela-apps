package app.fotela.android.ui.scan

import android.annotation.SuppressLint
import android.util.Size
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation

/** Why the camera shows nothing. */
enum class CameraTrouble { InUse, DoesNotStart }

/**
 * Shows what a camera sees, and tells of each QR code in it, the same one again and again. [onTrouble]
 * is called with null when the camera runs. The permission has to be there already.
 */
typealias CodeCamera = @Composable (modifier: Modifier, onText: (String) -> Unit, onTrouble: (CameraTrouble?) -> Unit) -> Unit

/** The phone's own camera: the one at the back, or the only one. */
val PhoneCamera: CodeCamera = { modifier, onText, onTrouble ->
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val text by rememberUpdatedState(onText)
    val trouble by rememberUpdatedState(onTrouble)
    var picture by remember { mutableStateOf<SurfaceRequest?>(null) }
    LaunchedEffect(owner) {
        val preview = Preview.Builder().build().apply { setSurfaceProvider { picture = it } }
        val frames = frames()
        val reader = Executors.newSingleThreadExecutor()
        val screen = ContextCompat.getMainExecutor(context)
        var cameras: ProcessCameraProvider? = null
        try {
            cameras = ProcessCameraProvider.awaitInstance(context)
            frames.setAnalyzer(reader) { frame ->
                val found = frame.use(::qrText)
                if (found != null) screen.execute { text(found) }
            }
            val back = CameraSelector.DEFAULT_BACK_CAMERA
            val camera = cameras.bindToLifecycle(owner, if (cameras.hasCamera(back)) back else CameraSelector.DEFAULT_FRONT_CAMERA, preview, frames)
            val told = Observer<CameraState> { state ->
                val error = state.error
                if (error != null) trouble(of(error)) else if (state.type == CameraState.Type.OPEN) trouble(null)
            }
            camera.cameraInfo.cameraState.observe(owner, told)
            try {
                awaitCancellation()
            } finally {
                camera.cameraInfo.cameraState.removeObserver(told)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // What CameraX throws here depends on the phone's maker: whatever it is, there is no picture.
            trouble(CameraTrouble.DoesNotStart)
        } finally {
            frames.clearAnalyzer()
            cameras?.unbind(preview, frames)
            reader.shutdown()
        }
    }
    picture?.let { CameraXViewfinder(it, modifier) }
}

private fun of(error: CameraState.StateError) = when (error.code) {
    CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> CameraTrouble.InUse
    else -> CameraTrouble.DoesNotStart
}

/**
 * Frames large enough for a code across a third of the picture, the newest only. A few phones move
 * the colours by a pixel, which CameraX would put right with the code the app leaves out (see
 * app/build.gradle.kts); only the grey values are read here.
 */
@SuppressLint("RestrictedApi")
private fun frames() = ImageAnalysis.Builder()
    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
    .setOnePixelShiftEnabled(false)
    .setResolutionSelector(
        ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
            .build(),
    )
    .build()

private fun qrText(frame: ImageProxy): String? {
    val grey = frame.planes[0]
    val bytes = ByteArray(grey.buffer.remaining()).also(grey.buffer::get)
    return qrText(bytes, grey.rowStride, frame.width, frame.height)
}

/** What the QR code in a picture says; null when none can be read. A row takes [rowStride] bytes, the picture the first [width]. */
internal fun qrText(grey: ByteArray, rowStride: Int, width: Int, height: Int): String? = try {
    val picture = PlanarYUVLuminanceSource(grey, rowStride, height, 0, 0, width, height, false)
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(picture)), mapOf(DecodeHintType.TRY_HARDER to true)).text
} catch (_: ReaderException) {
    null
}
