package app.fastcal.data

import java.time.LocalDate

object Birthday {
    /**
     * A yearly all-day event for [name]. [date]'s year counts as the birth year only if [yearKnown];
     * otherwise the event starts this year.
     */
    fun draft(
        uid: String, calendarUrl: String, name: String, notes: String, date: LocalDate, yearKnown: Boolean,
        reminders: List<Int>, today: LocalDate,
    ): Draft {
        val leapDay = date.monthValue == 2 && date.dayOfMonth == 29
        // February 29 only exists in the year that was picked.
        val first = if (yearKnown || leapDay) date else date.withYear(today.year)
        return Draft(
            uid, calendarUrl, title = "$name's birthday", location = "", notes = notes, allDay = true,
            start = first.atTime(9, 0), end = first.atTime(10, 0),
            // In other years, celebrate a leap day birthday on February 28.
            repeat = if (leapDay) Repeat(Repeat.Kind.CUSTOM, rule = "FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=-1")
            else Repeat(Repeat.Kind.YEARLY),
            reminders = reminders, birthday = true, birthYear = if (yearKnown) date.year else null,
        )
    }

    /** The first celebration on or after [today]. */
    fun next(date: LocalDate, today: LocalDate): LocalDate =
        date.withYear(today.year).let { if (it < today) date.withYear(today.year + 1) else it }
}
