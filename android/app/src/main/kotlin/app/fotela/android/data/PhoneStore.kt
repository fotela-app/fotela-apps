package app.fotela.android.data

import android.content.Context
import android.content.SharedPreferences
import app.fotela.account.Account
import app.fotela.account.AccountStore
import app.fotela.sync.SyncChoice
import java.io.IOException
import java.time.Instant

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
    }

    override fun remove() {
        known = null
        write { clear() }
        try {
            keys.remove()
        } catch (_: IOException) {
            // A key left behind opens nothing: what it closed is gone.
        }
    }

    /** What to sync; null until the person has chosen. */
    val choice: SyncChoice?
        get() = SyncChoice(
            library = account?.library ?: return null,
            since = Instant.ofEpochMilli(file.getLong("since", -1).also { if (it < 0) return null }),
            everything = file.getBoolean("everything", false),
            folders = file.getStringSet("folders", null)?.toSet() ?: return null,
        )

    fun choose(since: Instant, everything: Boolean, folders: Set<String>) = write {
        putLong("since", since.toEpochMilli())
        putBoolean("everything", everything)
        putStringSet("folders", folders)
    }

    var paused: Boolean
        get() = file.getBoolean("paused", false)
        set(on) = write { putBoolean("paused", on) }

    /** On the disk when this returns: a choice that is lost would be a sync that silently stops. */
    private fun write(change: SharedPreferences.Editor.() -> Unit) {
        if (!file.edit().apply(change).commit()) throw IOException("could not write to the phone's storage")
    }
}
