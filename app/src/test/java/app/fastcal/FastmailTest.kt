package app.fastcal

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import app.fastcal.ui.Fastmail
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FastmailTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before fun setUp() = WorkManagerTestInitHelper.initializeTestWorkManager(app)

    @Test fun opensTheApp() {
        val main = ComponentName(Fastmail.PACKAGE, "Main")
        shadowOf(app.packageManager).addActivityIfNotPresent(main)
        shadowOf(app.packageManager).addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        Fastmail.open(app)
        assertEquals(main, shadowOf(app).nextStartedActivity.component)
    }

    @Test fun opensTheWebsiteWithoutTheApp() {
        Fastmail.open(app)
        assertEquals("https://app.fastmail.com/calendar/", shadowOf(app).nextStartedActivity.dataString)
    }

    @Test fun nothingToOpenItWith() {
        shadowOf(app).checkActivities(true)
        Fastmail.open(app) // must not crash
    }
}
