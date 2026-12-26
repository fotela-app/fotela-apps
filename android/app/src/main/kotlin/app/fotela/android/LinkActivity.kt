package app.fotela.android

import android.app.Activity
import android.os.Bundle

/**
 * Takes the `fotela://` links, which have a code in them, and opens the app without it. Android keeps
 * the link an activity was opened with, for its list of apps also over a restart. This one is not in
 * that list, so the code is in the app's memory only.
 */
class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.openedWith = intent.data?.toString()
        startActivity(packageManager.getLaunchIntentForPackage(packageName))
        finish()
    }
}
