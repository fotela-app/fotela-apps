package app.fotela.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fotela.android.ui.FotelaTheme
import app.fotela.android.ui.Screens

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            FotelaTheme { Screens() }
            val settings by app.store.settings.collectAsStateWithLifecycle()
            val status by app.sync.status.collectAsStateWithLifecycle()
            val view = LocalView.current
            SideEffect { view.keepScreenOn = settings.keepScreenOn && status.progress != null && status.waiting > 0 }
        }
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
