package com.smsforwarder.app.work

import android.content.Context
import android.telephony.SmsManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.smsforwarder.app.SmsForwarderApp

class SummaryWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        return try {
            val app = applicationContext as SmsForwarderApp
            val s = app.settings.current()
            val days = s.summaryIntervalDays
            if (days <= 0 || s.destinations.isEmpty()) return Result.success()
            val since = System.currentTimeMillis() - days.toLong() * 24L * 60L * 60_000L
            val sent = app.database.forwardLog().countSentSince(since)
            val failed = app.database.forwardLog().countFailedSince(since)
            val label = when (days) {
                7 -> "1 week"; 14 -> "2 weeks"; 21 -> "3 weeks"; 28 -> "4 weeks"
                else -> "$days days"
            }
            val msg = "SMS Forwarder summary (last $label): sent=$sent failed=$failed"
            runCatching {
                val sm = applicationContext.getSystemService(SmsManager::class.java) ?: return@runCatching
                for (d in s.destinations) {
                    val parts = try { sm.divideMessage(msg) } catch (_: Throwable) { null }
                    if (parts != null && parts.size > 1) sm.sendMultipartTextMessage(d, null, parts, null, null)
                    else sm.sendTextMessage(d, null, msg, null, null)
                }
            }
            Result.success()
        } catch (t: Throwable) {
            com.smsforwarder.app.util.CrashLog.write(applicationContext, "SummaryWorker", t)
            Result.success()
        }
    }
}
