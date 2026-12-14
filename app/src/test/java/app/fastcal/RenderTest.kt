package app.fastcal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Parcel
import android.util.SizeF
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import app.fastcal.data.Cal
import app.fastcal.data.IcsExpander
import app.fastcal.data.Repo
import app.fastcal.data.State
import app.fastcal.data.Window
import app.fastcal.ui.AppTheme
import app.fastcal.ui.CalendarScreen
import app.fastcal.ui.SetupScreen
import app.fastcal.widget.MonthRenderer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

/** Draws the real RemoteViews and screens with sample data; images land in build/shots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h891dp-420dpi")
class RenderTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val today = LocalDate.parse("2026-12-12")
    private lateinit var repo: Repo

    @Before fun seed() {
        forgetFileProvider()
        // No update checks over the network from tests.
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().putLong("checked", System.currentTimeMillis()).commit()
        Repo::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        File(context.filesDir, "cache").mkdirs()
        val cals = listOf(
            Cal("https://x/1", "Personal", 0xFF039BE5.toInt()), Cal("https://x/2", "Work", 0xFF7986CB.toInt()),
            Cal("https://x/3", "Family", 0xFFF6BF26.toInt()), Cal("https://x/4", "Holidays", 0xFF0B8043.toInt()),
        )
        fun day(t: String, a: String, b: String) = "BEGIN:VEVENT\r\nUID:$t\r\nSUMMARY:$t\r\nDTSTART;VALUE=DATE:$a\r\nDTEND;VALUE=DATE:$b\r\nEND:VEVENT\r\n"
        fun at(t: String, s: String, rule: String = "") = "BEGIN:VEVENT\r\nUID:$t\r\nSUMMARY:$t\r\nLOCATION:Room 4\r\nDTSTART:$s\r\nDURATION:PT1H\r\n${rule}END:VEVENT\r\n"
        val ics = listOf(
            at("Dentist", "20261203T090000") + at("Gym", "20261201T180000", "RRULE:FREQ=WEEKLY;BYDAY=TU,TH\r\n") + at("Dinner with Sam", "20261212T193000"),
            at("Standup", "20261130T093000", "RRULE:FREQ=WEEKLY;BYDAY=MO,WE,FR\r\n") + day("Offsite", "20261209", "20261212") + at("1:1", "20261210T140000") + at("Planning", "20261210T150000") + at("Review", "20261210T160000") + at("Demo", "20261210T170000"),
            day("Trip to the mountains", "20261218", "20261223") + at("School play", "20261215T170000"),
            day("Christmas Day", "20261225", "20261226") + day("New Year's Day", "20270101", "20270102"),
        )
        val expander = IcsExpander(Window.days(today), "me@example.com")
        repo = Repo.get(context)
        cals.zip(ics) { c, i ->
            repo.eventsFile(c.url).writeText(Json.encodeToString(expander.expand("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n${i}END:VCALENDAR\r\n")))
        }
        File(context.filesDir, "cache/state.json").writeText(
            Json.encodeToString(State("me@example.com", cals, System.currentTimeMillis())))
        Repo::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        repo = Repo.get(context)
    }

    private fun widget(name: String, w: Int, h: Int, month: String = "2026-12") {
        val views = MonthRenderer(context, repo).render(1, YearMonth.parse(month), today, listOf(SizeF(w.toFloat(), h.toFloat())))
        val bytes = Parcel.obtain().run { views.writeToParcel(this, 0); dataSize().also { recycle() } }
        println("$name parcel: $bytes bytes")
        assertTrue("too big for a binder transaction: $bytes", bytes < 400_000)
        val d = context.resources.displayMetrics.density
        val parent = FrameLayout(context)
        parent.layoutDirection = context.resources.configuration.layoutDirection
        val view = views.apply(context, parent)
        view.layoutDirection = parent.layoutDirection
        view.measure(exactly(w * d), exactly(h * d))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        save(view, name)
    }
    private fun exactly(px: Float) = View.MeasureSpec.makeMeasureSpec(px.toInt(), View.MeasureSpec.EXACTLY)
    private fun save(view: View, name: String) {
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File("build/shots").mkdirs()
        File("build/shots/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun widgetLight() = widget("widget-light", 380, 460)
    @Test @Config(qualifiers = "+night") fun widgetDark() = widget("widget-dark", 380, 460)
    @Test fun widgetSmall() = widget("widget-small", 250, 250)
    @Test fun widgetSixWeeks() = widget("widget-six-weeks", 380, 460, "2026-08")
    @Test @Config(fontScale = 1.5f) fun widgetLargeText() = widget("widget-large-text", 380, 460)
    @Test @Config(qualifiers = "+ar-ldrtl") fun widgetRtl() = widget("widget-rtl", 380, 460)

    @Test fun signedOutWidget() {
        File(context.filesDir, "cache/state.json").delete()
        Repo::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        repo = Repo.get(context)
        widget("widget-signed-out", 380, 460)
    }

    @Test fun calendarScreen() {
        compose.setContent { AppTheme { CalendarScreen(repo, repo.state.value, app.fastcal.ui.Request(today), {}) } }
        compose.waitUntil(5000) { runCatching { compose.onNodeWithText("Dinner with Sam").assertExists() }.isSuccess }
        compose.waitForIdle()
        save(compose.activity.window.decorView, "app-day")
        compose.onNodeWithText("Dinner with Sam").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Personal").assertExists()
    }

    @Test fun setupScreen() {
        compose.setContent { AppTheme { SetupScreen(repo) } }
        compose.waitForIdle()
        save(compose.activity.window.decorView, "app-setup")
    }

    @Test fun addEvent() {
        var saved: app.fastcal.data.Draft? = null
        var closed: LocalDate? = null
        var fail = true
        compose.setContent { AppTheme { app.fastcal.ui.EventEditor(repo.state.value, app.fastcal.ui.newDraft(today.plusDays(2).atTime(9, 0)), null, onSave = {
            if (fail) throw java.io.IOException("offline")
            saved = it
        }) { closed = it } } }
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Title").performTextInput("Haircut")
        compose.waitForIdle()
        save(compose.activity.window.decorView, "app-new-event")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Not saved. offline").assertExists() // and the form is still there
        fail = false
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals("Haircut", saved!!.title)
        org.junit.Assert.assertEquals("2026-12-14T09:00", saved!!.start.toString())
        org.junit.Assert.assertEquals("https://x/1", saved!!.calendarUrl)
        org.junit.Assert.assertEquals(today.plusDays(2), closed)
    }

    @Test fun widgetPlusOpensTheForm() {
        compose.setContent { AppTheme { CalendarScreen(repo, repo.state.value, app.fastcal.ui.Request(today.plusDays(30), create = true), {}) } }
        compose.onNodeWithText("New event").assertExists()
        compose.onAllNodesWithText("Jan 11, 2027")[0].assertExists()
        compose.onNodeWithContentDescription("Cancel").performClick()
        compose.onNodeWithText("January 2027").assertExists()
        compose.onNodeWithText("Monday, January 11, 2027").assertExists()
        compose.onNodeWithContentDescription("Add event or birthday").performClick()
        compose.onNodeWithText("Birthday").performClick()
        compose.onNodeWithText("New birthday").assertExists()
        compose.onNodeWithText("January 11").assertExists()
    }

    @Test fun fullMonthThenBusyDay() {
        compose.setContent { AppTheme { CalendarScreen(repo, repo.state.value, null, {}) } }
        compose.waitForIdle()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Offsite").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        save(compose.activity.window.decorView, "app-month")
        compose.onNodeWithContentDescription("December 10, 2026", substring = true).performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Planning").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        save(compose.activity.window.decorView, "app-busy-day")
        compose.onNodeWithText("Planning").performClick()
        compose.onNodeWithText("Organized", substring = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "+night") fun darkMonth() {
        compose.setContent { AppTheme { CalendarScreen(repo, repo.state.value, null, {}) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Offsite").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        save(compose.activity.window.decorView, "app-month-dark")
    }

    @Test fun editSeriesForm() {
        val draft = app.fastcal.ui.newDraft(today.atTime(9, 0)).copy(
            uid = "x", title = "Class", repeat = app.fastcal.data.Repeat(app.fastcal.data.Repeat.Kind.WEEKLY, today.plusDays(60)), reminders = listOf(10, 1440))
        val edit = Repo.Edit(app.fastcal.data.Resource("h", ""), 0, app.fastcal.data.Scope.ALL, draft, ofSeries = true, hasGuests = true)
        var saved: app.fastcal.data.Draft? = null
        compose.setContent { AppTheme { app.fastcal.ui.EventEditor(repo.state.value, draft, edit, onSave = { saved = it }) {} } }
        compose.waitForIdle()
        save(compose.activity.window.decorView, "app-edit")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(draft, saved) // nothing changes by itself
    }

    @Test fun addBirthday() {
        val day = LocalDate.now().plusDays(3)
        var saved: app.fastcal.data.Draft? = null
        app.fastcal.reminders.Reminders.setEnabled(context, false) // already decided, so it isn't offered
        compose.setContent { AppTheme { app.fastcal.ui.EventEditor(
            repo.state.value, app.fastcal.ui.newDraft(day.atTime(9, 0)), null, startAsBirthday = true, onSave = { saved = it }) {} } }
        compose.onNodeWithText("Name").performTextInput("Ana")
        compose.waitForIdle()
        save(compose.activity.window.decorView, "app-birthday")
        compose.onNodeWithText("Include birth year").performClick()
        compose.onNodeWithText("Save").assertIsNotEnabled() // nobody is born in the future
        compose.onNodeWithText("Include birth year").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals("Ana's birthday", saved!!.title)
        assertTrue(saved!!.allDay && saved!!.birthday && saved!!.birthYear == null)
    }

    @Test fun plusMenu() {
        compose.setContent { AppTheme { CalendarScreen(repo, repo.state.value, null, {}) } }
        compose.onNodeWithContentDescription("Add event or birthday").performClick()
        compose.onNodeWithText("Event").performClick()
        compose.onNodeWithText("New event").assertExists()
    }

    @Test fun updateFromBannerToInstaller() = okhttp3.mockwebserver.MockWebServer().use { server ->
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().clear().commit()
        server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(
            """{"tag_name":"v99.0","html_url":"https://x/p","body":"- Something new","assets":[{"name":"FastCal.apk","size":3,"browser_download_url":"${server.url("/a")}"}]}"""))
        server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("apk"))
        val updater = app.fastcal.update.Updater(context, server.url("/latest").toString())
        val updates = app.fastcal.ui.UpdateState(updater, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main))
        updates.checkQuietly()
        compose.setContent { AppTheme { androidx.compose.foundation.layout.Column {
            app.fastcal.ui.UpdateBanner(updates)
            app.fastcal.ui.UpdateDialog(updates)
        } } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("FastCal 99.0 is available").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Update").performClick()
        compose.onNodeWithText("- Something new").assertExists()
        compose.onNodeWithText("Open in browser").assertExists()
        compose.onAllNodesWithText("Update")[1].performClick()
        val app = org.robolectric.Shadows.shadowOf(context as android.app.Application)
        var intent: android.content.Intent? = null
        val end = System.currentTimeMillis() + 10_000
        while (intent?.type == null && System.currentTimeMillis() < end) {
            compose.waitForIdle()
            intent = app.nextStartedActivity ?: intent
            Thread.sleep(50)
        }
        org.junit.Assert.assertEquals("application/vnd.android.package-archive", intent!!.type)
        compose.waitUntil(5000) { !updates.dialog }
    }

    @Test fun menuHasUpdateCheck() {
        compose.setContent { AppTheme { CalendarScreen(repo, repo.state.value, null, {}) } }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Check for updates").assertExists()
    }

    @Test fun fastmailButton() {
        compose.setContent { AppTheme { CalendarScreen(repo, repo.state.value, null, {}) } }
        compose.onNodeWithText("Fastmail").assertIsDisplayed()
        compose.waitForIdle()
        save(compose.activity.window.decorView, "app-fastmail")
    }
}
