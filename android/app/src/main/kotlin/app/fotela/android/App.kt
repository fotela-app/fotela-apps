package app.fotela.android

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.SystemClock
import app.fotela.account.Accounts
import app.fotela.android.background.Background
import app.fotela.android.data.Holds
import app.fotela.android.data.Libraries
import app.fotela.android.data.PhonePhotos
import app.fotela.android.data.PhoneSays
import app.fotela.android.data.PhoneStore
import app.fotela.android.data.PhotoPermission
import app.fotela.android.data.Session
import app.fotela.android.ui.photos.PhoneThumbnailFetcher
import app.fotela.android.ui.photos.PhoneThumbnailKeyer
import app.fotela.faces.FaceOutbox
import app.fotela.faces.NotLoggedIn
import app.fotela.sync.Sync
import app.fotela.sync.Unfinished
import app.fotela.sync.eventLogs
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import okhttp3.Call
import uniffi.fotela_app_core.Arrivals
import uniffi.fotela_app_core.lookAtArrivals

/** The app's parts, each made once. */
class App : Application(), SingletonImageLoader.Factory {
    /** For work that goes on when a screen closes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store by lazy { PhoneStore(this) }
    val log by lazy { eventLogs(File(filesDir, "events")) { store.account } }
    val session by lazy { Session(Accounts(store, log, "${Build.MODEL} (fotela)"), store, log, scope) }
    val photos by lazy { PhonePhotos(this) }
    val permission by lazy { PhotoPermission(this, photos) }
    val sync by lazy {
        Sync(
            files = photos,
            // A permission given or taken away changes what there is to send as well.
            changes = merge(photos.changes, permission.state.drop(1).map {}),
            settings = store.settings,
            server = session.who.map { who -> who?.server?.takeIf { !who.needsLogin } }
                .distinctUntilChangedBy { it?.base to it?.token },
            hold = flow { emitAll(Holds(this@App).now(store.settings, background.open, says.state)) },
            log = log,
            unfinished = Unfinished(File(filesDir, "unfinished")),
            onRefused = session::read,
        )
    }
    val says by lazy { PhoneSays(this) }
    val background by lazy { Background(this) }
    val libraries by lazy { Libraries(session.who, store, scope, session::refused) }

    /** The link the app was opened with, for [MainActivity] to take. It has a code, so it is nowhere else. */
    var openedWith: String? = null

    /** Counts on when the phone's clock is set. What was read, and answers sent, are compared by it. */
    val clock: () -> Long = SystemClock::elapsedRealtime
    val faceAnswers by lazy {
        FaceOutbox(
            scope,
            ask = { slug, change, id -> (libraries.state.value.client ?: throw NotLoggedIn()).send(slug, change, id) },
            now = clock,
            onDrained = libraries::refresh,
        )
    }

    override fun onCreate() {
        super.onCreate()
        background.follow()
        scope.launch {
            // Nothing of a library is left for the next person when somebody logs out.
            session.who.filterNotNull().map { it.account == null }.distinctUntilChanged().filter { it }.collect {
                faceAnswers.clear()
                SingletonImageLoader.get(this@App).run {
                    memoryCache?.clear()
                    diskCache?.clear()
                }
            }
        }
        // What this phone has sent shows in its library. opened() reads what came while it was away.
        scope.launch {
            background.open.collectLatest { open ->
                var seen = Arrivals(null, null, false)
                while (open) {
                    val now = sync.status.value
                    if (now.known) {
                        val look = lookAtArrivals(seen, now.onServer.size.toULong(), now.progress != null, clock())
                        seen = look.seen
                        if (look.readNow) libraries.refresh()
                    }
                    delay(5.seconds)
                }
            }
        }
        // What waited for a new login goes on with it.
        scope.launch { libraries.state.map { it.client }.distinctUntilChanged().filterNotNull().collect { faceAnswers.tryAgain() } }
    }

    /** The app is on the screen: what is waiting is sent. */
    fun opened() {
        read()
        // What came to the server from elsewhere while the app was away.
        scope.launch { libraries.refresh() }
        background.opened()
    }

    /** Reads what Android does not tell of when it changes. */
    fun read() {
        permission.read()
        says.read()
    }

    /** Pictures go through the server's own client, with its token and its rules. */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val calls = Call.Factory { request ->
            (session.who.value?.server ?: throw IOException("not logged in")).calls.newCall(request)
        }
        return ImageLoader.Builder(context).components {
            add(OkHttpNetworkFetcherFactory(callFactory = { calls }))
            add(PhoneThumbnailKeyer)
            add(PhoneThumbnailFetcher.Factory())
        }.build()
    }
}

val Context.app: App get() = applicationContext as App
