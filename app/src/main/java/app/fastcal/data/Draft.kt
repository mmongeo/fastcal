package app.fastcal.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** An event as shown in the form. [end] is inclusive for all-day events, which ignore the times. */
data class Draft(
    /** For a new event, fixed when the form opens, so saving again after a lost reply can't create a duplicate. */
    val uid: String,
    val calendarUrl: String,
    val title: String,
    val location: String,
    val notes: String,
    val allDay: Boolean,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val repeat: Repeat = Repeat(),
    /** Minutes before the start; for all-day events, before midnight at the start of the first day. */
    val reminders: List<Int> = emptyList(),
    /** Only used when creating. */
    val birthday: Boolean = false,
    val birthYear: Int? = null,
)

/** How an event repeats. Rules the form can't express are [Kind.CUSTOM] and kept as they are in [rule]. */
data class Repeat(val kind: Kind = Kind.NONE, val until: LocalDate? = null, val rule: String? = null) {
    enum class Kind { NONE, DAILY, WEEKDAYS, WEEKLY, MONTHLY, YEARLY, CUSTOM }

    fun toRule(allDay: Boolean, zone: ZoneId): String? {
        val end = until?.let { ";UNTIL=" + untilValue(it, allDay, zone) }.orEmpty()
        return when (kind) {
            Kind.NONE -> null
            Kind.DAILY -> "FREQ=DAILY$end"
            Kind.WEEKDAYS -> "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR$end"
            Kind.WEEKLY -> "FREQ=WEEKLY$end"
            Kind.MONTHLY -> "FREQ=MONTHLY$end"
            Kind.YEARLY -> "FREQ=YEARLY$end"
            Kind.CUSTOM -> {
                // UNTIL has to be a date or a time to match the event.
                val parts = parts(rule!!)
                val date = parts["UNTIL"]?.let { parseUntil(it, zone) }
                (if (date == null) parts else parts + ("UNTIL" to untilValue(date, allDay, zone)))
                    .entries.joinToString(";") { "${it.key}=${it.value}" }
            }
        }
    }

    companion object {
        fun parts(rule: String): Map<String, String> =
            rule.split(';').filter { '=' in it }.associate { it.substringBefore('=').uppercase() to it.substringAfter('=').uppercase() }

        /** [start] is the first occurrence; "every Monday" is plain weekly if the event starts on a Monday. */
        fun parse(rule: String?, start: LocalDate, zone: ZoneId): Repeat {
            if (rule == null) return Repeat()
            val p = parts(rule) - "WKST"
            val until = p["UNTIL"]?.let { parseUntil(it, zone) }
            val rest = (p - "UNTIL" - "FREQ").filterNot { it.key == "INTERVAL" && it.value == "1" }
            val kind = when (p["FREQ"]) {
                "DAILY" -> if (rest.isEmpty()) Kind.DAILY else null
                "WEEKLY" -> when {
                    rest.isEmpty() || rest == mapOf("BYDAY" to start.dayOfWeek.ics()) -> Kind.WEEKLY
                    rest.keys == setOf("BYDAY") && rest["BYDAY"]!!.split(',').toSet() == setOf("MO", "TU", "WE", "TH", "FR") -> Kind.WEEKDAYS
                    else -> null
                }
                "MONTHLY" -> if (rest.isEmpty() || rest == mapOf("BYMONTHDAY" to "${start.dayOfMonth}")) Kind.MONTHLY else null
                "YEARLY" -> if (rest.isEmpty() ||
                    rest == mapOf("BYMONTH" to "${start.monthValue}", "BYMONTHDAY" to "${start.dayOfMonth}") ||
                    rest == mapOf("BYMONTH" to "${start.monthValue}")
                ) Kind.YEARLY else null
                else -> null
            }
            return if (kind == null) Repeat(Kind.CUSTOM, rule = rule) else Repeat(kind, until)
        }

        private fun untilValue(day: LocalDate, allDay: Boolean, zone: ZoneId): String =
            if (allDay) day.format(Ics.DATE) else Ics.utc(day.plusDays(1).atStartOfDay(zone).toInstant().minusSeconds(1))

        private fun parseUntil(value: String, zone: ZoneId): LocalDate? = try {
            when {
                value.length == 8 -> LocalDate.parse(value, Ics.DATE)
                value.endsWith("Z") -> LocalDateTime.parse(value.dropLast(1), Ics.LOCAL).atZone(java.time.ZoneOffset.UTC)
                    .withZoneSameInstant(zone).toLocalDate()
                else -> LocalDateTime.parse(value, Ics.LOCAL).toLocalDate()
            }
        } catch (_: java.time.format.DateTimeParseException) {
            null
        }

        private fun DayOfWeek.ics() = name.take(2)
    }
}
