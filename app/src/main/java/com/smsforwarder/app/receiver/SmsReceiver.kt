package com.smsforwarder.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.provider.Telephony
import com.smsforwarder.app.SmsForwarderApp
import com.smsforwarder.app.forward.Forwarder
import com.smsforwarder.app.health.HealthChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Wrap EVERYTHING in try/catch so a crash here can't kill the app process.
        val pending = try { goAsync() } catch (_: Throwable) { null }
        try {
            // Avoid double-processing: when we are the default SMS app we receive
            // BOTH the privileged SMS_DELIVER and the public SMS_RECEIVED. Drop
            // SMS_RECEIVED in that case so each message is forwarded exactly once.
            val isDefault = android.provider.Telephony.Sms
                .getDefaultSmsPackage(context) == context.packageName
            val action = intent.action
            if (isDefault && action == android.provider.Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
                pending?.finish(); return
            }
            if (!isDefault && action == "android.provider.Telephony.SMS_DELIVER") {
                pending?.finish(); return
            }

            val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            if (msgs == null || msgs.isEmpty()) {
                pending?.finish(); return
            }
            val sender = msgs[0].displayOriginatingAddress ?: msgs[0].originatingAddress ?: "unknown"
            val rawBody = msgs.joinToString("") { it.displayMessageBody ?: it.messageBody ?: "" }
            val body = stripRcsFallbackNonce(rawBody)
            val ts = msgs[0].timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()

            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val app = context.applicationContext as SmsForwarderApp
                    val pw = runCatching { app.settings.current().statusPassword }.getOrDefault("")
                    val handled = pw.isNotBlank() && runCatching {
                        handleStatusCommand(context, body.trim(), pw, sender)
                    }.getOrDefault(false)
                    if (!handled) {
                        Forwarder.forwardIncoming(context, sender, body, ts, "SMS")
                    }
                } catch (t: Throwable) {
                    com.smsforwarder.app.util.CrashLog.write(context, "SmsReceiver.coroutine", t)
                    runCatching {
                        val app = context.applicationContext as SmsForwarderApp
                        app.database.forwardLog().insert(
                            com.smsforwarder.app.data.ForwardLogEntry(
                                timestamp = ts, sender = sender, body = body,
                                destination = "", kind = "SMS", status = "FAILED",
                                error = "crash: ${t.javaClass.simpleName}: ${t.message}"
                            )
                        )
                    }
                } finally { pending?.finish() }
            }
        } catch (t: Throwable) {
            com.smsforwarder.app.util.CrashLog.write(context, "SmsReceiver.onReceive", t)
            pending?.finish()
        }
    }

    private suspend fun handleStatusCommand(ctx: Context, body: String, pw: String, replyTo: String): Boolean {
        val app = ctx.applicationContext as SmsForwarderApp
        val parts = body.split(' ', limit = 2)
        if (parts.size < 2) return false
        val cmd = parts[0].uppercase()
        if (cmd != "STATUS" && cmd != "PING") return false
        // Log that we recognized a command (regardless of whether the password matches).
        // Gives the user visibility in the Log tab.
        if (parts[1].trim() != pw) {
            app.database.forwardLog().insert(
                com.smsforwarder.app.data.ForwardLogEntry(
                    timestamp = System.currentTimeMillis(),
                    sender = replyTo, body = "Received $cmd command",
                    destination = "(self)", kind = "CMD",
                    status = "FAILED", error = "wrong password"
                )
            )
            // Still consume it (don't forward) — we don't want to leak STATUS/PING attempts
            // to destinations.
            return true
        }
        app.database.forwardLog().insert(
            com.smsforwarder.app.data.ForwardLogEntry(
                timestamp = System.currentTimeMillis(),
                sender = replyTo, body = "Received $cmd command",
                destination = "(self)", kind = "CMD", status = "SENT"
            )
        )
        when (cmd) {
            "STATUS" -> sendStatus(ctx, replyTo)
            "PING" -> sendReply(ctx, replyTo, "PONG")
        }
        return true
    }

    private suspend fun sendStatus(ctx: Context, to: String) {
        val app = ctx.applicationContext as SmsForwarderApp
        val battery = (ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val sentDay = app.database.forwardLog().countSentSince(System.currentTimeMillis() - 86_400_000L)
        val failedDay = app.database.forwardLog().countFailedSince(System.currentTimeMillis() - 86_400_000L)
        val health = HealthChecker.check(ctx)
        val msg = buildString {
            append("SMS Forwarder STATUS\n")
            append("Battery: ").append(battery).append("%\n")
            append("Last 24h: sent=").append(sentDay).append(" failed=").append(failedDay).append('\n')
            append("Health: ").append(if (health.ok) "OK" else "AMISS\n" + health.issues.joinToString(","))
        }
        sendReply(ctx, to, msg)
    }

    /**
     * Send a reply through the regular Forwarder pipeline so it gets logged with the
     * standard PENDING -> SENT -> DELIVERED tracking and the user can see in the Log tab
     * whether the carrier accepted/delivered it.
     */
    private suspend fun sendReply(ctx: Context, to: String, msg: String) {
        com.smsforwarder.app.forward.Forwarder.sendOnce(
            ctx = ctx,
            dest = to,
            message = msg,
            origSender = "(self)",
            origBody = msg,
            ts = System.currentTimeMillis(),
            kind = "CMD-REPLY",
            attempts = 0
        )
    }

    /**
     * Some senders' messaging apps (Google Messages, Samsung Messages, etc.) append a short
     * tracking nonce (literally an asterisk, slash, equals sign, then a few base64 chars) to
     * outgoing SMS when the conversation thread was RCS-encrypted but had to fall back to
     * plain SMS. The nonce lets a Google-Messages recipient re-link the SMS to the RCS
     * thread. For our forwarding use case it's meaningless garbage, so strip it.
     *
     * Match: optional whitespace, the 3-char prefix, then 4-16 chars of base64 alphabet, at
     * end of body.
     */
    private val rcsFallbackNonce = Regex("""\s*\*/=[A-Za-z0-9+/=]{4,16}\s*$""")
    internal fun stripRcsFallbackNonce(body: String): String =
        rcsFallbackNonce.replace(body, "")
}
