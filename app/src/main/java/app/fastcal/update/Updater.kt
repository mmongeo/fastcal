package app.fastcal.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.fastcal.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A published version newer than this one. */
data class Update(val version: String, val notes: String, val apkUrl: String, val size: Long, val page: String)

/**
 * Finds new versions on GitHub and hands them to Android's installer, which asks the user and only
 * accepts an update signed with the same key as the installed app.
 */
class Updater(
    private val context: Context,
    private val api: String = "https://api.github.com/repos/mmongeo/fastcal/releases/latest",
    private val current: String = BuildConfig.VERSION_NAME,
) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    /** Once a day is plenty for the automatic check. */
    fun isDue(now: Long = System.currentTimeMillis()) = now - prefs.getLong("checked", 0) !in 0..DAY_MS

    /** Returns null if this is already the newest version. */
    suspend fun check(): Update? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(api).header("Accept", "application/vnd.github+json").header("User-Agent", "FastCal").build()
        val release = http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("GitHub answered with error ${resp.code}")
            try {
                json.decodeFromString<Release>(resp.body!!.string())
            } catch (e: IllegalArgumentException) {
                throw IOException("GitHub's answer couldn't be read", e)
            }
        }
        prefs.edit().putLong("checked", System.currentTimeMillis()).apply()
        val version = release.tag.removePrefix("v")
        if (!isNewer(version, current)) return@withContext null
        val apk = release.assets.firstOrNull { it.name == "FastCal.apk" } ?: return@withContext null
        Update(version, release.body.orEmpty().trim(), apk.url, apk.size, release.page)
    }

    /** Downloads the new version, reporting progress from 0 to 1. */
    suspend fun download(update: Update, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "FastCal-${update.version}.apk")
        http.newCall(Request.Builder().url(update.apkUrl).header("User-Agent", "FastCal").build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("GitHub answered with error ${resp.code}")
            file.outputStream().use { out ->
                val input = resp.body!!.byteStream()
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    if (update.size > 0) onProgress((done.toFloat() / update.size).coerceAtMost(1f))
                }
            }
        }
        if (update.size > 0 && file.length() != update.size) throw IOException("The download was incomplete")
        file
    }

    /** Opens Android's installer. The first time, it asks to allow installs from FastCal. */
    fun install(activity: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        activity.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    @Serializable
    private data class Release(
        @SerialName("tag_name") val tag: String,
        @SerialName("html_url") val page: String,
        val body: String? = null,
        val assets: List<Asset> = emptyList(),
    )

    @Serializable
    private data class Asset(val name: String, val size: Long = 0, @SerialName("browser_download_url") val url: String)

    companion object {
        private const val DAY_MS = 86_400_000L
        private val http by lazy {
            OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        }

        /** Compares version numbers part by part, so 1.10 is newer than 1.9. */
        fun isNewer(version: String, than: String): Boolean {
            fun parts(v: String): List<Int>? = v.split('.').map { it.toIntOrNull() }.let { p -> p.filterNotNull().takeIf { it.size == p.size } }
            val a = parts(version) ?: return false
            val b = parts(than) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }
    }
}
