package com.smsforwarder.app.service

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Required by Android to qualify as the default SMS app. We don't support
 * "respond via message" (e.g. quick replies during a call), so this is a
 * no-op service.
 */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}
