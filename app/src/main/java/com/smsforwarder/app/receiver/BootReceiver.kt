package com.smsforwarder.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.smsforwarder.app.service.ServiceController

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            ServiceController.start(context)
        } catch (t: Throwable) {
            com.smsforwarder.app.util.CrashLog.write(context, "BootReceiver", t)
        }
    }
}
