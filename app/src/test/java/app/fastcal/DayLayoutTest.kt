package app.fastcal

import app.fastcal.data.Cal
import app.fastcal.data.Event
import app.fastcal.data.Occurrence
import app.fastcal.data.Span
import app.fastcal.reminders.Reminders
import app.fastcal.ui.DayLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class DayLayoutTest {
    private val day = LocalDate.parse("2026-12-10")
    private val utc = ZoneId.of("UTC")
    private fun ev(name: String, from: String, to: String, vararg reminders: Int): Occurrence {
        val s = Span(Instant.parse(from + ":00Z").toEpochMilli(), Instant.parse(to + ":00Z").toEpochMilli())
        return Occurrence.of(Event(name, name, allDay = false, spans = listOf(s), reminders = reminders.toList()), s, Cal("u", "c", 0), utc)
    }
    private fun place(vararg e: Occurrence) = DayLayout.place(e.toList(), day).associate { it.event.title to "${it.start}-${it.end} ${it.column + 1}/${it.columns}" }

    @Test fun overlapsGoSideBySide() = assertEquals(
        mapOf("a" to "540-660 1/2", "b" to "600-720 2/2", "c" to "660-690 1/2", "d" to "780-840 1/1"),
        place(ev("a", "2026-12-10T09:00", "2026-12-10T11:00"), ev("b", "2026-12-10T10:00", "2026-12-10T12:00"),
            ev("c", "2026-12-10T11:00", "2026-12-10T11:10"), ev("d", "2026-12-10T13:00", "2026-12-10T14:00")))

    @Test fun overnightAndEdges() {
        assertEquals(mapOf("n" to "1380-1440 1/1"), place(ev("n", "2026-12-10T23:00", "2026-12-11T02:00")))
        assertEquals(mapOf("n" to "0-120 1/1"), place(ev("n", "2026-12-09T23:00", "2026-12-10T02:00")))
        assertEquals(mapOf("m" to "1320-1440 1/1"), place(ev("m", "2026-12-10T22:00", "2026-12-11T00:00")))
        assertEquals(mapOf("z" to "1410-1440 1/1"), place(ev("z", "2026-12-10T23:55", "2026-12-10T23:55")))
        assertEquals(emptyMap<String, String>(), place(ev("long", "2026-12-09T10:00", "2026-12-11T10:00")))
    }

    @Test fun remindersDue() {
        val e = ev("a", "2026-12-10T09:00", "2026-12-10T10:00", 0, 10, 1440)
        fun due(a: String, b: String) = Reminders.due(listOf(e), Instant.parse(a), Instant.parse(b), utc).map { it.at.toString() }
        assertEquals(listOf("2026-12-09T09:00:00Z", "2026-12-10T08:50:00Z", "2026-12-10T09:00:00Z"), due("2026-12-01T00:00:00Z", "2026-12-31T00:00:00Z"))
        assertEquals(listOf("2026-12-10T09:00:00Z"), due("2026-12-10T08:50:00Z", "2026-12-10T09:00:00Z"))
    }
}
