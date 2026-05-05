package com.smsforwarder.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smsforwarder.app.forward.Forwarder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Minimal MMS handler. Full MMS parsing requires downloading from MMSC over the carrier APN
 * and parsing PDU; that is out of scope for v1. We log a notification placeholder so the user
 * still sees that an MMS arrived and from whom (best-effort sender extraction not always possible
 * from the WAP push alone).
 */
class MmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = try { goAsync() } catch (_: Throwable) { null }
        try {
            val isDefault = android.provider.Telephony.Sms
                .getDefaultSmsPackage(context) == context.packageName
            val action = intent.action
            if (isDefault && action == "android.provider.Telephony.WAP_PUSH_RECEIVED") {
                pending?.finish(); return
            }
            if (!isDefault && action == "android.provider.Telephony.WAP_PUSH_DELIVER") {
                pending?.finish(); return
            }

            val ts = System.currentTimeMillis()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    Forwarder.forwardIncoming(
                        context,
                        sender = "(MMS sender unknown)",
                        body = "[MMS received - content not extracted]",
                        ts = ts,
                        kind = "MMS"
                    )
                } catch (t: Throwable) {
                    com.smsforwarder.app.util.CrashLog.write(context, "MmsReceiver.coroutine", t)
                } finally { pending?.finish() }
            }
        } catch (t: Throwable) {
            com.smsforwarder.app.util.CrashLog.write(context, "MmsReceiver.onReceive", t)
            pending?.finish()
        }
    }
}
