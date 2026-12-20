package app.fotela.android.data

import android.content.Context
import android.content.SharedPreferences
import app.fotela.account.Account
import app.fotela.account.AccountStore
import app.fotela.sync.SyncChoice
import app.fotela.sync.SyncSettings
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the app keeps about the person's account and their choices about sync, in one file, which
 * Android is told to leave out of its backups. The token is in it encrypted.
 */
class PhoneStore(context: Context, name: String = "account") : AccountStore {
    private val file: SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val keys = Keys("app.fotela.$name")

    override val account: Account?
        get() = Account(
            server = file.getString("server", null) ?: return null,
            login = file.getString("login", null) ?: return null,
            deviceId = file.getString("device", null) ?: return null,
            library = file.getString("library", null) ?: return null,
            libraryName = file.getString("library_name", null) ?: return null,
        )

    /** Read once: the keystore is slow. */
    @Volatile private var known: Pair<String, String>? = null

    override val token: String?
        get() {
            val sealed = file.getString("token", null) ?: return null
            known?.let { (of, token) -> if (of == sealed) return token }
            return try {
                keys.decrypt(sealed).also { known = sealed to it }
            } catch (_: IOException) {
                null
            }
        }

    override fun check() {
        if (keys.decrypt(keys.encrypt("probe")) != "probe") throw IOException("Android's keystore does not give back what it was given")
        write { putLong("checked", System.currentTimeMillis()) }
    }

    @Synchronized
    override fun save(account: Account, token: String) {
        val sealed = keys.encrypt(token)
        write {
            putString("server", account.server)
            putString("login", account.login)
            putString("device", account.deviceId)
            putString("library", account.library)
            putString("library_name", account.libraryName)
            putString("token", sealed)
        }
        _settings.value = readSettings()
    }

    @Synchronized
    override fun remove() {
        known = null
        write { clear() }
        _settings.value = readSettings()
        try {
            keys.remove()
        } catch (_: IOException) {
            // A key left behind opens nothing: what it closed is gone.
        }
    }

    private val _settings = MutableStateFlow(readSettings())

    /** What the person set about sync. */
    val settings: StateFlow<SyncSettings> = _settings

    /** Keeps a change of the settings. Which library is not one of them: see [sendTo]. */
    @Synchronized
    fun change(how: (SyncSettings) -> SyncSettings) {
        val new = how(_settings.value)
        write {
            new.choice?.let {
                putLong("since", it.since.toEpochMilli())
                putBoolean("everything", it.everything)
                putStringSet("folders", it.folders)
            }
            putBoolean("paused", new.paused)
            putBoolean("background", new.background)
            putBoolean("mobile_data", new.mobileData)
            putBoolean("keep_screen_on", new.keepScreenOn)
        }
        _settings.value = readSettings()
    }

    /** The phone's photos go to another library from now on. */
    @Synchronized
    fun sendTo(slug: String, name: String) {
        write {
            putString("library", slug)
            putString("library_name", name)
        }
        _settings.value = readSettings()
    }

    /** The library the Photos tab was last asked to show; null before that. */
    val shownLibrary: String? get() = file.getString("shown_library", null)

    /** Whether the Photos tab shows the phone's own photos. */
    val showsPhone: Boolean get() = file.getBoolean("shows_phone", true)

    @Synchronized
    fun show(library: String?, phone: Boolean) = write {
        putString("shown_library", library)
        putBoolean("shows_phone", phone)
    }

    private fun readSettings() = SyncSettings(
        choice = readChoice(),
        paused = file.getBoolean("paused", false),
        background = file.getBoolean("background", true),
        mobileData = file.getBoolean("mobile_data", false),
        keepScreenOn = file.getBoolean("keep_screen_on", false),
    )

    private fun readChoice(): SyncChoice? = SyncChoice(
        library = account?.library ?: return null,
        since = Instant.ofEpochMilli(file.getLong("since", -1).also { if (it < 0) return null }),
        everything = file.getBoolean("everything", false),
        folders = file.getStringSet("folders", null)?.toSet() ?: return null,
    )

    /** On the disk when this returns: a choice that is lost would be a sync that silently stops. */
    private fun write(change: SharedPreferences.Editor.() -> Unit) {
        if (!file.edit().apply(change).commit()) throw IOException("could not write to the phone's storage")
    }
}
