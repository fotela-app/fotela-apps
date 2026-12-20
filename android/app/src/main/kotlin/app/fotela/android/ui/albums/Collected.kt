package app.fotela.android.ui.albums

import android.net.Uri

/** Photos that are together for a reason other than an album. */
sealed interface Collected {
    data object Favourites : Collected
    data object Undated : Collected
    data class Tag(val name: String) : Collected

    /** [month] is `2026-10`. */
    data class Month(val month: String) : Collected

    /** As the part of a route. */
    fun code(): String = Uri.encode(
        when (this) {
            Favourites -> "favourites"
            Undated -> "undated"
            is Tag -> "tag:$name"
            is Month -> "month:$month"
        },
    )

    companion object {
        /** [code] as navigation gives it back, decoded. */
        fun of(code: String): Collected = when {
            code.startsWith("tag:") -> Tag(code.removePrefix("tag:"))
            code.startsWith("month:") -> Month(code.removePrefix("month:"))
            code == "undated" -> Undated
            else -> Favourites
        }
    }
}
