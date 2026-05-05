package com.smsforwarder.app.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

/**
 * Best-effort manufacturer-specific deep-links to the screens that control
 * "auto-start" and aggressive background-process killing on common Chinese
 * OEMs. There is no API for these screens; the activity component names are
 * undocumented and may change between OS versions, so each candidate is
 * tried in turn and we fall back to the generic app-info screen.
 */
object OemAutostart {

    /** Manufacturers whose OS aggressively kills background apps unless explicitly whitelisted. */
    private val KNOWN_AGGRESSIVE = setOf(
        "xiaomi", "redmi", "poco", "huawei", "honor", "oppo", "vivo",
        "iqoo", "realme", "oneplus", "meizu", "asus", "samsung"
    )

    fun isLikelyAggressive(): Boolean =
        Build.MANUFACTURER.lowercase() in KNOWN_AGGRESSIVE ||
            Build.BRAND.lowercase() in KNOWN_AGGRESSIVE

    /** Human-readable label for this manufacturer's screen. */
    fun screenLabel(): String = when (Build.MANUFACTURER.lowercase()) {
        "xiaomi", "redmi", "poco" -> "Xiaomi: Security ▶ Permissions ▶ Autostart"
        "huawei", "honor" -> "Huawei: Settings ▶ Apps ▶ Startup manager"
        "oppo", "realme" -> "Oppo/Realme: Settings ▶ Battery ▶ App battery management"
        "vivo", "iqoo" -> "Vivo: Settings ▶ Battery ▶ Background power consumption"
        "oneplus" -> "OnePlus: Settings ▶ Battery ▶ Battery optimization (Don't optimize)"
        "samsung" -> "Samsung: Settings ▶ Apps ▶ SMS Forwarder ▶ Battery ▶ Unrestricted"
        "asus" -> "Asus: Auto-start Manager"
        "meizu" -> "Meizu: Phone Manager ▶ Permissions ▶ Background management"
        else -> "App info ▶ Battery ▶ Unrestricted (and OEM autostart, if present)"
    }

    /** Menu path for the "remove permissions if app is unused" / hibernation toggle. */
    fun autoRevokeLabel(): String = when (Build.MANUFACTURER.lowercase()) {
        "samsung" ->
            "Samsung: Settings ▶ Apps ▶ SMS Forwarder ▶ … (top-right) ▶ " +
                "uncheck \"Remove permissions if app isn't used\" / \"Pause app activity if unused\""
        "xiaomi", "redmi", "poco" ->
            "Xiaomi: Settings ▶ Apps ▶ Manage apps ▶ SMS Forwarder ▶ " +
                "Other permissions ▶ uncheck \"Remove permissions if app is unused\""
        "oneplus" ->
            "OnePlus: Settings ▶ Apps ▶ SMS Forwarder ▶ " +
                "uncheck \"Pause app activity if unused\""
        "huawei", "honor" ->
            "Huawei: Settings ▶ Apps ▶ SMS Forwarder ▶ " +
                "uncheck \"Remove permissions if app is unused\""
        "oppo", "realme" ->
            "Oppo/Realme: Settings ▶ Apps ▶ SMS Forwarder ▶ " +
                "uncheck \"Pause app activity if unused\""
        "vivo", "iqoo" ->
            "Vivo: Settings ▶ Apps ▶ SMS Forwarder ▶ " +
                "uncheck \"Remove permissions if app isn't used\""
        else ->
            "Settings ▶ Apps ▶ SMS Forwarder ▶ uncheck \"Remove permissions and free up space\" " +
                "(or similar — wording varies by Android version)"
    }

    /**
     * Try to open the OEM-specific autostart screen. Returns true if an activity
     * was launched, false if the caller should fall back to app-info.
     */
    fun tryOpen(ctx: Context): Boolean {
        val candidates: List<Intent> = when (Build.MANUFACTURER.lowercase()) {
            "xiaomi", "redmi", "poco" -> listOf(
                comp("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            )
            "huawei", "honor" -> listOf(
                comp("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                comp("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")
            )
            "oppo", "realme" -> listOf(
                comp("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                comp("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                comp("com.coloros.safecenter", "com.coloros.privacypermissionsentry.PermissionTopActivity")
            )
            "vivo", "iqoo" -> listOf(
                comp("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                comp("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
            )
            "samsung" -> listOf(
                comp("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")
            )
            "oneplus" -> listOf(
                comp("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")
            )
            "asus" -> listOf(
                comp("com.asus.mobilemanager", "com.asus.mobilemanager.entry.FunctionActivity")
            )
            "meizu" -> listOf(
                comp("com.meizu.safe", "com.meizu.safe.security.SHOW_APPSEC")
            )
            else -> emptyList()
        }
        for (intent in candidates) {
            try {
                if (intent.resolveActivity(ctx.packageManager) != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(intent)
                    return true
                }
            } catch (_: Exception) {}
        }
        return false
    }

    fun openAppInfo(ctx: Context) {
        ctx.startActivity(
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun comp(pkg: String, cls: String): Intent {
        val i = Intent()
        i.component = android.content.ComponentName(pkg, cls)
        return i
    }
}
