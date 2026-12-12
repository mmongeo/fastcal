package app.fastcal

import app.fastcal.data.Cal
import app.fastcal.data.Event
import app.fastcal.data.Occurrence
import app.fastcal.data.Span
import app.fastcal.widget.Slot
import app.fastcal.widget.WeekLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

class WeekLayoutTest {
    private val week = LocalDate.parse("2026-12-07")
    private fun ev(name: String, from: Long, to: Long = from) = Occurrence.of(
        Event(name, name, allDay = true, spans = emptyList()),
        Span(week.toEpochDay() + from, week.toEpochDay() + to + 1), Cal("u", "c", 0), ZoneId.of("UTC"),
    )
    private fun show(max: Int, vararg e: Occurrence) =
        WeekLayout.lanes(week, e.sortedWith(Occurrence.order), max).map { lane ->
            lane.joinToString(" ") {
                when (it) {
                    is Slot.Chip -> "${it.event.title}@${it.col}x${it.span}"
                    is Slot.More -> "+${it.count}@${it.col}"
                }
            }
        }

    @Test fun packsIntoFreeLanes() =
        assertEquals(listOf("a@0x3 c@3x1", "b@1x1"), show(3, ev("a", 0, 2), ev("b", 1), ev("c", 3)))

    @Test fun clipsToTheWeek() =
        assertEquals(listOf("a@0x2 b@5x2"), show(3, ev("a", -3, 1), ev("b", 5, 12)))

    @Test fun overflowReplacesLastLane() =
        assertEquals(listOf("a@0x1 d@1x1", "+2@0"), show(2, ev("a", 0), ev("b", 0), ev("c", 0), ev("d", 1)))

    @Test fun bumpedMultiDayEventCountsOnEveryDay() =
        assertEquals(listOf("a@0x4", "+2@0 +1@1 +1@2"), show(2, ev("a", 0, 3), ev("b", 0, 2), ev("c", 0)))

    @Test fun noRoom() = assertEquals(emptyList<String>(), show(0, ev("a", 0)))

    @Test fun weeksCoverMonth() {
        assertEquals(5, WeekLayout.weeks(YearMonth.parse("2026-12"), DayOfWeek.MONDAY).size)
        assertEquals(4, WeekLayout.weeks(YearMonth.parse("2027-02"), DayOfWeek.MONDAY).size)
        assertEquals(6, WeekLayout.weeks(YearMonth.parse("2026-08"), DayOfWeek.MONDAY).size)
    }

    @Test fun eventEndingAtMidnightStaysOnItsDay() {
        val s = week.atTime(22, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val o = Occurrence.of(Event("x", "x", allDay = false, spans = emptyList()), Span(s, s + 7_200_000), Cal("u", "c", 0), ZoneId.of("UTC"))
        assertEquals(week, o.lastDay)
    }
}
