package com.smsforwarder.app.health

/** Stable identifiers for every condition the watchdog can flag. */
object IssueCodes {
    const val PERM_RECEIVE_SMS = "perm:RECEIVE_SMS"
    const val PERM_READ_SMS = "perm:READ_SMS"
    const val PERM_SEND_SMS = "perm:SEND_SMS"
    const val PERM_RECEIVE_MMS = "perm:RECEIVE_MMS"
    const val PERM_READ_PHONE_STATE = "perm:READ_PHONE_STATE"
    const val PERM_POST_NOTIFICATIONS = "perm:POST_NOTIFICATIONS"
    const val PERM_CAMERA = "perm:CAMERA"

    const val BATTERY_OPT = "battery_opt_not_whitelisted"
    const val BACKGROUND_RESTRICTED = "background_restricted"
    const val EXACT_ALARM_DENIED = "exact_alarm_denied"
    const val DND_ON = "dnd_on"
    const val RINGER_SILENT = "ringer_silent"
    const val NO_SIM = "no_sim"
    const val AIRPLANE_MODE = "airplane_mode"
    const val NO_SIGNAL_10MIN = "no_signal_10min"
    const val STORAGE_LOW = "storage_low"
    const val BATTERY_LOW = "battery_low"
    const val NO_DESTINATIONS = "no_destinations"
    const val NOT_DEFAULT_SMS_APP = "not_default_sms_app"

    /** All codes, with display labels, in the order shown in the UI. */
    val ALL: List<Pair<String, String>> = listOf(
        PERM_RECEIVE_SMS to "Permission: RECEIVE_SMS",
        PERM_READ_SMS to "Permission: READ_SMS",
        PERM_SEND_SMS to "Permission: SEND_SMS",
        PERM_RECEIVE_MMS to "Permission: RECEIVE_MMS",
        PERM_READ_PHONE_STATE to "Permission: READ_PHONE_STATE",
        PERM_POST_NOTIFICATIONS to "Permission: POST_NOTIFICATIONS",
        PERM_CAMERA to "Permission: CAMERA",
        BATTERY_OPT to "Battery optimization not disabled",
        BACKGROUND_RESTRICTED to "Background-restricted by OS",
        EXACT_ALARM_DENIED to "Exact-alarm permission denied",
        DND_ON to "Do Not Disturb is on",
        RINGER_SILENT to "Ringer is silent",
        NO_SIM to "No SIM",
        AIRPLANE_MODE to "Airplane mode",
        NO_SIGNAL_10MIN to "No signal for 10+ minutes",
        STORAGE_LOW to "Storage low (< 50 MB)",
        BATTERY_LOW to "Battery low (< 15%)",
        NO_DESTINATIONS to "No destinations configured",
        NOT_DEFAULT_SMS_APP to "Not the default SMS app (RCS may bypass us)"
    )
}
