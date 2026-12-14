package app.fastcal.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.fastcal.data.SyncWorker

object Fastmail {
    const val PACKAGE = "com.fastmail.app"

    /** Opens Fastmail's app, or its website if the app isn't installed. */
    fun open(context: Context) {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://app.fastmail.com/calendar/"))
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            return
        }
        // Whatever gets changed over there should reach the widget soon.
        SyncWorker.soon(context)
    }
}
