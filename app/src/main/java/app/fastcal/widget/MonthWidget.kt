package app.fastcal.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import androidx.core.content.edit
import androidx.core.os.BundleCompat
import app.fastcal.data.Repo
import app.fastcal.data.SyncWorker
import app.fastcal.data.Window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class MonthWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_STEP -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
                val delta = intent.getLongExtra(EXTRA_DELTA, 0)
                val today = LocalDate.now()
                val target = if (delta == 0L) YearMonth.from(today)
                else shownMonth(context, id, today).plusMonths(delta).coerceIn(Window.months(today))
                prefs(context).edit { putString("$id", target.toString()) }
                render(context, intArrayOf(id))
            }
            ACTION_NEW_DAY, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                prefs(context).edit { clear() } // back to the current month
                render(context, ids(context))
            }
            Intent.ACTION_LOCALE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED -> render(context, ids(context))
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // Periodic work only: enqueueing one-off work here can make WorkManager trigger endless updates.
        SyncWorker.schedule(context)
        render(context, ids)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        render(context, intArrayOf(id))

    override fun onDeleted(context: Context, ids: IntArray) =
        prefs(context).edit { ids.forEach { remove("$it") } }

    private fun render(context: Context, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                update(context, ids)
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        const val ACTION_STEP = "app.fastcal.STEP"
        const val ACTION_NEW_DAY = "app.fastcal.NEW_DAY"
        const val EXTRA_DELTA = "delta"
        private val DEFAULT_SIZE = SizeF(320f, 400f)

        /** Redraws every widget from the cached data. */
        fun refreshAll(context: Context) = update(context, ids(context))

        @Synchronized
        private fun update(context: Context, ids: IntArray) {
            if (ids.isEmpty()) return
            val manager = AppWidgetManager.getInstance(context)
            val today = LocalDate.now()
            val renderer = MonthRenderer(context, Repo.get(context))
            for (id in ids) {
                try {
                    val sizes = sizes(manager.getAppWidgetOptions(id))
                    manager.updateAppWidget(id, renderer.render(id, shownMonth(context, id, today), today, sizes))
                } catch (e: RuntimeException) {
                    Log.e("FastCal", "Couldn't draw widget $id", e)
                }
            }
            scheduleNewDay(context, today)
        }

        private fun sizes(options: Bundle): List<SizeF> {
            BundleCompat.getParcelableArrayList(options, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
                ?.filter { it.width > 0 && it.height > 0 }?.distinct()?.take(4)?.ifEmpty { null }?.let { return it }
            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            return listOf(if (minW > 0 && maxH > 0) SizeF(minW.toFloat(), maxH.toFloat()) else DEFAULT_SIZE)
        }

        /** Inexact and non-waking: the highlight only has to be right once the screen is on. */
        private fun scheduleNewDay(context: Context, today: LocalDate) {
            val midnight = today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val intent = PendingIntent.getBroadcast(
                context, 0, Intent(context, MonthWidget::class.java).setAction(ACTION_NEW_DAY),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            context.getSystemService(AlarmManager::class.java)
                .setWindow(AlarmManager.RTC, midnight + 1000, 10 * 60_000L, intent)
        }

        fun stepIntent(context: Context, id: Int, delta: Long): PendingIntent = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, MonthWidget::class.java).setAction(ACTION_STEP)
                .setData(Uri.parse("fastcal://widget/$id/step/$delta"))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra(EXTRA_DELTA, delta),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun shownMonth(context: Context, id: Int, today: LocalDate): YearMonth =
            prefs(context).getString("$id", null)?.let(YearMonth::parse) ?: YearMonth.from(today)

        private fun ids(context: Context): IntArray =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, MonthWidget::class.java))

        private fun prefs(context: Context) = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)
    }
}
