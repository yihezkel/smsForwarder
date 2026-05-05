package com.smsforwarder.app.forward

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.smsforwarder.app.SmsForwarderApp
import com.smsforwarder.app.data.ForwardLogEntry
import com.smsforwarder.app.data.RetryItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

object Forwarder {

    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val seq = AtomicInteger(0)

    private const val ACTION_SENT = "com.smsforwarder.app.SMS_SENT"
    private const val ACTION_DELIVERED = "com.smsforwarder.app.SMS_DELIVERED"
    private const val EXTRA_LOG_ID = "log_id"
    private const val EXTRA_DEST = "dest"
    private const val EXTRA_BODY = "body"
    private const val EXTRA_SENDER = "sender"
    private const val EXTRA_TS = "ts"
    private const val EXTRA_KIND = "kind"
    private const val EXTRA_ATTEMPTS = "attempts"
    private const val EXTRA_PART_INDEX = "part_index"
    private const val EXTRA_PART_COUNT = "part_count"

    @Volatile private var receiverRegistered = false

    fun ensureReceiverRegistered(ctx: Context) {
        if (receiverRegistered) return
        synchronized(this) {
            if (receiverRegistered) return
            val app = ctx.applicationContext
            val filter = IntentFilter().apply {
                addAction(ACTION_SENT)
                addAction(ACTION_DELIVERED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(ResultReceiver(), filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(ResultReceiver(), filter)
            }
            receiverRegistered = true
        }
    }

    fun render(template: String, sender: String, body: String, ts: Long,
               includeSender: Boolean, includeTime: Boolean): String {
        var t = template
        if (!includeSender) t = t.replace("{sender}", "")
        if (!includeTime) t = t.replace("{time}", "")
        return t
            .replace("{sender}", sender)
            .replace("{time}", timeFmt.format(Date(ts)))
            .replace("{body}", body)
    }

    suspend fun forwardIncoming(ctx: Context, sender: String, body: String, ts: Long, kind: String) {
        val app = ctx.applicationContext as SmsForwarderApp
        val s = app.settings.current()
        if ((kind == "SMS" && !s.forwardSms) || (kind == "MMS" && !s.forwardMms)) return
        if (s.destinations.isEmpty()) {
            app.database.forwardLog().insert(
                ForwardLogEntry(timestamp = ts, sender = sender, body = body,
                    destination = "", kind = kind, status = "FAILED",
                    error = "no destinations configured")
            )
            return
        }
        val composed = render(s.template, sender, body, ts, s.includeSender, s.includeTime)
        for (dest in s.destinations) {
            sendOnce(ctx, dest, composed, sender, body, ts, kind, attempts = 0)
        }
    }

    suspend fun sendOnce(
        ctx: Context, dest: String, message: String,
        origSender: String, origBody: String, ts: Long,
        kind: String, attempts: Int
    ) {
        val app = ctx.applicationContext as SmsForwarderApp
        ensureReceiverRegistered(ctx)
        val subId = defaultSmsSubId(ctx)
        val logId = app.database.forwardLog().insert(
            ForwardLogEntry(timestamp = ts, sender = origSender, body = origBody,
                destination = dest, kind = kind, status = "PENDING",
                error = if (attempts > 0) "attempt ${attempts + 1}" else null,
                subId = subId)
        )
        try {
            val sm = smsManagerForSub(ctx, subId)
                ?: throw IllegalStateException("SmsManager unavailable on this device")
            val parts: ArrayList<String> = try {
                sm.divideMessage(message) ?: arrayListOf(message)
            } catch (_: Throwable) { arrayListOf(message) }
            val sentIntents = ArrayList<PendingIntent>(parts.size)
            val deliveredIntents = ArrayList<PendingIntent>(parts.size)
            for (i in parts.indices) {
                sentIntents += pendingIntent(ctx, ACTION_SENT, logId, dest, message, origSender,
                    ts, kind, attempts, i, parts.size)
                deliveredIntents += pendingIntent(ctx, ACTION_DELIVERED, logId, dest, message, origSender,
                    ts, kind, attempts, i, parts.size)
            }
            if (parts.size > 1) {
                sm.sendMultipartTextMessage(dest, null, parts, sentIntents, deliveredIntents)
            } else {
                sm.sendTextMessage(dest, null, message, sentIntents[0], deliveredIntents[0])
            }
        } catch (e: Exception) {
            app.database.forwardLog().updateStatus(
                logId, "FAILED", "exception: ${e.javaClass.simpleName}: ${e.message}"
            )
            if (attempts < 6) {
                val delayMs = min(24 * 60 * 60 * 1000L, 60_000L * (1L shl attempts))
                app.database.retry().insert(
                    RetryItem(sender = origSender, body = origBody,
                        destination = dest, kind = kind, attempts = attempts + 1,
                        nextAttemptAt = System.currentTimeMillis() + delayMs,
                        createdAt = ts)
                )
            }
        }
    }

    private fun pendingIntent(
        ctx: Context, action: String, logId: Long, dest: String, message: String,
        origSender: String, ts: Long, kind: String, attempts: Int,
        partIndex: Int, partCount: Int
    ): PendingIntent {
        val intent = Intent(action).setPackage(ctx.packageName).apply {
            putExtra(EXTRA_LOG_ID, logId)
            putExtra(EXTRA_DEST, dest)
            putExtra(EXTRA_BODY, message)
            putExtra(EXTRA_SENDER, origSender)
            putExtra(EXTRA_TS, ts)
            putExtra(EXTRA_KIND, kind)
            putExtra(EXTRA_ATTEMPTS, attempts)
            putExtra(EXTRA_PART_INDEX, partIndex)
            putExtra(EXTRA_PART_COUNT, partCount)
        }
        val req = seq.incrementAndGet()
        return PendingIntent.getBroadcast(
            ctx, req, intent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun errorName(code: Int): String = when (code) {
        SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "GENERIC_FAILURE"
        SmsManager.RESULT_ERROR_RADIO_OFF -> "RADIO_OFF"
        SmsManager.RESULT_ERROR_NULL_PDU -> "NULL_PDU"
        SmsManager.RESULT_ERROR_NO_SERVICE -> "NO_SERVICE"
        SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "LIMIT_EXCEEDED"
        SmsManager.RESULT_ERROR_FDN_CHECK_FAILURE -> "FDN_CHECK_FAILURE"
        SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED -> "SHORT_CODE_NOT_ALLOWED"
        SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED -> "SHORT_CODE_NEVER_ALLOWED"
        else -> "code_$code"
    }

    @Suppress("DEPRECATION")
    private fun defaultSmsSubId(ctx: Context): Int = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            val id = android.telephony.SubscriptionManager.getDefaultSmsSubscriptionId()
            if (id == android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID) -1 else id
        } else -1
    } catch (_: Throwable) { -1 }

    @Suppress("DEPRECATION")
    private fun smsManagerForSub(ctx: Context, subId: Int): SmsManager? = try {
        when {
            subId >= 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 ->
                SmsManager.getSmsManagerForSubscriptionId(subId)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                ctx.getSystemService(SmsManager::class.java)
            else -> SmsManager.getDefault()
        }
    } catch (_: Throwable) {
        try { SmsManager.getDefault() } catch (_: Throwable) { null }
    }

    private class ResultReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = context.applicationContext as SmsForwarderApp
            val logId = intent.getLongExtra(EXTRA_LOG_ID, -1L)
            if (logId < 0) return
            val partIndex = intent.getIntExtra(EXTRA_PART_INDEX, 0)
            val partCount = intent.getIntExtra(EXTRA_PART_COUNT, 1)
            // Only act on the LAST part for multipart
            if (partIndex != partCount - 1) return

            val rc = resultCode
            val action = intent.action
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    when (action) {
                        ACTION_SENT -> {
                            if (rc == android.app.Activity.RESULT_OK) {
                                app.database.forwardLog().updateStatus(logId, "SENT", null)
                            } else {
                                app.database.forwardLog().updateStatus(
                                    logId, "FAILED", errorName(rc)
                                )
                                val attempts = intent.getIntExtra(EXTRA_ATTEMPTS, 0)
                                if (attempts < 6) {
                                    val delayMs = min(24 * 60 * 60 * 1000L, 60_000L * (1L shl attempts))
                                    app.database.retry().insert(
                                        RetryItem(
                                            sender = intent.getStringExtra(EXTRA_SENDER) ?: "",
                                            body = intent.getStringExtra(EXTRA_BODY) ?: "",
                                            destination = intent.getStringExtra(EXTRA_DEST) ?: "",
                                            kind = intent.getStringExtra(EXTRA_KIND) ?: "SMS",
                                            attempts = attempts + 1,
                                            nextAttemptAt = System.currentTimeMillis() + delayMs,
                                            createdAt = intent.getLongExtra(EXTRA_TS, System.currentTimeMillis())
                                        )
                                    )
                                }
                            }
                        }
                        ACTION_DELIVERED -> {
                            app.database.forwardLog().promoteSentToDelivered(logId)
                        }
                    }
                } finally { pending.finish() }
            }
        }
    }
}
