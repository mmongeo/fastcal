package app.fastcal

import android.app.Activity
import android.app.Instrumentation
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fastcal.data.Draft
import app.fastcal.data.Repo
import app.fastcal.ui.MainActivity
import app.fastcal.widget.MonthWidget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

/** End to end on a device, against the local server described in the README. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val inst: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = inst.targetContext

    @Test fun signInSyncAndUseWidget() {
        assumeFalse("needs -PcaldavUrl", "fastmail" in BuildConfig.CALDAV_URL)
        val repo = Repo.get(context)
        runBlocking {
            repo.signOut()
            repo.signIn("me", "s3cret-pw")
            assertTrue(repo.sync())
        }
        val state = repo.state.value
        assertEquals(null, state.error)
        assertEquals(listOf("Work"), state.calendars.map { it.name })
        val today = LocalDate.now()
        val mondays = repo.occurrences(today..today.plusDays(13))
        assertEquals(listOf("Standup", "Standup"), mondays.map { it.title })
        // The password must round-trip through the keystore but never be stored in the clear.
        assertFalse("s3cret-pw" in File(context.dataDir, "shared_prefs/secrets.xml").readText())

        // Add an event and read it back from the server.
        val start = today.plusDays(40).atTime(10, 0)
        val draft = Draft(UUID.randomUUID().toString(), state.calendars[0].url, "Added, here", "Room", "a\nb", false, start, start.plusHours(1))
        runBlocking { repo.create(draft); repo.create(draft) } // the second is a retry
        val added = repo.occurrences(start.toLocalDate()..start.toLocalDate()).single { it.event.uid == draft.uid }
        assertEquals("Added, here", added.title)
        assertEquals(start, added.start!!.toLocalDateTime())
        assertEquals(start.plusHours(1), added.end!!.toLocalDateTime())

        inst.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val manager = AppWidgetManager.getInstance(context)
        val host = AppWidgetHost(context, 7)
        val id = host.allocateAppWidgetId()
        assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, MonthWidget::class.java)))
        lateinit var view: AppWidgetHostView
        val d = context.resources.displayMetrics.density
        fun layout() {
            view.measure(View.MeasureSpec.makeMeasureSpec((360 * d).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((440 * d).toInt(), View.MeasureSpec.EXACTLY))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        }
        inst.runOnMainSync {
            view = host.createView(context, id, manager.getAppWidgetInfo(id))
            host.startListening()
            view.updateAppWidgetSize(android.os.Bundle(), listOf(SizeF(360f, 440f), SizeF(700f, 250f)))
            layout()
        }
        try {
            fun title(): String {
                var t = ""
                inst.runOnMainSync { t = view.findViewById<TextView>(R.id.title)?.text?.toString().orEmpty() }
                return t
            }
            fun click(v: Int) = inst.runOnMainSync { layout(); assertTrue(view.findViewById<View>(v).performClick()) }
            fun await(what: String, check: () -> Boolean) {
                val end = System.currentTimeMillis() + 90_000
                while (!check()) { assertTrue("timed out: $what; title=${title()}", System.currentTimeMillis() < end); Thread.sleep(250) }
            }
            fun awaitMonth(m: YearMonth) =
                await("$m") { title().startsWith(m.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())) }
            fun texts(v: View): List<String> = when (v) {
                is TextView -> if (v.isShown || v.visibility == View.VISIBLE) listOf(v.text.toString()) else emptyList()
                is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
                else -> emptyList()
            }
            val now = YearMonth.now()
            awaitMonth(now)
            await("events") { var t = emptyList<String>(); inst.runOnMainSync { t = texts(view) }; t.count { it == "Standup" } >= 4 }
            inst.runOnMainSync {
                layout()
                val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bmp))
                File(context.filesDir, "widget.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            click(R.id.next); awaitMonth(now.plusMonths(1))
            click(R.id.next); awaitMonth(now.plusMonths(2))
            click(R.id.prev); awaitMonth(now.plusMonths(1))
            click(R.id.title); awaitMonth(now)

            val monitor = inst.addMonitor(MainActivity::class.java.name, null, false)
            click(R.id.day) // first day cell
            val activity: Activity? = inst.waitForMonitorWithTimeout(monitor, 120_000)
            assertNotNull("tapping a day should open the app", activity)
            assertEquals("day", activity!!.intent.data?.host)

            click(R.id.add)
            await("+ should ask for a new event") { activity.intent.data?.host == "new" }
        } finally {
            inst.runOnMainSync { host.stopListening() }
            host.deleteAppWidgetId(id)
            inst.uiAutomation.dropShellPermissionIdentity()
        }
    }
}
