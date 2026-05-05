package com.smsforwarder.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.smsforwarder.app.SmsForwarderApp
import com.smsforwarder.app.data.HealthEvent
import com.smsforwarder.app.data.warnEnabledForAny
import com.smsforwarder.app.health.HealthChecker
import com.smsforwarder.app.service.ServiceController

class HealthCheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        ServiceController.start(applicationContext) // belt-and-suspenders restart
        val app = applicationContext as SmsForwarderApp
        val r = HealthChecker.check(applicationContext)
        app.database.health().insert(
            HealthEvent(timestamp = System.currentTimeMillis(), ok = r.ok, issues = r.issues.joinToString(","))
        )
        if (app.settings.current().warnEnabledForAny()) {
            val s = app.settings.current()
            val effective = com.smsforwarder.app.health.HealthChecker
                .filterForWarning(r.issues, s.disabledWarnings)
            com.smsforwarder.app.warning.WarningManager.update(applicationContext, effective.isEmpty())
        }
        return Result.success()
    }
}
