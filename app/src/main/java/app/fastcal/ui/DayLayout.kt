package app.fastcal.ui

import app.fastcal.data.Occurrence
import java.time.LocalDate

/** A timed event placed on one day: minutes from midnight, and its column among [columns] side by side. */
data class Block(val event: Occurrence, val start: Int, val end: Int, val column: Int, val columns: Int)

object DayLayout {
    private const val DAY = 24 * 60
    /** Shorter events are drawn this tall so their title fits. */
    private const val SHORTEST = 30

    /** Places the events that don't fill [day], putting overlapping ones next to each other. */
    fun place(events: List<Occurrence>, day: LocalDate): List<Block> {
        val spans = events.filter { !it.fills(day) }.map { e ->
            val start = if (e.firstDay < day) 0 else e.start!!.toLocalTime().toSecondOfDay() / 60
            val end = if (e.lastDay > day || e.end!!.toLocalDate() > day) DAY else e.end.toLocalTime().toSecondOfDay() / 60
            val from = start.coerceAtMost(DAY - SHORTEST)
            Block(e, from, end.coerceAtLeast(from + SHORTEST), 0, 1)
        }.sortedWith(compareBy({ it.start }, { -it.end }, { it.event.title }))

        val result = mutableListOf<Block>()
        var group = mutableListOf<Block>()
        var groupEnd = 0
        fun close() {
            val columns = (group.maxOfOrNull { it.column } ?: 0) + 1
            result += group.map { it.copy(columns = columns) }
            group = mutableListOf()
        }
        for (b in spans) {
            if (b.start >= groupEnd) { close(); groupEnd = 0 }
            val taken = group.filter { it.end > b.start }.map { it.column }.toSet()
            group += b.copy(column = generateSequence(0) { it + 1 }.first { it !in taken })
            groupEnd = maxOf(groupEnd, b.end)
        }
        close()
        return result
    }
}
