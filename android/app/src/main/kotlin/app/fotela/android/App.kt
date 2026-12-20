package app.fotela.android

import android.app.Application
import android.content.Context
import android.os.Build
import app.fotela.account.Accounts
import app.fotela.android.data.PhoneStore
import app.fotela.android.data.Session
import app.fotela.sync.EventLog
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.Call

/** The app's parts, each made once. */
class App : Application(), SingletonImageLoader.Factory {
    /** For work that goes on when a screen closes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store by lazy { PhoneStore(this) }
    val log by lazy { EventLog(File(filesDir, "events.jsonl")) }
    val session by lazy { Session(Accounts(store, log, "${Build.MODEL} (fotela)"), store, log, scope) }

    /** Pictures go through the server's own client, with its token and its rules. */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val calls = Call.Factory { request ->
            (session.who.value?.server ?: throw IOException("not logged in")).calls.newCall(request)
        }
        return ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory(callFactory = { calls })) }.build()
    }
}

val Context.app: App get() = applicationContext as App
