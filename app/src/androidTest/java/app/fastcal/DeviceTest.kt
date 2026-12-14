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
import app.fastcal.data.Repeat
import app.fastcal.data.Repo
import app.fastcal.data.Scope
import app.fastcal.reminders.Reminders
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
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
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

        // Change one occurrence of a repeating event, then delete the rest, then everything.
        val series = draft.copy(uid = UUID.randomUUID().toString(), title = "Series", repeat = Repeat(Repeat.Kind.DAILY, start.toLocalDate().plusDays(4)))
        fun shown() = repo.occurrences(start.toLocalDate()..start.toLocalDate().plusDays(9)).filter { it.event.uid == series.uid }
        fun titles() = shown().map { "${it.firstDay.toEpochDay() - start.toLocalDate().toEpochDay()} ${it.title} ${it.start!!.hour}" }
        runBlocking {
            repo.create(series)
            assertEquals(listOf("0 Series 10", "1 Series 10", "2 Series 10", "3 Series 10", "4 Series 10"), titles())
            val edit = repo.open(shown()[1], Scope.THIS)
            repo.save(edit, edit.draft.copy(title = "Changed", start = edit.draft.start.plusHours(2), end = edit.draft.end.plusHours(2)))
            assertEquals(listOf("0 Series 10", "1 Changed 12", "2 Series 10", "3 Series 10", "4 Series 10"), titles())
            repo.delete(shown()[3], Scope.FOLLOWING)
            assertEquals(listOf("0 Series 10", "1 Changed 12", "2 Series 10"), titles())
            repo.delete(shown()[0], Scope.THIS)
            assertEquals(listOf("1 Changed 12", "2 Series 10"), titles())
            repo.delete(shown()[0], Scope.ALL)
            assertEquals(emptyList<String>(), titles())
            repo.delete(added, Scope.ALL)
        }

        // A reminder really goes off.
        Reminders.setEnabled(context, true)
        val soon = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(4)
        val alert = draft.copy(uid = UUID.randomUUID().toString(), title = "Alert", start = soon, end = soon.plusMinutes(30), reminders = listOf(2))
        runBlocking { repo.create(alert) }
        val notifications = context.getSystemService(android.app.NotificationManager::class.java)
        val giveUp = System.currentTimeMillis() + 300_000
        while (notifications.activeNotifications.none { it.notification.extras.getString("android.title") == "Alert" }) {
            assertTrue("no reminder appeared", System.currentTimeMillis() < giveUp)
            Thread.sleep(1000)
        }
        assertTrue("too early", LocalDateTime.now() >= soon.minusMinutes(2))
        Reminders.setEnabled(context, false)
        runBlocking { repo.delete(repo.occurrences(soon.toLocalDate()..soon.toLocalDate()).single { it.event.uid == alert.uid }, Scope.ALL) }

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

    /** Offers the installed app to itself as an update and waits for Android's installer to take it. */
    @Test fun updateOpensTheInstaller() {
        val file = File(context.cacheDir, "updates").apply { mkdirs() }.let { File(it, "FastCal-test.apk") }
        File(context.packageCodePath).copyTo(file, overwrite = true)
        app.fastcal.update.Updater(context).install(context, file)
        val end = System.currentTimeMillis() + 180_000
        while (inst.uiAutomation?.rootInActiveWindow?.packageName?.contains("packageinstaller") != true) {
            assertTrue("installer didn't open", System.currentTimeMillis() < end)
            Thread.sleep(1000)
        }
        fun texts(n: android.view.accessibility.AccessibilityNodeInfo?): List<String> =
            if (n == null) emptyList() else listOfNotNull(n.text?.toString()) + (0 until n.childCount).flatMap { texts(n.getChild(it)) }
        Thread.sleep(20_000)
        android.util.Log.i("FastCal", "INSTALLER SAYS " + texts(inst.uiAutomation?.rootInActiveWindow))
        inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
    }

    /** Needs Fastmail's app, or a stand-in for it, on the device. */
    @Test fun widgetTapOpensFastmail() {
        org.junit.Assume.assumeTrue(app.fastcal.ui.Fastmail.installed(context))
        context.startActivity(android.content.Intent(context, app.fastcal.ui.OpenActivity::class.java)
            .setData(android.net.Uri.parse("fastcal://day/2026-12-24")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val end = System.currentTimeMillis() + 180_000
        while (inst.uiAutomation?.rootInActiveWindow?.packageName != "com.fastmail.app") {
            assertTrue("Fastmail didn't open", System.currentTimeMillis() < end)
            Thread.sleep(1000)
        }
    }
}
