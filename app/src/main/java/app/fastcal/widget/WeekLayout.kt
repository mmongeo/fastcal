package app.fastcal.widget

import app.fastcal.data.Occurrence
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** An item in a lane, covering columns [col] until [col] + [span]. */
sealed interface Slot {
    val col: Int
    val span: Int

    data class Chip(
        override val col: Int, override val span: Int, val event: Occurrence,
        val startsHere: Boolean, val endsHere: Boolean,
    ) : Slot

    data class More(override val col: Int, val count: Int) : Slot { override val span get() = 1 }
}

object WeekLayout {
    fun firstDayOfGrid(month: YearMonth, weekStart: DayOfWeek): LocalDate =
        month.atDay(1).with(TemporalAdjusters.previousOrSame(weekStart))

    /** The weeks needed to show [month], as the first day of each. */
    fun weeks(month: YearMonth, weekStart: DayOfWeek): List<LocalDate> =
        generateSequence(firstDayOfGrid(month, weekStart)) { it.plusWeeks(1) }
            .takeWhile { it <= month.atEndOfMonth() }.toList()

    /**
     * Stacks a week's events into at most [maxLanes] lanes. [events] must be in [Occurrence.order].
     * Days with more events than fit get a "+N" in the last lane.
     */
    fun lanes(start: LocalDate, events: List<Occurrence>, maxLanes: Int): List<List<Slot>> {
        if (maxLanes <= 0) return emptyList()
        val end = start.plusDays(6)
        val lanes = mutableListOf<MutableList<Slot.Chip>>()
        for (e in events) {
            if (e.lastDay < start || e.firstDay > end) continue
            val from = ChronoUnit.DAYS.between(start, maxOf(e.firstDay, start)).toInt()
            val to = ChronoUnit.DAYS.between(start, minOf(e.lastDay, end)).toInt()
            val chip = Slot.Chip(from, to - from + 1, e, e.firstDay >= start, e.lastDay <= end)
            val lane = lanes.firstOrNull { l -> l.none { it.overlaps(chip) } }
                ?: mutableListOf<Slot.Chip>().also { lanes += it }
            lane += chip
        }
        if (lanes.size <= maxLanes) return lanes.map { l -> l.sortedBy { it.col } }

        val hidden = lanes.drop(maxLanes).flatten().toMutableList()
        val last = lanes[maxLanes - 1].toMutableList()
        // A "+N" takes the place of the last lane's event, which may push more days over the limit.
        do {
            val bumped = last.filter { c -> hidden.any { it.overlaps(c) } }
            last -= bumped.toSet()
            hidden += bumped
        } while (bumped.isNotEmpty())
        val more = (0..6).mapNotNull { day ->
            hidden.count { day in it.col until it.col + it.span }.takeIf { it > 0 }?.let { Slot.More(day, it) }
        }
        return lanes.take(maxLanes - 1).map { l -> l.sortedBy { it.col } } + listOf((last + more).sortedBy { it.col })
    }

    private fun Slot.overlaps(o: Slot) = col < o.col + o.span && o.col < col + span
}
