package com.smsforwarder.app.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.smsforwarder.app.R
import com.smsforwarder.app.SmsForwarderApp
import com.smsforwarder.app.data.HealthEvent
import com.smsforwarder.app.data.warnEnabledForAny
import com.smsforwarder.app.health.HealthChecker
import com.smsforwarder.app.ui.MainActivity
import com.smsforwarder.app.warning.WarningManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class ForwarderService : LifecycleService() {

    private var loop: Job? = null

    override fun onCreate() {
        super.onCreate()
        try {
            startForeground(NOTIF_ID, buildNotification())
        } catch (t: Throwable) {
            // Android 12+ can throw ForegroundServiceStartNotAllowedException here
            // if we were started from a disallowed background context. Log and stop;
            // we'll be restarted later via BootReceiver / WorkManager / app open.
            com.smsforwarder.app.util.CrashLog.write(this, "ForwarderService.startForeground", t)
            stopSelf()
            return
        }
        loop = lifecycleScope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching {
                    val app = applicationContext as SmsForwarderApp
                    val r = HealthChecker.check(this@ForwarderService)
                    app.database.health().insert(
                        HealthEvent(
                            timestamp = System.currentTimeMillis(),
                            ok = r.ok,
                            issues = r.issues.joinToString(",")
                        )
                    )
                    if (app.settings.current().warnEnabledForAny()) {
                        val s = app.settings.current()
                        val effective = com.smsforwarder.app.health.HealthChecker
                            .filterForWarning(r.issues, s.disabledWarnings)
                        WarningManager.update(this@ForwarderService, effective.isEmpty())
                    } else {
                        WarningManager.update(this@ForwarderService, true) // suppress
                    }
                    // Process retry queue
                    val due = app.database.retry().due(System.currentTimeMillis())
                    for (item in due) {
                        app.database.retry().delete(item.id)
                        com.smsforwarder.app.forward.Forwarder.sendOnce(
                            this@ForwarderService, item.destination,
                            item.body, item.sender, item.body, item.createdAt,
                            item.kind, item.attempts
                        )
                    }
                }
                delay(60_000L)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder? { super.onBind(intent); return null }

    override fun onDestroy() {
        loop?.cancel()
        super.onDestroy()
        // NOTE: We deliberately do NOT call ServiceController.start(this) here.
        // On Android 12+ that would throw ForegroundServiceStartNotAllowedException
        // when the system killed us due to background restrictions. The 15-minute
        // periodic HealthCheckWorker will bring the service back from a foreground
        // context (worker), and BootReceiver covers the boot case.
    }

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, SmsForwarderApp.CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth) // placeholder
            .setContentTitle(getString(R.string.notif_service_title))
            .setContentText(getString(R.string.notif_service_text))
            .setOngoing(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object { const val NOTIF_ID = 1001 }
}

object ServiceController {
    /**
     * Best-effort foreground service start. Swallows
     * ForegroundServiceStartNotAllowedException (Android 12+) so callers don't
     * crash when invoked from a non-allowed context. The service is START_STICKY
     * and will be restarted via BootReceiver / next time the app is opened.
     */
    fun start(ctx: Context) {
        val i = Intent(ctx, ForwarderService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i)
            } else {
                ctx.startService(i)
            }
        } catch (t: Throwable) {
            // Most common: ForegroundServiceStartNotAllowedException on Android 12+
            // when called from a background context. Log and move on.
            com.smsforwarder.app.util.CrashLog.write(ctx, "ServiceController.start", t)
        }
    }
}
