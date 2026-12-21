package app.fotela.android.ui.scan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import app.fotela.android.ui.sync.activity

/** Whether the app may use the phone's camera. */
enum class CameraAnswer {
    Allowed,
    Refused,

    /** Android asks no more, or did not ask just now: its settings for the app are the way left. */
    InSettings,
    NoCamera,
}

/** Gives what asks for the camera; what came of it goes to the function given. */
typealias CameraCheck = @Composable (onAnswer: (CameraAnswer) -> Unit) -> () -> Unit

internal fun mayUseCamera(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

val AndroidCameraCheck: CameraCheck = { onAnswer ->
    val now by rememberUpdatedState(onAnswer)
    val context = LocalContext.current
    fun explains() = context.activity()?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { given ->
        now(if (given) CameraAnswer.Allowed else if (explains()) CameraAnswer.Refused else CameraAnswer.InSettings)
    }
    remember(context, launcher) {
        {
            when {
                !context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) -> now(CameraAnswer.NoCamera)
                mayUseCamera(context) -> now(CameraAnswer.Allowed)
                else -> launcher.launch(Manifest.permission.CAMERA)
            }
        }
    }
}
