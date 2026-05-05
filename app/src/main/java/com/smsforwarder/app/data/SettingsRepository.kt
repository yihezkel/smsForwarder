package com.smsforwarder.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

data class Settings(
    val destinations: List<String> = emptyList(),
    val template: String = "Forwarded from {sender}:\n{body}",
    val includeSender: Boolean = true,
    val includeTime: Boolean = true,
    val forwardSms: Boolean = true,
    val forwardMms: Boolean = true,
    val statusPassword: String = "",
    /** Codes (from IssueCodes) for which warnings are silenced. Opt-out by default. */
    val disabledWarnings: Set<String> = emptySet(),
    /** Days between summary SMS. 0 = off. Default 21 (3 weeks). */
    val summaryIntervalDays: Int = 21,
    /** Minutes between repeated warning notifications when amiss. 0 = off entirely. Default 60. */
    val warnIntervalMinutes: Int = 60,
    val warnSound: Boolean = true,
    val warnFlashlight: Boolean = true,
    val warnFullscreen: Boolean = true,
    val onboarded: Boolean = false
)

/** True if at least one warning subtype is still enabled. */
fun Settings.warnEnabledForAny(): Boolean =
    warnIntervalMinutes > 0 &&
    !disabledWarnings.contains("__ALL__") &&
        com.smsforwarder.app.health.IssueCodes.ALL.any { (code, _) -> code !in disabledWarnings }

class SettingsRepository(private val ctx: Context) {

    private object K {
        val destinations = stringPreferencesKey("destinations")
        val template = stringPreferencesKey("template")
        val includeSender = booleanPreferencesKey("incl_sender")
        val includeTime = booleanPreferencesKey("incl_time")
        val forwardSms = booleanPreferencesKey("fwd_sms")
        val forwardMms = booleanPreferencesKey("fwd_mms")
        val statusPassword = stringPreferencesKey("status_pw")
        val disabledWarnings = stringPreferencesKey("disabled_warnings")
        val warnEnabledLegacy = booleanPreferencesKey("warn_enabled")
        val summaryIntervalDays = intPreferencesKey("summary_days")
        val warnIntervalMinutes = intPreferencesKey("warn_interval_min")
        val warnSound = booleanPreferencesKey("warn_sound")
        val warnFlashlight = booleanPreferencesKey("warn_flash")
        val warnFullscreen = booleanPreferencesKey("warn_fullscreen")
        val onboarded = booleanPreferencesKey("onboarded")
    }

    private fun read(p: Preferences): Settings {
        // Migration: if legacy warn_enabled was explicitly false, treat as "disable all".
        // Once disabledWarnings is written we ignore the legacy key.
        val raw = p[K.disabledWarnings]
        val disabled: Set<String> = when {
            raw != null -> raw.split('|').filter { it.isNotBlank() }.toSet()
            p[K.warnEnabledLegacy] == false -> setOf("__ALL__") // sentinel; resolved at use site
            else -> emptySet()
        }
        return Settings(
            destinations = p[K.destinations].orEmpty().split('|').filter { it.isNotBlank() },
            template = p[K.template] ?: Settings().template,
            includeSender = p[K.includeSender] ?: true,
            includeTime = p[K.includeTime] ?: true,
            forwardSms = p[K.forwardSms] ?: true,
            forwardMms = p[K.forwardMms] ?: true,
            statusPassword = p[K.statusPassword] ?: "",
            disabledWarnings = disabled,
            summaryIntervalDays = p[K.summaryIntervalDays] ?: 21,
            warnIntervalMinutes = p[K.warnIntervalMinutes] ?: 60,
            warnSound = p[K.warnSound] ?: true,
            warnFlashlight = p[K.warnFlashlight] ?: true,
            warnFullscreen = p[K.warnFullscreen] ?: true,
            onboarded = p[K.onboarded] ?: false
        )
    }

    val flow: Flow<Settings> = ctx.dataStore.data.map(::read)

    suspend fun current(): Settings = flow.first()

    suspend fun update(transform: (Settings) -> Settings) {
        ctx.dataStore.edit { p ->
            val next = transform(read(p))
            p[K.destinations] = next.destinations.joinToString("|")
            p[K.template] = next.template
            p[K.includeSender] = next.includeSender
            p[K.includeTime] = next.includeTime
            p[K.forwardSms] = next.forwardSms
            p[K.forwardMms] = next.forwardMms
            p[K.statusPassword] = next.statusPassword
            p[K.disabledWarnings] = next.disabledWarnings.joinToString("|")
            p[K.summaryIntervalDays] = next.summaryIntervalDays
            p[K.warnIntervalMinutes] = next.warnIntervalMinutes
            p[K.warnSound] = next.warnSound
            p[K.warnFlashlight] = next.warnFlashlight
            p[K.warnFullscreen] = next.warnFullscreen
            p[K.onboarded] = next.onboarded
            p.remove(K.warnEnabledLegacy)
        }
    }
}
