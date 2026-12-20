package app.fotela.library

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import uniffi.fotela_app_core.EndChoice

class EndsTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    /** Still the 14th in Berlin's winter, 23:30. */
    private val now = Instant.parse("2026-12-14T22:30:00Z")

    @Test
    fun `an end is the midnight of this phone's zone, in summer time where that day has it`() {
        assertEquals("2026-12-15T23:00:00Z", Ends.time(EndChoice.Tomorrow, now, berlin))
        assertEquals("2027-01-13T23:00:00Z", Ends.time(EndChoice.Days30, now, berlin))
        assertEquals("2027-06-30T22:00:00Z", Ends.time(EndChoice.Date("2027-07-01"), now, berlin))
        assertNull(Ends.time(EndChoice.Never, now, berlin))
    }

    @Test
    fun `today is the phone's day and not that of UTC`() {
        val later = Instant.parse("2026-12-14T23:30:00Z")
        assertThrows(NotUnderstood::class.java) { Ends.time(EndChoice.Date("2026-12-15"), later, berlin) }
        assertEquals("2026-12-14T23:00:00Z", Ends.time(EndChoice.Date("2026-12-15"), now, berlin))
    }

    @Test
    fun `an end comes back from the server as the day it was chosen as`() {
        val choice = EndChoice.Date("2027-07-01")
        val sent = Ends.time(choice, now, berlin)
        assertEquals(choice, Ends.choice(sent, berlin))
        assertEquals(LocalDate.of(2027, 7, 1), Ends.day(sent!!, berlin))
        assertEquals(EndChoice.Never, Ends.choice(null, berlin))
        assertNull(Ends.day("soon", berlin))
    }
}
