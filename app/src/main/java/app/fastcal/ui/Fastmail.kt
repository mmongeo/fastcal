package app.fastcal.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import app.fastcal.data.SyncWorker
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Opens Fastmail's own app at a place in its calendar. */
object Fastmail {
    const val PACKAGE = "com.fastmail.app"

    /** The addresses of Fastmail's web app, which its Android app is registered to open. */
    fun url(day: LocalDate, month: Boolean) = "https://app.fastmail.com/calendar/${if (month) "month" else "day"}/$day"

    fun installed(context: Context) = context.packageManager.getLaunchIntentForPackage(PACKAGE) != null

    /** Whether taps on the widget go to Fastmail. On unless turned off, if its app is there. */
    fun fromWidget(context: Context) = prefs(context).getBoolean("from_widget", true) && installed(context)

    fun setFromWidget(context: Context, on: Boolean) = prefs(context).edit().putBoolean("from_widget", on).apply()

    /** Tries the exact place in the app, then just the app, then the browser. */
    fun open(context: Context, day: LocalDate, month: Boolean): Boolean {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url(day, month))).addCategory(Intent.CATEGORY_BROWSABLE)
        val choices = listOfNotNull(
            Intent(view).setPackage(PACKAGE), context.packageManager.getLaunchIntentForPackage(PACKAGE), view,
        )
        val opened = choices.any {
            try {
                context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        }
        // Whatever gets changed over there should reach the widget soon.
        if (opened) SyncWorker.soon(context)
        return opened
    }

    private fun prefs(context: Context) = context.getSharedPreferences("fastmail", Context.MODE_PRIVATE)
}

/** Invisible: sends a tap on the widget to Fastmail or to our own calendar, whichever is chosen. */
class OpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val day = try {
            LocalDate.parse(intent.data?.lastPathSegment.orEmpty())
        } catch (_: DateTimeParseException) {
            LocalDate.now()
        }
        val opened = Fastmail.fromWidget(this) && Fastmail.open(this, day, month = intent.data?.host == "month")
        if (!opened) startActivity(
            Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse("fastcal://day/$day"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        finish()
    }
}
