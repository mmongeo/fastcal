package app.fastcal.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import app.fastcal.R
import app.fastcal.data.Occurrence
import app.fastcal.data.Repo
import app.fastcal.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** A reminder that goes off at [at]. */
data class Due(val at: Instant, val event: Occurrence)

/** Optional notifications for event reminders. One alarm is kept, for whichever reminder comes next. */
object Reminders {
    private const val CHANNEL = "reminders"
    private const val LOOKAHEAD_DAYS = 35L // reminders can be set up to four weeks before

    /** Null until the user has decided. */
    fun enabled(context: Context): Boolean? =
        prefs(context).run { if (contains("enabled")) getBoolean("enabled", false) else null }

    fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Reads the calendar; call from a background thread. */
    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("enabled", on).putLong("checked", System.currentTimeMillis()).apply()
        schedule(context)
    }

    /** Reminders in ([after], [until]], soonest first. */
    fun due(events: List<Occurrence>, after: Instant, until: Instant, zone: ZoneId): List<Due> =
        events.flatMap { e ->
            val start = e.start?.toInstant() ?: e.firstDay.atStartOfDay(zone).toInstant()
            e.event.reminders.map { Due(start.minusSeconds(it * 60L), e) }
        }.filter { it.at > after && it.at <= until }.sortedBy { it.at }

    /** Shows reminders that have come due and sets the alarm for the next one. */
    @Synchronized
    fun schedule(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val alarm = PendingIntent.getBroadcast(
            context, 0, Intent(context, ReminderReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (enabled(context) != true) return alarms.cancel(alarm)
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = LocalDate.now(zone)
        val checked = Instant.ofEpochMilli(prefs(context).getLong("checked", now.toEpochMilli())).coerceAtMost(now)
        val events = Repo.get(context).occurrences(today.minusDays(1)..today.plusDays(LOOKAHEAD_DAYS))
        due(events, checked, now, zone).filter { !over(it, now, zone) }.forEach { show(context, it) }
        prefs(context).edit().putLong("checked", now.toEpochMilli()).apply()

        val next = due(events, now, now.plusSeconds(LOOKAHEAD_DAYS * 86_400), zone).firstOrNull()?.at?.toEpochMilli()
            ?: return alarms.cancel(alarm)
        if (Build.VERSION.SDK_INT >= 33 || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm)
        }
    }

    /** True for events that ended while the phone was off. */
    private fun over(due: Due, now: Instant, zone: ZoneId): Boolean {
        val end = due.event.end?.toInstant() ?: due.event.lastDay.plusDays(1).atStartOfDay(zone).toInstant()
        return end < now && due.at < now.minusSeconds(3600)
    }

    private fun show(context: Context, due: Due) {
        if (!allowed(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.reminders), NotificationManager.IMPORTANCE_HIGH),
        )
        val e = due.event
        val locale = context.resources.configuration.locales[0]
        val date = e.firstDay.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        val pattern = DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "Hm" else "hm")
        val time = DateTimeFormatter.ofPattern(pattern, locale)
        val text = listOfNotNull(
            if (e.firstDay == LocalDate.now()) null else date,
            e.start?.let { s -> s.format(time) + e.end?.let { " – " + it.format(time) }.orEmpty() } ?: context.getString(R.string.all_day),
            e.event.location?.lines()?.first(),
        ).joinToString(" · ")
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse("fastcal://day/${e.firstDay}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // One notification per occurrence: a later reminder for the same event replaces the earlier one.
        manager.notify(
            "${e.event.uid}/${e.key}", 0,
            Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_today)
                .setContentTitle(e.title.ifEmpty { context.getString(R.string.no_title) }).setContentText(text)
                .setCategory(Notification.CATEGORY_EVENT).setColor(e.color).setContentIntent(open).setAutoCancel(true).build(),
        )
    }

    private fun prefs(context: Context) = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
}

/** Wakes at reminder times, and puts the alarm back after a restart, update or clock change. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Reminders.schedule(context)
            } finally {
                pending?.finish()
            }
        }
    }
}
