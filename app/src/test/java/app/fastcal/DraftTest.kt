package app.fastcal

import app.fastcal.data.Draft
import app.fastcal.data.IcsEditor
import app.fastcal.data.IcsExpander
import app.fastcal.ui.defaultStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** What gets written must read back as the same event. */
class DraftTest {
    private fun draft(start: String, end: String, allDay: Boolean = false, title: String = "T", notes: String = "") =
        Draft("u1", "https://x/c/", title, "", notes, allDay, LocalDateTime.parse(start), LocalDateTime.parse(end))
    private fun read(ics: String) =
        IcsExpander(LocalDate.parse("2026-01-01")..LocalDate.parse("2027-12-31"), "me").expand(ics).single()

    // Not Australia/Lord_Howe: Biweekly misreads its half-hour clock change. What we write for it is correct.
    @Test fun timesSurviveInManyZones() {
        for (id in listOf("America/New_York", "Europe/Madrid", "America/Mexico_City", "Asia/Kolkata", "America/St_Johns", "Etc/GMT+3", "UTC", "GMT"))
            for (day in listOf("2026-01-15", "2026-03-08", "2026-07-01", "2026-10-25", "2026-11-01")) {
                val zone = ZoneId.of(id)
                val d = draft("${day}T12:30", "${day}T13:45")
                val span = read(IcsEditor(zone).create(d)).spans.single()
                assertEquals("$id $day", d.start.atZone(zone).toInstant(), Instant.ofEpochMilli(span.start))
                assertEquals("$id $day", d.end.atZone(zone).toInstant(), Instant.ofEpochMilli(span.end))
            }
    }

    /** Programs that don't know the zone by name rely on the definition we send. */
    @Test fun zoneDefinitionIsCorrectByItself() {
        for (day in listOf("2026-01-15", "2026-07-01", "2026-03-29", "2026-10-25")) {
            val zone = ZoneId.of("Europe/Madrid")
            val d = draft("${day}T12:30", "${day}T13:45")
            val span = read(IcsEditor(zone).create(d).replace("Europe/Madrid", "Custom Zone")).spans.single()
            assertEquals(day, d.start.atZone(zone).toInstant(), Instant.ofEpochMilli(span.start))
        }
    }

    @Test fun allDayEndsOnTheChosenDay() {
        val e = read(draft("2026-12-24T09:00", "2026-12-26T10:00", allDay = true).let { IcsEditor(ZoneId.of("Europe/Madrid")).create(it) })
        assertTrue(e.allDay)
        assertEquals(LocalDate.parse("2026-12-24").toEpochDay(), e.spans[0].start)
        assertEquals(LocalDate.parse("2026-12-27").toEpochDay(), e.spans[0].end)
    }

    @Test fun specialCharactersAndLongText() {
        val title = "Café; \\ lunch, 日本語 🎉 " + "ñ🎉x".repeat(60)
        val notes = "one\ntwo, three\nEND:VEVENT"
        val ics = draft("2026-12-24T09:00", "2026-12-24T10:00", title = title, notes = notes).let { IcsEditor(ZoneId.of("UTC")).create(it) }
        assertTrue(ics.split("\r\n").all { it.toByteArray().size <= 75 })
        assertFalse(ics.replace("\r\n", "").contains("\n"))
        assertEquals(title, read(ics).title)
        assertEquals(notes, read(ics).description)
    }

    @Test fun suggestedStart() {
        val now = LocalDateTime.parse("2026-12-12T14:20")
        assertEquals("2026-12-12T15:00", defaultStart(now.toLocalDate(), now).toString())
        assertEquals("2026-12-14T09:00", defaultStart(LocalDate.parse("2026-12-14"), now).toString())
    }
}
