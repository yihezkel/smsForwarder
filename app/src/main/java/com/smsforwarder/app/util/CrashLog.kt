package com.smsforwarder.app.util

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Append-only crash log persisted to the app's external files dir
 * (visible via a file manager, included in CSV-export folder).
 */
object CrashLog {
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun write(ctx: Context, where: String, t: Throwable) {
        try {
            val sw = StringWriter().also { t.printStackTrace(PrintWriter(it)) }
            val msg = "${fmt.format(Date())}  [$where]\n$sw\n\n"
            android.util.Log.e("SmsForwarder", "[$where] ${t.message}", t)
            val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
            File(dir, "crash.log").appendText(msg)
        } catch (_: Throwable) { /* swallow */ }
    }

    fun file(ctx: Context): File =
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "crash.log")
}
