package app.fotela.library

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import uniffi.fotela_app_core.CoreException
import uniffi.fotela_app_core.EndChoice
import uniffi.fotela_app_core.endDay

/**
 * When something ends. The core works out the day; here it becomes the moment that day begins on
 * this phone, which knows its zone and daylight saving time, and back.
 */
object Ends {
    /** The time the server is sent for [choice]; null for never. Throws [NotUnderstood] for a day that has passed. */
    fun time(choice: EndChoice, now: Instant, zone: ZoneId = ZoneId.systemDefault()): String? {
        val day = try {
            endDay(choice, now.atZone(zone).toLocalDate().toString())
        } catch (e: CoreException) {
            throw NotUnderstood(e)
        }
        return day?.let { LocalDate.parse(it).atStartOfDay(zone).toInstant().toString() }
    }

    /** The phone's day of an end the server holds; null when it is no time. */
    fun day(ends: String, zone: ZoneId = ZoneId.systemDefault()): LocalDate? = try {
        Instant.parse(ends).atZone(zone).toLocalDate()
    } catch (_: DateTimeParseException) {
        null
    }

    /** What the server holds, as a choice: a day, or never. */
    fun choice(ends: String?, zone: ZoneId = ZoneId.systemDefault()): EndChoice =
        ends?.let { day(it, zone) }?.let { EndChoice.Date(it.toString()) } ?: EndChoice.Never
}
