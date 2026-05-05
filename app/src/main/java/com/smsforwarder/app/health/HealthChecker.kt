package com.smsforwarder.app.health

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.smsforwarder.app.SmsForwarderApp

data class HealthResult(val ok: Boolean, val issues: List<String>)

object HealthChecker {

    private val PERM_TO_CODE = listOfNotNull(
        Manifest.permission.RECEIVE_SMS to IssueCodes.PERM_RECEIVE_SMS,
        Manifest.permission.READ_SMS to IssueCodes.PERM_READ_SMS,
        Manifest.permission.SEND_SMS to IssueCodes.PERM_SEND_SMS,
        Manifest.permission.RECEIVE_MMS to IssueCodes.PERM_RECEIVE_MMS,
        Manifest.permission.READ_PHONE_STATE to IssueCodes.PERM_READ_PHONE_STATE,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            Manifest.permission.POST_NOTIFICATIONS to IssueCodes.PERM_POST_NOTIFICATIONS else null,
        Manifest.permission.CAMERA to IssueCodes.PERM_CAMERA
    )

    private var noSignalSince: Long = 0L

    suspend fun check(ctx: Context): HealthResult {
        val issues = mutableListOf<String>()

        for ((perm, code) in PERM_TO_CODE) {
            if (ContextCompat.checkSelfPermission(ctx, perm) != PackageManager.PERMISSION_GRANTED) {
                issues += code
            }
        }

        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) issues += IssueCodes.BATTERY_OPT

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            if (am.isBackgroundRestricted) issues += IssueCodes.BACKGROUND_RESTRICTED
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarm = ctx.getSystemService(AlarmManager::class.java)
            if (!alarm.canScheduleExactAlarms()) issues += IssueCodes.EXACT_ALARM_DENIED
        }

        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL)
            issues += IssueCodes.DND_ON
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (audio.ringerMode == AudioManager.RINGER_MODE_SILENT)
            issues += IssueCodes.RINGER_SILENT

        val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        if (tm.simState != TelephonyManager.SIM_STATE_READY) issues += IssueCodes.NO_SIM
        val airplane = android.provider.Settings.Global.getInt(
            ctx.contentResolver, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0
        ) != 0
        if (airplane) issues += IssueCodes.AIRPLANE_MODE

        val signal = signalAvailable(tm)
        val now = System.currentTimeMillis()
        if (!signal) {
            if (noSignalSince == 0L) noSignalSince = now
            if (now - noSignalSince > 10 * 60_000L) issues += IssueCodes.NO_SIGNAL_10MIN
        } else {
            noSignalSince = 0L
        }

        if (ctx.dataDir.usableSpace < 50L * 1024 * 1024) issues += IssueCodes.STORAGE_LOW

        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val battery = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (battery in 0..15) issues += IssueCodes.BATTERY_LOW

        val app = ctx.applicationContext as SmsForwarderApp
        if (app.settings.current().destinations.isEmpty()) issues += IssueCodes.NO_DESTINATIONS

        if (!isDefaultSmsApp(ctx)) {
            issues += IssueCodes.NOT_DEFAULT_SMS_APP
        }

        return HealthResult(issues.isEmpty(), issues)
    }

    private fun isDefaultSmsApp(ctx: Context): Boolean {
        if (android.provider.Telephony.Sms.getDefaultSmsPackage(ctx) == ctx.packageName) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = ctx.getSystemService(android.app.role.RoleManager::class.java)
            if (rm?.isRoleHeld(android.app.role.RoleManager.ROLE_SMS) == true) return true
        }
        return false
    }

    /** Apply user opt-outs (and the legacy "all disabled" sentinel). */
    fun filterForWarning(issues: List<String>, disabled: Set<String>): List<String> {
        if (disabled.contains("__ALL__")) return emptyList()
        if (disabled.isEmpty()) return issues
        return issues.filter { it !in disabled }
    }

    private fun signalAvailable(tm: TelephonyManager): Boolean = try {
        val state = tm.serviceState ?: return true
        state.state == android.telephony.ServiceState.STATE_IN_SERVICE
    } catch (_: SecurityException) { true }
}
