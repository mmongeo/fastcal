package app.fastcal

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.fastcal.update.Updater
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

/** FileProvider remembers its folders for the life of the process, but every test gets new ones. */
internal fun forgetFileProvider() {
    val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
    (cache.get(null) as MutableMap<*, *>).clear()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class UpdaterTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val apk = ByteArray(200_000) { it.toByte() }

    private fun release(s: MockWebServer, tag: String, size: Int = apk.size) = MockResponse().setBody(
        """{"tag_name":"$tag","html_url":"https://x/p","body":"- New","extra":1,
           "assets":[{"name":"other.txt","browser_download_url":"x"},{"name":"FastCal.apk","size":$size,"browser_download_url":"${s.url("/a.apk")}"}]}""")

    @Before fun reset() = forgetFileProvider()

    @Test fun versions() {
        assertTrue(Updater.isNewer("1.10", "1.9") && Updater.isNewer("2.0", "1.9.9") && Updater.isNewer("1.4.1", "1.4"))
        assertFalse(Updater.isNewer("1.4", "1.4") || Updater.isNewer("1.4", "1.4.0") || Updater.isNewer("1.3", "1.4") || Updater.isNewer("beta", "1.4"))
    }

    @Test fun findsDownloadsAndOpensInstaller() = MockWebServer().use { s ->
        val u = Updater(context, s.url("/latest").toString(), "1.4")
        assertTrue(u.isDue())
        s.enqueue(release(s, "v1.5"))
        s.enqueue(MockResponse().setBody(Buffer().write(apk)))
        runBlocking {
            val update = u.check()!!
            assertEquals("1.5", update.version)
            assertFalse(u.isDue())
            var last = 0f
            val file = u.download(update) { last = it }
            assertEquals(1f, last)
            assertArrayEquals(apk, file.readBytes())
            u.install(context, file)
            val intent = shadowOf(context).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals("content://app.fastcal.updates/updates/FastCal-1.5.apk", intent.data.toString())
        }
    }

    @Test fun nothingNewOrBroken() = MockWebServer().use { s ->
        val u = Updater(context, s.url("/latest").toString(), "1.5")
        s.enqueue(release(s, "v1.5"))
        assertNull(runBlocking { u.check() })
        s.enqueue(MockResponse().setResponseCode(403))
        assertThrows(IOException::class.java) { runBlocking { u.check() } }
        s.enqueue(MockResponse().setBody("<html>"))
        assertThrows(IOException::class.java) { runBlocking { u.check() } }
        s.enqueue(release(s, "v1.6", size = apk.size + 1))
        s.enqueue(MockResponse().setBody(Buffer().write(apk)))
        assertThrows(IOException::class.java) { runBlocking { u.download(u.check()!!) {} } }
        Unit
    }

    /** Against the real repository when LIVE_GITHUB is set. */
    @Test fun realRelease() {
        assumeTrue(System.getenv("LIVE_GITHUB") != null)
        val update = runBlocking { Updater(context, current = "1.0").check() }!!
        println("LIVE ${update.version} ${update.size} ${update.apkUrl}")
        val file = runBlocking { Updater(context, current = "1.0").download(update) {} }
        assertEquals(update.size, file.length())
    }
}
