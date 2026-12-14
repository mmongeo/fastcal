package app.fastcal

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import app.fastcal.ui.Fastmail
import app.fastcal.ui.OpenActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FastmailTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val day = LocalDate.parse("2026-12-24")

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        shadowOf(app).checkActivities(true) // so that a missing app is noticed, as on a phone
    }

    private fun install(links: Boolean) {
        val main = ComponentName(Fastmail.PACKAGE, "Main")
        val pm = shadowOf(app.packageManager)
        pm.addActivityIfNotPresent(main)
        pm.addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER); addCategory(Intent.CATEGORY_DEFAULT)
        })
        if (links) pm.addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT); addCategory(Intent.CATEGORY_BROWSABLE)
            addDataScheme("https"); addDataAuthority("app.fastmail.com", null)
        })
    }

    private fun tap(uri: String): Intent {
        val activity = Robolectric.buildActivity(OpenActivity::class.java, Intent(Intent.ACTION_VIEW, Uri.parse(uri))).create().get()
        assertTrue(activity.isFinishing)
        return shadowOf(app).nextStartedActivity
    }

    @Test fun widgetOpensTheDayInFastmail() {
        install(links = true)
        val intent = tap("fastcal://day/$day")
        assertEquals(Fastmail.PACKAGE, intent.`package`)
        assertEquals("https://app.fastmail.com/calendar/day/2026-12-24", intent.dataString)
        assertEquals("https://app.fastmail.com/calendar/month/2026-12-24", tap("fastcal://month/$day").dataString)
    }

    @Test fun fallsBackToJustOpeningTheApp() {
        install(links = false)
        val intent = tap("fastcal://day/$day")
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertEquals(Fastmail.PACKAGE, intent.component!!.packageName)
    }

    @Test fun staysInFastCalWhenOffOrMissing() {
        assertFalse(Fastmail.fromWidget(app))
        assertEquals("fastcal://day/$day", tap("fastcal://day/$day").dataString)
        install(links = true)
        Fastmail.setFromWidget(app, false)
        assertEquals("fastcal://day/$day", tap("fastcal://month/$day").dataString)
    }

    @Test fun nothingToOpenItWith() {
        assertFalse(Fastmail.open(app, day, month = false))
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
