package app.fotela.android.data

import android.content.Context
import androidx.core.content.edit
import app.fotela.sync.PhotoAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the person lets the app see of the phone's photos. */
class PhotoPermission(context: Context, private val photos: PhonePhotos) {
    data class State(
        val access: PhotoAccess,
        /** Whether photos come with their location in them; without it none is sent. */
        val locations: Boolean,
    )

    // Android does not tell "not asked yet" from "refused".
    private val asked = context.getSharedPreferences("asked", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(now())
    val state: StateFlow<State> = _state

    /** Reads it again: Android does not say when it changes. */
    fun read() {
        _state.value = now()
    }

    /** Call it with the answer to Android's question about [PhonePhotos.toAsk]. */
    fun answered() {
        asked.edit { putBoolean("photos", true) }
        read()
    }

    private fun now(): State {
        val access = photos.access()
        return State(
            if (access == PhotoAccess.None && !asked.getBoolean("photos", false)) PhotoAccess.NotAsked else access,
            photos.givesLocations(),
        )
    }
}
