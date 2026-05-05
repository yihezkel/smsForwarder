package com.smsforwarder.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.smsforwarder.app.data.AppDatabase
import com.smsforwarder.app.data.SettingsRepository
import com.smsforwarder.app.service.ServiceController
import com.smsforwarder.app.work.HealthCheckWorker
import com.smsforwarder.app.work.SummaryWorker
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch

class SmsForwarderApp : Application() {

    val database by lazy { AppDatabase.get(this) }
    val settings by lazy { SettingsRepository(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashHandler()
        createChannels()
        ServiceController.start(this)
        scheduleWorkers()
        // React to settings changes that affect scheduling.
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var lastDays = -1
            settings.flow.collect { s ->
                if (s.summaryIntervalDays != lastDays) {
                    lastDays = s.summaryIntervalDays
                    rescheduleSummary(s.summaryIntervalDays)
                }
            }
        }
    }

    /** Last-resort: log the crash and try to relaunch the foreground service. */
    private fun installCrashHandler() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                com.smsforwarder.app.util.CrashLog.write(this, "uncaught(${t.name})", e)
                ServiceController.start(this)
            } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    private fun createChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SERVICE,
                getString(R.string.channel_service_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = getString(R.string.channel_service_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_WARNING,
                getString(R.string.channel_warning_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = getString(R.string.channel_warning_desc) }
        )
    }

    private fun scheduleWorkers() {
        val wm = WorkManager.getInstance(this)
        wm.enqueueUniquePeriodicWork(
            "health-check",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<HealthCheckWorker>(15, TimeUnit.MINUTES).build()
        )
    }

    private fun rescheduleSummary(days: Int) {
        val wm = WorkManager.getInstance(this)
        if (days <= 0) {
            wm.cancelUniqueWork("summary")
            return
        }
        wm.enqueueUniquePeriodicWork(
            "summary",
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<SummaryWorker>(days.toLong(), TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build())
                .build()
        )
    }

    companion object {
        const val CHANNEL_SERVICE = "service"
        const val CHANNEL_WARNING = "warning"
        lateinit var instance: SmsForwarderApp
            private set
    }
}
