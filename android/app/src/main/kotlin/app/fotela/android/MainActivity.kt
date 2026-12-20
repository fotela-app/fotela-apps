package app.fotela.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.Screens
import app.fotela.android.ui.account.OpenedLink

class MainActivity : ComponentActivity() {
    private val link: OpenedLink by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        setContent {
            FotelaTheme { Screens(link) }
            val settings by app.store.settings.collectAsStateWithLifecycle()
            val status by app.sync.status.collectAsStateWithLifecycle()
            val view = LocalView.current
            SideEffect { view.keepScreenOn = settings.keepScreenOn && status.progress != null && status.waiting > 0 }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    /** A browser's sign-in link, opened by the phone's camera. Opened again from the list of apps it is old. */
    private fun take(intent: Intent) {
        val address = intent.data ?: return
        if (intent.action == Intent.ACTION_VIEW && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) link.open(address.toString())
    }

    override fun onStart() {
        super.onStart()
        app.opened()
    }

    override fun onResume() {
        super.onResume()
        // The person may come back from Android's settings, or from its question.
        app.permission.read()
    }

    override fun onStop() {
        super.onStop()
        // Turning the phone does not break off an upload.
        if (!isChangingConfigurations) app.closed()
    }
}
