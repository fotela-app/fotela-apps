package app.fotela.android.ui.account

import android.app.Activity
import android.app.KeyguardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.fotela.android.R

/** Whether the person holding the phone is its owner. */
enum class Owner { Proved, NotConfirmed, NoScreenLock }

/** Gives what asks, with a title, for the phone's screen lock; what came of it goes to the function given. */
typealias OwnerCheck = @Composable (onAnswer: (Owner) -> Unit) -> (title: String) -> Unit

/**
 * Asks for the fingerprint, face, PIN, pattern or password that unlocks this phone, on Android's own
 * screen. One way for every Android version, which newer ones only advise against.
 */
val ScreenLock: OwnerCheck = { onAnswer ->
    val now by rememberUpdatedState(onAnswer)
    val keyguard = LocalContext.current.getSystemService(KeyguardManager::class.java)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        now(if (it.resultCode == Activity.RESULT_OK) Owner.Proved else Owner.NotConfirmed)
    }
    remember(keyguard, launcher) {
        { title: String ->
            @Suppress("DEPRECATION")
            val ask = if (keyguard.isDeviceSecure) keyguard.createConfirmDeviceCredentialIntent(title, null) else null
            if (ask == null) now(Owner.NoScreenLock) else launcher.launch(ask)
        }
    }
}

/** Why it goes no further; null when the owner was there. */
@Composable
fun ownerText(owner: Owner?): String? = when (owner) {
    Owner.NotConfirmed -> stringResource(R.string.owner_not_confirmed)
    Owner.NoScreenLock -> stringResource(R.string.owner_no_screen_lock)
    Owner.Proved, null -> null
}
