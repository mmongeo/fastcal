package app.fastcal

import app.fastcal.data.Event
import app.fastcal.data.IcsExpander
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

class IcsExpanderTest {
    private val original = TimeZone.getDefault()
    @After fun restore() = TimeZone.setDefault(original)

    private fun expand(zone: String, body: String, from: String = "2026-12-01", to: String = "2026-12-31"): List<Event> {
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val ics = "BEGIN:VCALENDAR\nVERSION:2.0\n${body.trimIndent()}\nEND:VCALENDAR\n".replace("\n", "\r\n")
        return IcsExpander(LocalDate.parse(from)..LocalDate.parse(to), "me@example.com", ZoneId.of(zone)).expand(ics)
    }
    private fun days(e: Event) = e.spans.map { LocalDate.ofEpochDay(it.start).toString() }
    private fun times(e: Event) = e.spans.map { Instant.ofEpochMilli(it.start).toString() }

    @Test fun allDayIsTheSameDateInEveryZone() {
        for (zone in listOf("Pacific/Auckland", "UTC", "America/Los_Angeles", "Pacific/Kiritimati")) {
            val e = expand(zone, """
                BEGIN:VEVENT
                UID:a
                SUMMARY:Trip
                DTSTART;VALUE=DATE:20261210
                DTEND;VALUE=DATE:20261213
                END:VEVENT""").single()
            assertEquals(zone, listOf("2026-12-10"), days(e))
            assertEquals(3, e.spans[0].end - e.spans[0].start)
        }
    }

    @Test fun allDayRecurrenceWithExdateInEveryZone() {
        for (zone in listOf("Pacific/Auckland", "UTC", "America/Los_Angeles")) {
            val e = expand(zone, """
                BEGIN:VEVENT
                UID:a
                SUMMARY:Bins
                DTSTART;VALUE=DATE:20200107
                RRULE:FREQ=WEEKLY;BYDAY=TU
                EXDATE;VALUE=DATE:20261215
                END:VEVENT""").single()
            assertEquals(zone, listOf("2026-12-01", "2026-12-08", "2026-12-22", "2026-12-29"), days(e))
        }
    }

    @Test fun weeklyKeepsWallClockAcrossDst() {
        // Device in another zone than the event; New York leaves DST on 2026-11-01.
        val e = expand("Europe/Madrid", """
            BEGIN:VEVENT
            UID:a
            SUMMARY:Standup
            DTSTART;TZID=America/New_York:20261026T090000
            DTEND;TZID=America/New_York:20261026T093000
            RRULE:FREQ=WEEKLY;COUNT=3
            END:VEVENT""", "2026-10-01", "2026-11-30").single()
        assertEquals(listOf("2026-10-26T13:00:00Z", "2026-11-02T14:00:00Z", "2026-11-09T14:00:00Z"), times(e))
        assertEquals(30 * 60_000L, e.spans[0].end - e.spans[0].start)
    }

    @Test fun movedAndCancelledOccurrences() {
        val events = expand("UTC", """
            BEGIN:VEVENT
            UID:a
            SUMMARY:Weekly
            DTSTART;TZID=Europe/London:20261201T100000
            DTEND;TZID=Europe/London:20261201T110000
            RRULE:FREQ=WEEKLY
            EXDATE;TZID=Europe/London:20261208T100000
            END:VEVENT
            BEGIN:VEVENT
            UID:a
            SUMMARY:Weekly (moved)
            RECURRENCE-ID;TZID=Europe/London:20261215T100000
            DTSTART;TZID=Europe/London:20261216T140000
            DTEND;TZID=Europe/London:20261216T150000
            END:VEVENT
            BEGIN:VEVENT
            UID:a
            SUMMARY:Weekly
            STATUS:CANCELLED
            RECURRENCE-ID;TZID=Europe/London:20261222T100000
            DTSTART;TZID=Europe/London:20261222T100000
            DTEND;TZID=Europe/London:20261222T110000
            END:VEVENT""")
        assertEquals(listOf("Weekly", "Weekly (moved)"), events.map { it.title })
        assertEquals(listOf("2026-12-01T10:00:00Z", "2026-12-29T10:00:00Z"), times(events[0]))
        assertEquals(listOf("2026-12-16T14:00:00Z"), times(events[1]))
    }

    @Test fun outlookTimeZoneDefinition() {
        val e = expand("UTC", """
            BEGIN:VTIMEZONE
            TZID:Custom Pacific
            BEGIN:STANDARD
            DTSTART:16010101T020000
            TZOFFSETFROM:-0700
            TZOFFSETTO:-0800
            RRULE:FREQ=YEARLY;BYDAY=1SU;BYMONTH=11
            END:STANDARD
            BEGIN:DAYLIGHT
            DTSTART:16010101T020000
            TZOFFSETFROM:-0800
            TZOFFSETTO:-0700
            RRULE:FREQ=YEARLY;BYDAY=2SU;BYMONTH=3
            END:DAYLIGHT
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:a
            SUMMARY:Call
            DTSTART;TZID=Custom Pacific:20261026T090000
            DURATION:PT1H
            RRULE:FREQ=WEEKLY;COUNT=2
            END:VEVENT""", "2026-10-01", "2026-11-30").single()
        assertEquals(listOf("2026-10-26T16:00:00Z", "2026-11-02T17:00:00Z"), times(e))
        assertEquals(3_600_000L, e.spans[0].end - e.spans[0].start)
    }

    @Test fun floatingTimeUsesDeviceZone() {
        val e = expand("America/New_York", """
            BEGIN:VEVENT
            UID:a
            SUMMARY:Pill
            DTSTART:20261201T080000
            RRULE:FREQ=DAILY;UNTIL=20261202T080000
            END:VEVENT""").single()
        assertEquals(listOf("2026-12-01T13:00:00Z", "2026-12-02T13:00:00Z"), times(e))
    }

    @Test fun declinedInvitationsAreHidden() {
        val e = expand("UTC", """
            BEGIN:VEVENT
            UID:a
            SUMMARY:No thanks
            DTSTART:20261201T080000Z
            ATTENDEE;PARTSTAT=DECLINED:mailto:ME@example.com
            END:VEVENT
            BEGIN:VEVENT
            UID:b
            SUMMARY:Yes
            DTSTART:20261201T080000Z
            ATTENDEE;PARTSTAT=DECLINED:mailto:other@example.com
            ATTENDEE;PARTSTAT=ACCEPTED:mailto:me@example.com
            END:VEVENT""")
        assertEquals(listOf("Yes"), e.map { it.title })
    }

    @Test fun oldAndUnboundedRulesFinish() {
        val e = expand("UTC", """
            BEGIN:VEVENT
            UID:a
            SUMMARY:Daily
            DTSTART:19900101T080000Z
            RRULE:FREQ=DAILY
            END:VEVENT""").single()
        assertEquals(31, e.spans.size)
    }

    @Test fun allDayRepeatIncludesItsLastDay() {
        for (zone in listOf("America/Chicago", "America/Los_Angeles", "UTC", "Pacific/Auckland"))
            for (until in listOf("20261206", "20261206T000000Z")) {
                val e = expand(zone, """
                    BEGIN:VEVENT
                    UID:a
                    SUMMARY:Trip
                    DTSTART;VALUE=DATE:20261203
                    RRULE:FREQ=DAILY;UNTIL=$until
                    END:VEVENT""").single()
                assertEquals("$zone $until", listOf("2026-12-03", "2026-12-04", "2026-12-05", "2026-12-06"), days(e))
            }
    }
}
