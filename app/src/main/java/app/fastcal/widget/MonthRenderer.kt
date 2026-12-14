package app.fastcal.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import app.fastcal.R
import app.fastcal.data.Occurrence
import app.fastcal.data.Repo
import app.fastcal.data.State
import app.fastcal.data.Window
import app.fastcal.ui.MainActivity
import app.fastcal.ui.OpenActivity
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

class MonthRenderer(private val context: Context, private val repo: Repo) {
    private val pkg = context.packageName
    private val locale: Locale = context.resources.configuration.locales[0]
    private val weekStart = WeekFields.of(locale).firstDayOfWeek
    private val fontScale = context.resources.configuration.fontScale

    private val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

    fun render(id: Int, month: YearMonth, today: LocalDate, sizes: List<SizeF>): RemoteViews {
        val weeks = WeekLayout.weeks(month, weekStart)
        val events = repo.occurrences(weeks.first()..weeks.last().plusDays(6))
        val state = repo.state.value
        // Sizes that fit the same number of events share one layout.
        val byLanes = HashMap<Int, RemoteViews>()
        val views = sizes.associateWith { size ->
            val lanes = laneCount(size.height, weeks.size)
            byLanes.getOrPut(lanes) { build(id, month, today, weeks, events, state, lanes) }
        }
        return if (views.size == 1) views.values.first() else RemoteViews(views)
    }

    private fun laneCount(height: Float, weeks: Int): Int {
        val week = (height - CHROME_DP - WEEKDAYS_DP * fontScale) / weeks
        return ((week - DAY_DP * fontScale) / (LANE_DP * fontScale)).toInt().coerceIn(0, MAX_LANES)
    }

    private fun build(
        id: Int, month: YearMonth, today: LocalDate, weeks: List<LocalDate>,
        events: List<Occurrence>, state: State, lanes: Int,
    ) = RemoteViews(pkg, R.layout.widget_month).apply {
        val thisYear = month.year == today.year
        setTextViewText(R.id.title, month.format(DateTimeFormatter.ofPattern(if (thisYear) "LLLL" else "LLLL yyyy", locale))
            .replaceFirstChar { it.titlecase(locale) })
        // On another month the title leads back to today; otherwise it opens the app.
        val current = month == YearMonth.from(today)
        setOnClickPendingIntent(R.id.title, if (current) openDay(today, "month") else MonthWidget.stepIntent(context, id, 0))
        val add = if (current) today else month.atDay(1)
        setViewVisibility(R.id.add, if (state.email == null) View.GONE else View.VISIBLE)
        setOnClickPendingIntent(R.id.add, openDay(add, "new"))
        val range = Window.months(today)
        step(id, R.id.prev, -1, month > range.start)
        step(id, R.id.next, 1, month < range.endInclusive)

        val stale = state.lastSync < System.currentTimeMillis() - STALE_MS
        val showWarning = state.email != null && (state.authFailed || (state.error != null && stale))
        setViewVisibility(R.id.warning, if (showWarning) View.VISIBLE else View.GONE)
        setOnClickPendingIntent(R.id.warning, openApp())
        setViewVisibility(R.id.setup, if (state.email == null) View.VISIBLE else View.GONE)
        setOnClickPendingIntent(R.id.setup, openApp())

        removeAllViews(R.id.weekdays)
        for (i in 0L..6L) {
            val day = weekStart.plus(i)
            addView(R.id.weekdays, RemoteViews(pkg, R.layout.widget_weekday).apply {
                setTextViewText(R.id.weekday, day.getDisplayName(TextStyle.NARROW_STANDALONE, locale))
                setContentDescription(R.id.weekday, day.getDisplayName(TextStyle.FULL_STANDALONE, locale))
            })
        }
        removeAllViews(R.id.weeks)
        weeks.forEach { addView(R.id.weeks, week(it, month, today, events, lanes)) }
    }

    private fun RemoteViews.step(id: Int, view: Int, delta: Long, enabled: Boolean) {
        setViewVisibility(view, if (enabled) View.VISIBLE else View.INVISIBLE)
        setOnClickPendingIntent(view, MonthWidget.stepIntent(context, id, delta))
    }

    private fun week(start: LocalDate, month: YearMonth, today: LocalDate, events: List<Occurrence>, maxLanes: Int) =
        RemoteViews(pkg, R.layout.widget_week).apply {
            for (i in 0L..6L) {
                val day = start.plusDays(i)
                val layout = when {
                    day == today -> R.layout.widget_day_today
                    YearMonth.from(day) != month -> R.layout.widget_day_other
                    else -> R.layout.widget_day
                }
                addView(R.id.days, RemoteViews(pkg, layout).apply {
                    setTextViewText(R.id.day_number, "%d".format(locale, day.dayOfMonth))
                    setContentDescription(R.id.day, describe(day, events))
                    setOnClickPendingIntent(R.id.day, openDay(day))
                })
            }
            if (maxLanes == 0) addView(R.id.lanes, dots(start, events))
            WeekLayout.lanes(start, events, maxLanes).forEach { addView(R.id.lanes, lane(it)) }
        }

    /** Stands in for the chips on widgets too short to show any. */
    private fun dots(start: LocalDate, events: List<Occurrence>) = RemoteViews(pkg, R.layout.widget_lane).apply {
        for (i in 0L..6L) {
            val day = start.plusDays(i)
            val color = events.firstOrNull { day in it.firstDay..it.lastDay }?.color
            addView(R.id.lane, if (color == null) RemoteViews(pkg, GAPS[0]) else RemoteViews(pkg, R.layout.widget_dot).apply {
                setColorInt(R.id.dot, "setColorFilter", color, EventColors.night(color))
            })
        }
    }

    private fun lane(slots: List<Slot>) = RemoteViews(pkg, R.layout.widget_lane).apply {
        var col = 0
        for (slot in slots) {
            if (slot.col > col) addView(R.id.lane, RemoteViews(pkg, GAPS[slot.col - col - 1]))
            addView(R.id.lane, when (slot) {
                is Slot.Chip -> chip(slot)
                is Slot.More -> RemoteViews(pkg, R.layout.widget_more).apply {
                    setTextViewText(R.id.more, "+%d".format(locale, slot.count))
                }
            })
            col = slot.col + slot.span
        }
        if (col < 7) addView(R.id.lane, RemoteViews(pkg, GAPS[7 - col - 1]))
    }

    private fun chip(slot: Slot.Chip) = RemoteViews(pkg, CHIPS[slot.span - 1]).apply {
        val day = slot.event.color
        val night = EventColors.night(day)
        setTextViewText(R.id.chip, slot.event.title.ifEmpty { context.getString(R.string.no_title) }.take(60))
        setInt(R.id.chip, "setBackgroundResource", when {
            slot.startsHere && slot.endsHere -> R.drawable.chip
            slot.startsHere != rtl && slot.endsHere == rtl -> R.drawable.chip_start
            slot.startsHere || slot.endsHere -> R.drawable.chip_end
            else -> R.drawable.chip_middle
        })
        setColorStateList(R.id.chip, "setBackgroundTintList", ColorStateList.valueOf(day), ColorStateList.valueOf(night))
        setColorInt(R.id.chip, "setTextColor", EventColors.textOn(day), EventColors.textOn(night))
    }

    private fun describe(day: LocalDate, events: List<Occurrence>): String {
        val titles = events.filter { day in it.firstDay..it.lastDay }.map { it.title }
        return (listOf(day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale))) + titles.take(5))
            .joinToString(", ")
    }

    private fun openDay(day: LocalDate, action: String = "day"): PendingIntent = PendingIntent.getActivity(
        context, 0,
        // Adding is always done here; looking at a day may be done in Fastmail.
        Intent(context, if (action == "new") MainActivity::class.java else OpenActivity::class.java).setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse("fastcal://$action/$day"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Our own app, for problems only it can fix. */
    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
    )

    private companion object {
        // Heights in dp matching the widget layouts.
        const val CHROME_DP = 64f
        const val WEEKDAYS_DP = 16f
        const val DAY_DP = 22f
        const val LANE_DP = 15f
        const val MAX_LANES = 8
        const val STALE_MS = 6 * 3_600_000L
        val CHIPS = intArrayOf(
            R.layout.widget_chip_1, R.layout.widget_chip_2, R.layout.widget_chip_3, R.layout.widget_chip_4,
            R.layout.widget_chip_5, R.layout.widget_chip_6, R.layout.widget_chip_7,
        )
        val GAPS = intArrayOf(
            R.layout.widget_gap_1, R.layout.widget_gap_2, R.layout.widget_gap_3, R.layout.widget_gap_4,
            R.layout.widget_gap_5, R.layout.widget_gap_6, R.layout.widget_gap_7,
        )
    }
}
