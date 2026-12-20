package app.fotela.android.background

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import app.fotela.android.App
import app.fotela.android.data.Holds
import app.fotela.android.data.Who
import app.fotela.sync.PhotoAccess
import app.fotela.sync.Runner
import app.fotela.sync.Stall
import app.fotela.sync.SyncSettings
import app.fotela.sync.SyncStatus
import app.fotela.sync.Wish
import app.fotela.sync.Worked
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sending while the app is closed. Android's jobs, its service and its alarm call in here, and what
 * they do is the same: ask the [Runner] to send, and tell the person when that does not work.
 */
class Background(private val app: App) {
    val notices = Notices(app)
    private val jobs = Jobs(app)
    private val holds = Holds(app)
    private val kept = app.getSharedPreferences("background", Context.MODE_PRIVATE)
    private val _open = MutableStateFlow(false)

    /** Whether the app is on the screen. */
    val open: StateFlow<Boolean> = _open

    /** What the person wants: photos sent while the app is closed, and over which networks. */
    private data class Wanted(val send: Boolean, val mobileData: Boolean)

    private val wanted: Flow<Wanted> = combine(app.session.who.filterNotNull(), app.store.settings, ::wanted).distinctUntilChanged()

    private fun wanted(who: Who, settings: SyncSettings) = Wanted(
        who.account != null && !who.needsLogin && settings.choice != null && settings.background && !settings.paused,
        settings.mobileData,
    )

    /**
     * For a job that ends because the person paused or logged out: it must not begin anything again.
     * Null while the login is not read yet.
     */
    private val wantedNow get() = app.session.who.value?.let { wanted(it, app.store.settings.value).send }

    /** [wanted], and what Android lets the app see of the photos. */
    private val allowed: StateFlow<Boolean?> = combine(wanted, app.permission.state) { wanted, seen ->
        wanted.send && seen.locations && (seen.access == PhotoAccess.All || seen.access == PhotoAccess.Some)
    }.stateIn(app.scope, SharingStarted.Eagerly, null)

    private val runner = Runner(app.scope, app.sync.status, allowed, look = { app.sync.look() }) { who -> app.sync.keepSending(who) }
    private var onScreen: Job? = null

    /** Whether the transfer goes on now, and whether the person ended it since the app was last opened. */
    private val transferring = MutableStateFlow(false)
    @Volatile private var endedByPerson = false

    /** Follows what decides about sending, for as long as the app's process is there. */
    fun follow() {
        app.scope.launch { wanted.collect { jobs.arrange(it.send, it.mobileData) } }
        // Older photos take long. While the app is on the screen, Android lets it begin what goes on after.
        app.scope.launch {
            combine(open, allowed, app.sync.status) { open, allowed, now -> now.runs.takeIf { open && allowed == true && now.sends } }
                .distinctUntilChanged().collectLatest {
                    if (it != null) {
                        delay(SOON)
                        startTransfer()
                    }
                }
        }
        app.scope.launch {
            combine(app.session.who.filterNotNull(), open) { who, open -> (who.account != null && who.needsLogin) to open }
                .distinctUntilChanged().collectLatest { (stopped, open) -> tellOfLogin(stopped, open) }
        }
    }

    fun opened() {
        endedByPerson = false
        _open.value = true
        notices.takeAway()
        if (onScreen?.isActive != true) onScreen = app.scope.launch { runner.wanted(Wish.App) { awaitCancellation() } }
    }

    /**
     * Still on the screen, but about to leave it: the last moment at which Android allows a transfer to
     * begin. The job of Android 14 waits for its network by itself, so it is made also while nothing can
     * be sent; the service of those before would only stand there.
     */
    fun leaving() {
        val status = app.sync.status.value
        if (allowed.value == true && if (Build.VERSION.SDK_INT >= 34) status.unsent else status.sends) startTransfer()
    }

    fun closed() {
        _open.value = false
        onScreen?.cancel()
    }

    private fun startTransfer(): Boolean =
        transferring.value || (!endedByPerson && jobs.startTransfer(app.store.settings.value.mobileData))

    /** Work of Android's short jobs: what is new is sent, without a notification. */
    suspend fun work(wish: Wish): Worked {
        app.permission.read()
        app.says.read()
        // Android gives short jobs little time in a day: none of it is spent beside a transfer.
        val how = merge(
            flow { emit(runner.work(wish)) },
            transferring.filter { it && wish != Wish.Transfer }.map { Worked.Done },
        ).first()
        look()
        return how
    }

    /** Has Android tell of the next photo. False when nobody wants that any more; not known counts as wanted. */
    fun watch(): Boolean = (wantedNow != false).also { if (it) jobs.watch(app.store.settings.value.mobileData) }

    /** Android ended a short job with photos left. Before Android 14 the service can go on with them. */
    fun cutOff() {
        if (Build.VERSION.SDK_INT < 34 && wantedNow == true && app.sync.status.value.sends) startTransfer()
    }

    /** Sends older photos until none is left, and has the notification shown again when it changes. */
    suspend fun transfer(show: () -> Unit): Worked = coroutineScope {
        transferring.value = true
        val shown = launch {
            app.sync.status.collect {
                show()
                // Android drops what comes more often.
                delay(1.seconds)
            }
        }
        try {
            work(Wish.Transfer)
        } finally {
            transferring.value = false
            shown.cancel()
        }
    }

    fun endedByPerson() {
        endedByPerson = true
    }

    /** After a restart of the phone, or an update of the app. */
    suspend fun restarted() {
        val now = wanted.first()
        jobs.arrange(now.send, now.mobileData)
        // The job of Android 14 is kept by Android; the service of those before is not.
        if (Build.VERSION.SDK_INT >= 34 || allowed.filterNotNull().first() != true) return
        app.sync.read()
        if (app.sync.status.value.waiting > 0) startTransfer()
    }

    private val looking = Mutex()

    /** Tells the person, once, when photos have waited a day and nothing reached the server. */
    suspend fun look() = looking.withLock {
        val wants = wanted.first().send
        // Also when it is known: photos taken since, with no job run, are just what this is for.
        app.sync.read()
        val status = app.sync.status.value
        // What the phone does not give out stays, whether the app is opened or not.
        val waiting = status.waiting - status.unreadable
        // Without access there is no telling what waits, and that is as bad.
        val blind = wants && allowed.value == false
        val before = Stall(kept.getLong("since", -1).takeIf { it >= 0 }?.let(Instant::ofEpochMilli), kept.getBoolean("told", false))
        val now = before.look(if (!wants) 0 else if (blind) 1 else waiting, status.lastReached, Instant.now())
        val tells = now.told && !before.told
        // The person chose to wait for Wi-Fi, and knows it better than the phone.
        if (tells && !blind && holds.waitsForWifi(app.store.settings.value)) return@withLock
        kept.edit {
            now.since?.let { putLong("since", it.toEpochMilli()) } ?: remove("since")
            putBoolean("told", now.told)
        }
        if (tells && !open.value) notices.openTheApp(now.since!!, if (blind) 0 else waiting)
        if (!now.told) notices.takeAwayOpenTheApp()
    }

    private suspend fun tellOfLogin(stopped: Boolean, open: Boolean) {
        if (stopped && !open && !kept.getBoolean("told_of_login", false)) {
            app.sync.read()
            notices.logInAgain(app.sync.status.value.waiting)
        }
        // On the screen the app says it itself.
        kept.edit { putBoolean("told_of_login", stopped) }
    }

    private val SyncStatus.sends get() = waiting > 0 && progress != null && progress!!.hold == null && !progress!!.serverSilent

    private companion object {
        /** A few new photos are sent before a notification would be worth it. */
        val SOON = 5.seconds
    }
}
