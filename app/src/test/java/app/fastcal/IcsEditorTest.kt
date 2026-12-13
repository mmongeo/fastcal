package app.fastcal

import app.fastcal.data.Draft
import app.fastcal.data.Event
import app.fastcal.data.IcsEditor
import app.fastcal.data.IcsExpander
import app.fastcal.data.Repeat
import app.fastcal.data.Scope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** Every change is checked by expanding the result again, as a sync would. */
class IcsEditorTest {
    private val zone = ZoneId.of("America/Chicago")
    private val original = TimeZone.getDefault()
    @Before fun setZone() = TimeZone.setDefault(TimeZone.getTimeZone(zone))
    @After fun restore() = TimeZone.setDefault(original)

    private val editor = IcsEditor(zone)
    private val days = LocalDate.parse("2026-12-01")..LocalDate.parse("2026-12-31")
    private fun ics(body: String) = "BEGIN:VCALENDAR\nVERSION:2.0\nX-KEEP:calendar\n${body.trimIndent()}\nEND:VCALENDAR\n".replace("\n", "\r\n")
    private fun expand(ics: String, range: ClosedRange<LocalDate> = days): List<Event> = IcsExpander(range, "me@x.y", zone).expand(ics)
    private fun show(ics: String, range: ClosedRange<LocalDate> = days) = expand(ics, range).flatMap { e ->
        e.spans.map { s ->
            if (e.allDay) "${LocalDate.ofEpochDay(s.start)}..${LocalDate.ofEpochDay(s.end - 1)} ${e.title}"
            else "${at(s.start)}-${at(s.end).toLocalTime()} ${e.title}"
        }
    }.sorted()
    private fun at(ms: Long): LocalDateTime = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
    private fun key(t: String) = LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()
    private fun edit(ics: String, key: Long, scope: Scope, change: (Draft) -> Draft): String {
        val old = editor.read(ics, key, scope, "")
        return editor.edit(ics, key, scope, old, change(old))
    }

    private val weekly = ics("""
        BEGIN:VEVENT
        UID:a
        SUMMARY:Class
        DTSTART;TZID=America/Chicago:20261201T100000
        DTEND;TZID=America/Chicago:20261201T110000
        RRULE:FREQ=WEEKLY
        EXDATE;TZID=America/Chicago:20261208T100000
        SEQUENCE:3
        X-CUSTOM;X-P="a:b":kept
        BEGIN:VALARM
        ACTION:EMAIL
        TRIGGER:-PT1H
        ATTENDEE:mailto:me@x.y
        END:VALARM
        END:VEVENT
        BEGIN:VEVENT
        UID:a
        SUMMARY:Class (late)
        RECURRENCE-ID;TZID=America/Chicago:20261215T100000
        DTSTART;TZID=America/Chicago:20261215T140000
        DTEND;TZID=America/Chicago:20261215T150000
        END:VEVENT""")

    @Test fun startingPoint() = assertEquals(
        listOf("2026-12-01T10:00-11:00 Class", "2026-12-15T14:00-15:00 Class (late)", "2026-12-22T10:00-11:00 Class", "2026-12-29T10:00-11:00 Class"), show(weekly))

    @Test fun changeOneOccurrence() {
        val r = edit(weekly, key("2026-12-22T10:00"), Scope.THIS) { it.copy(title = "Exam", start = it.start.plusHours(1), end = it.end.plusHours(2)) }
        assertEquals(listOf("2026-12-01T10:00-11:00 Class", "2026-12-15T14:00-15:00 Class (late)", "2026-12-22T11:00-13:00 Exam", "2026-12-29T10:00-11:00 Class"), show(r))
        assertTrue(r.contains("X-KEEP:calendar") && r.contains("X-CUSTOM;X-P=\"a:b\":kept") && r.contains("ACTION:EMAIL"))
        // And the same one again.
        val again = edit(r, key("2026-12-22T10:00"), Scope.THIS) { assertEquals("Exam", it.title); it.copy(title = "Final") }
        assertEquals(listOf("2026-12-22T11:00-13:00 Final"), show(again).filter { "12-22" in it })
        assertEquals(4, show(again).size)
    }

    @Test fun renameOneOccurrenceKeepsItsTime() {
        val r = edit(weekly, key("2026-12-29T10:00"), Scope.THIS) { it.copy(title = "Party") }
        assertEquals(listOf("2026-12-29T10:00-11:00 Party"), show(r).filter { "12-29" in it })
    }

    @Test fun moveSeriesKeepsExceptions() {
        val r = edit(weekly, key("2026-12-22T10:00"), Scope.ALL) {
            assertEquals("2026-12-01T10:00", it.start.toString())
            assertEquals(Repeat.Kind.WEEKLY, it.repeat.kind)
            it.copy(start = it.start.plusDays(1).plusHours(2), end = it.end.plusDays(1).plusHours(2))
        }
        assertEquals(listOf("2026-12-02T12:00-13:00 Class", "2026-12-15T14:00-15:00 Class (late)", "2026-12-23T12:00-13:00 Class", "2026-12-30T12:00-13:00 Class"), show(r))
        assertTrue(r.contains("SEQUENCE:4"))
    }

    @Test fun textOnlyChangeLeavesTimesAlone() {
        val r = edit(weekly, key("2026-12-01T10:00"), Scope.ALL) { it.copy(location = "Room 1; left, then right") }
        assertEquals(show(weekly), show(r))
        assertEquals("Room 1; left, then right", expand(r)[0].location)
        assertTrue(r.contains("EXDATE;TZID=America/Chicago:20261208T100000\r\n"))
    }

    @Test fun seriesToAllDay() {
        val r = edit(weekly, key("2026-12-01T10:00"), Scope.ALL) { it.copy(allDay = true) }
        assertEquals(listOf("2026-12-01..2026-12-01 Class", "2026-12-15T14:00-15:00 Class (late)", "2026-12-22..2026-12-22 Class", "2026-12-29..2026-12-29 Class"), show(r))
    }

    @Test fun stopRepeating() {
        val r = edit(weekly, key("2026-12-22T10:00"), Scope.ALL) { it.copy(repeat = Repeat()) }
        assertEquals(listOf("2026-12-01T10:00-11:00 Class"), show(r))
    }

    @Test fun endDateIsInclusive() {
        val r = edit(weekly, key("2026-12-22T10:00"), Scope.ALL) { it.copy(repeat = it.repeat.copy(until = LocalDate.parse("2026-12-22"))) }
        assertEquals("2026-12-22T10:00-11:00 Class", show(r).last())
        assertEquals(LocalDate.parse("2026-12-22"), editor.read(r, key("2026-12-22T10:00"), Scope.ALL, "").repeat.until)
    }

    @Test fun deleteOne() {
        assertEquals(listOf("2026-12-01T10:00-11:00 Class", "2026-12-15T14:00-15:00 Class (late)", "2026-12-29T10:00-11:00 Class"),
            show(editor.delete(weekly, key("2026-12-22T10:00"), Scope.THIS)!!))
        // One that had been changed on its own must not come back at its original time.
        assertEquals(listOf("2026-12-01T10:00-11:00 Class", "2026-12-22T10:00-11:00 Class", "2026-12-29T10:00-11:00 Class"),
            show(editor.delete(weekly, key("2026-12-15T10:00"), Scope.THIS)!!))
    }

    @Test fun deleteFollowing() {
        assertEquals(listOf("2026-12-01T10:00-11:00 Class", "2026-12-15T14:00-15:00 Class (late)"), show(editor.delete(weekly, key("2026-12-22T10:00"), Scope.FOLLOWING)!!))
        assertEquals(listOf("2026-12-01T10:00-11:00 Class"), show(editor.delete(weekly, key("2026-12-15T10:00"), Scope.FOLLOWING)!!))
        assertNull(editor.delete(weekly, key("2026-12-01T10:00"), Scope.FOLLOWING))
        assertNull(editor.delete(weekly, key("2026-12-22T10:00"), Scope.ALL))
    }

    @Test fun allDaySeriesInEveryZone() {
        for (id in listOf("Pacific/Auckland", "UTC", "America/Los_Angeles")) {
            TimeZone.setDefault(TimeZone.getTimeZone(id))
            val z = ZoneId.of(id)
            val ed = IcsEditor(z)
            val bins = ics("BEGIN:VEVENT\nUID:b\nSUMMARY:Bins\nDTSTART;VALUE=DATE:20261201\nRRULE:FREQ=WEEKLY;BYDAY=TU;COUNT=9\nEND:VEVENT")
            fun dates(s: String) = IcsExpander(days, "", z).expand(s).flatMap { e -> e.spans.map { "${LocalDate.ofEpochDay(it.start).dayOfMonth}${if (e.title == "Bins") "" else "*"}" } }
            val k = LocalDate.parse("2026-12-15").toEpochDay()
            assertEquals(id, listOf("1", "8", "22", "29"), dates(ed.delete(bins, k, Scope.THIS)!!))
            assertEquals(id, listOf("1", "8"), dates(ed.delete(bins, k, Scope.FOLLOWING)!!))
            val old = ed.read(bins, k, Scope.THIS, "")
            assertEquals(id, "2026-12-15", old.start.toLocalDate().toString())
            val moved = ed.edit(bins, k, Scope.THIS, old, old.copy(title = "X", start = old.start.plusDays(1), end = old.end.plusDays(1)))
            assertEquals(id, listOf("1", "8", "22", "29", "16*"), dates(moved))
        }
    }

    @Test fun eventInAnotherZoneKeepsThatZone() {
        val paris = ics("BEGIN:VEVENT\nUID:p\nSUMMARY:Call\nDTSTART;TZID=Europe/Paris:20261201T160000\nDURATION:PT1H\nRRULE:FREQ=DAILY;COUNT=200\nEND:VEVENT")
        val r = edit(paris, key("2026-12-01T09:00"), Scope.ALL) {
            assertEquals("2026-12-01T09:00", it.start.toString())
            it.copy(start = it.start.plusHours(1), end = it.end.plusHours(1))
        }
        assertTrue(r.contains("DTSTART;TZID=Europe/Paris:20261201T170000") && r.contains("BEGIN:VTIMEZONE") && !r.contains("DURATION"))
        // The US changes its clocks two weeks before Paris does.
        val march = LocalDate.parse("2027-03-20")..LocalDate.parse("2027-03-20")
        assertEquals(listOf("2027-03-20T11:00-12:00 Call"), show(r, march))
        val one = editor.delete(r, key("2026-12-05T10:00"), Scope.THIS)!!
        assertFalse(show(one).any { "12-05" in it })
    }

    @Test fun utcSeriesExceptions() {
        val utc = ics("BEGIN:VEVENT\nUID:u\nSUMMARY:U\nDTSTART:20261201T160000Z\nDTEND:20261201T170000Z\nRRULE:FREQ=DAILY;COUNT=4\nEND:VEVENT")
        assertEquals(listOf("2026-12-01T10:00-11:00 U", "2026-12-02T10:00-11:00 U", "2026-12-04T10:00-11:00 U"), show(editor.delete(utc, key("2026-12-03T10:00"), Scope.THIS)!!))
    }

    @Test fun customRuleIsKept() {
        val rule = "FREQ=MONTHLY;BYDAY=1TU,3TU"
        val c = ics("BEGIN:VEVENT\nUID:c\nSUMMARY:Club\nDTSTART;TZID=America/Chicago:20261201T190000\nDTEND;TZID=America/Chicago:20261201T200000\nRRULE:$rule\nEND:VEVENT")
        val r = edit(c, key("2026-12-15T19:00"), Scope.ALL) {
            assertEquals(Repeat.Kind.CUSTOM, it.repeat.kind)
            it.copy(title = "Book club", start = it.start.plusHours(1), end = it.end.plusHours(1))
        }
        assertEquals(listOf("2026-12-01T20:00-21:00 Book club", "2026-12-15T20:00-21:00 Book club"), show(r))
    }

    @Test fun reminders() {
        val r = edit(weekly, key("2026-12-01T10:00"), Scope.ALL) { assertEquals(emptyList<Int>(), it.reminders); it.copy(reminders = listOf(10, 1440)) }
        assertEquals(listOf(10, 1440), expand(r).first { it.title == "Class" }.reminders)
        val s = edit(r, key("2026-12-01T10:00"), Scope.ALL) { assertEquals(listOf(10, 1440), it.reminders); it.copy(reminders = listOf(0, 1440)) }
        assertEquals(setOf(0, 1440), expand(s).first { it.title == "Class" }.reminders.toSet())
        assertTrue(s.contains("ACTION:EMAIL"))
    }

    @Test fun newRepeatingEvents() {
        fun make(kind: Repeat.Kind, allDay: Boolean = false, until: String? = null) = show(editor.create(
            Draft("n", "", "N", "", "", allDay, LocalDateTime.parse("2026-12-03T09:00"), LocalDateTime.parse("2026-12-03T09:30"),
                Repeat(kind, until?.let(LocalDate::parse)), listOf(-540)))).map { it.substring(8, 10).toInt() }
        for (allDay in listOf(false, true)) {
            assertEquals((3..31).toList(), make(Repeat.Kind.DAILY, allDay))
            assertEquals(listOf(3, 4, 5, 6), make(Repeat.Kind.DAILY, allDay, "2026-12-06"))
            assertEquals(listOf(3, 4, 7, 8, 9, 10, 11), make(Repeat.Kind.WEEKDAYS, allDay, "2026-12-13"))
            assertEquals(listOf(3, 10, 17, 24, 31), make(Repeat.Kind.WEEKLY, allDay))
            assertEquals(listOf(3), make(Repeat.Kind.MONTHLY, allDay))
            assertEquals(listOf(3), make(Repeat.Kind.YEARLY, allDay))
        }
    }

    @Test fun repeatsAcrossClockChange() {
        val ics = editor.create(Draft("n", "", "N", "", "", false, LocalDateTime.parse("2026-10-29T09:00"), LocalDateTime.parse("2026-10-29T10:00"), Repeat(Repeat.Kind.WEEKLY)))
        val range = LocalDate.parse("2026-10-25")..LocalDate.parse("2026-11-14")
        val expected = listOf("2026-10-29T09:00-10:00 N", "2026-11-05T09:00-10:00 N", "2026-11-12T09:00-10:00 N")
        assertEquals(expected, show(ics, range))
        assertEquals(expected, show(ics.replace("America/Chicago", "Custom"), range)) // by our own zone definition
    }

    @Test fun loneInvitationToOneOccurrence() {
        val lone = ics("BEGIN:VEVENT\nUID:l\nSUMMARY:Guest\nRECURRENCE-ID:20261210T160000Z\nDTSTART:20261210T170000Z\nDTEND:20261210T180000Z\nEND:VEVENT")
        assertEquals(key("2026-12-10T10:00"), expand(lone)[0].originalStart)
        assertEquals(listOf("2026-12-10T11:00-12:00 G"), show(edit(lone, key("2026-12-10T10:00"), Scope.THIS) { it.copy(title = "G") }))
        assertNull(editor.delete(lone, key("2026-12-10T10:00"), Scope.THIS))
    }

    @Test fun birthdays() {
        val today = LocalDate.parse("2026-12-13")
        fun add(date: String, known: Boolean) = editor.create(
            app.fastcal.data.Birthday.draft("b", "", "Ana", "", LocalDate.parse(date), known, listOf(-540), today))
        val years = LocalDate.parse("2026-01-01")..LocalDate.parse("2028-12-31")
        fun dates(ics: String) = expand(ics, years).single().spans.map { LocalDate.ofEpochDay(it.start).toString() }

        val known = add("1990-05-04", true)
        assertEquals(listOf("2026-05-04", "2027-05-04", "2028-05-04"), dates(known))
        val e = expand(known, years).single()
        assertEquals("Ana's birthday", e.title)
        assertEquals(1990, e.birthYear)
        assertEquals(listOf(-540), e.reminders)

        val unknown = add("2027-05-04", false)
        assertEquals(listOf("2026-05-04", "2027-05-04", "2028-05-04"), dates(unknown))
        assertNull(expand(unknown, years).single().birthYear)

        // Leap day: the 28th in other years.
        assertEquals(listOf("2026-02-28", "2027-02-28", "2028-02-29"), dates(add("1992-02-29", true)))

        // Correcting the date keeps the age right.
        val fixed = edit(known, LocalDate.parse("2026-05-04").toEpochDay(), Scope.ALL) {
            assertEquals(Repeat.Kind.YEARLY, it.repeat.kind)
            it.copy(start = it.start.withYear(1991), end = it.end.withYear(1991))
        }
        assertEquals(1991, expand(fixed, years).single().birthYear)
        assertEquals("2027-05-04", app.fastcal.data.Birthday.next(LocalDate.parse("1990-05-04"), today).toString())
        assertEquals("2026-12-13", app.fastcal.data.Birthday.next(LocalDate.parse("1990-12-13"), today).toString())
    }
}
