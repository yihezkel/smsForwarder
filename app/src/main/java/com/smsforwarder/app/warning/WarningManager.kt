package com.smsforwarder.app.warning

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.smsforwarder.app.R
import com.smsforwarder.app.SmsForwarderApp
import com.smsforwarder.app.ui.WarningActivity

object WarningManager {

    private const val PREFS = "warning_state"
    private const val K_AMISS_SINCE = "amiss_since"
    private const val K_LAST_PLAYED = "last_played"

    /** Suppress all warnings for this long after the app is installed, so the user has
     *  time to walk through Setup + Settings before getting alarmed at. */
    private const val INSTALL_GRACE_MS = 5L * 60 * 1000

    private fun inInstallGracePeriod(ctx: Context): Boolean = try {
        val firstInstall = ctx.packageManager
            .getPackageInfo(ctx.packageName, 0).firstInstallTime
        System.currentTimeMillis() - firstInstall < INSTALL_GRACE_MS
    } catch (_: Throwable) { false }

    fun update(ctx: Context, ok: Boolean) {
        try {
            val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            // During the post-install grace period, never warn — the user is mid-setup.
            if (!ok && inInstallGracePeriod(ctx)) {
                cancelAlarm(ctx)
                return
            }
            if (ok) {
                sp.edit { remove(K_AMISS_SINCE); remove(K_LAST_PLAYED) }
                cancelAlarm(ctx)
                return
            }
            val since = sp.getLong(K_AMISS_SINCE, 0L)
            if (since == 0L) {
                sp.edit { putLong(K_AMISS_SINCE, now) }
                scheduleNext(ctx, delayMs = 0L)
            } else {
                scheduleNext(ctx, delayMs = nextDelay(sp, now, intervalMs(ctx)))
            }
        } catch (t: Throwable) {
            com.smsforwarder.app.util.CrashLog.write(ctx, "WarningManager.update", t)
        }
    }

    private fun nextDelay(sp: android.content.SharedPreferences, now: Long, intervalMs: Long): Long {
        val last = sp.getLong(K_LAST_PLAYED, 0L)
        if (last == 0L) return 0L
        val elapsed = now - last
        return (intervalMs - elapsed).coerceAtLeast(0L)
    }

    private fun intervalMs(ctx: Context): Long {
        val app = ctx.applicationContext as SmsForwarderApp
        val mins = kotlinx.coroutines.runBlocking { app.settings.current().warnIntervalMinutes }
        return mins.coerceAtLeast(1).toLong() * 60_000L
    }

    fun playWarning(ctx: Context) {
        try {
            if (inInstallGracePeriod(ctx)) { cancelAlarm(ctx); return }
            val app = ctx.applicationContext as SmsForwarderApp
            val s = kotlinx.coroutines.runBlocking { app.settings.current() }
            if (s.warnIntervalMinutes <= 0) { cancelAlarm(ctx); return }
            val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val since = sp.getLong(K_AMISS_SINCE, 0L)
            if (since == 0L) return
            val hoursAmiss = ((System.currentTimeMillis() - since) / (60 * 60_000L)).toInt()
            val volume = volumeForHour(hoursAmiss)
            if (s.warnSound) beep(ctx, volume)
            if (s.warnFlashlight) flash(ctx)
            if (s.warnFullscreen) showNotificationAndScreen(ctx)
            sp.edit { putLong(K_LAST_PLAYED, System.currentTimeMillis()) }
            scheduleNext(ctx, delayMs = s.warnIntervalMinutes.toLong() * 60_000L)
        } catch (t: Throwable) {
            com.smsforwarder.app.util.CrashLog.write(ctx, "WarningManager.playWarning", t)
        }
    }

    /** 0h -> 0.20, scaling linearly to 1.0 at 12h, then 1.0. */
    private fun volumeForHour(h: Int): Float {
        val capped = h.coerceIn(0, 12)
        return 0.20f + (1.0f - 0.20f) * (capped / 12f)
    }

    private fun beep(ctx: Context, volume: Float) {
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val sp = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attrs).build()
            // Try alarm tone first, fall back to notification, fall back to ringtone.
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val rt = uri?.let { RingtoneManager.getRingtone(ctx, it) }
            if (rt == null) { sp.release(); return }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                rt.audioAttributes = attrs
                rt.volume = volume
            } else {
                @Suppress("DEPRECATION")
                rt.streamType = AudioManager.STREAM_ALARM
            }
            rt.play()
            android.os.Handler(ctx.mainLooper).postDelayed({
                try { rt.stop() } catch (_: Exception) {}
                sp.release()
            }, 3000)
        } catch (_: Exception) { /* best-effort */ }
    }

    private fun flash(ctx: Context) {
        try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull { c ->
                cm.getCameraCharacteristics(c)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            val handler = android.os.Handler(ctx.mainLooper)
            for (i in 0 until 6) {
                handler.postDelayed({ try { cm.setTorchMode(id, true) } catch (_: Exception) {} },
                    (i * 500L))
                handler.postDelayed({ try { cm.setTorchMode(id, false) } catch (_: Exception) {} },
                    (i * 500L + 250L))
            }
        } catch (_: Exception) {}
    }

    private fun showNotificationAndScreen(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val fullScreen = Intent(ctx, WarningActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(
            ctx, 1, fullScreen,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, SmsForwarderApp.CHANNEL_WARNING)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(ctx.getString(R.string.warning_title))
            .setContentText("Forwarder is not fully operational. Tap for details.")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setColorized(true)
            .setColor(0xFFD32F2F.toInt())
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID_WARNING, n)
    }

    private fun scheduleNext(ctx: Context, delayMs: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val intent = Intent(ctx, WarningAlarmReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 100, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = SystemClock.elapsedRealtime() + delayMs
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
            }
        } catch (_: SecurityException) {
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        }
    }

    private fun cancelAlarm(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val intent = Intent(ctx, WarningAlarmReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 100, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) am.cancel(pi)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.cancel(NOTIF_ID_WARNING)
    }

    const val NOTIF_ID_WARNING = 9001
}

class WarningAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WarningManager.playWarning(context)
    }
}
