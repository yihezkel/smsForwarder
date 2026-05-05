package com.smsforwarder.app.ui

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smsforwarder.app.SmsForwarderApp
import com.smsforwarder.app.data.ForwardLogEntry
import com.smsforwarder.app.data.Settings
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App() } }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as SmsForwarderApp
    val settings by app.settings.flow.collectAsStateWithLifecycle(initialValue = Settings())
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Setup", "Settings", "Log")

    Scaffold(
        topBar = { TopAppBar(title = { Text("SMS Forwarder") }) },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = {},
                        label = { Text(t) }
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (tab) {
                0 -> SetupScreen()
                1 -> SettingsScreen(settings)
                2 -> LogScreen()
            }
        }
    }
}

@Composable
private fun SetupScreen() {
    val ctx = LocalContext.current
    val perms = listOfNotNull(
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.READ_SMS,
        Manifest.permission.SEND_SMS,
        Manifest.permission.RECEIVE_MMS,
        Manifest.permission.READ_PHONE_STATE,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null,
        Manifest.permission.CAMERA
    )
    // Reactive tick: bumped on resume + every 2s while visible, so status updates live
    var tick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(2000)
            tick++
        }
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { tick++ }

    // Recompute status snapshots on every tick
    val permStatus = remember(tick) {
        perms.associateWith {
            ContextCompat.checkSelfPermission(ctx, it) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }
    val batteryOptOk = remember(tick) {
        (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(ctx.packageName)
    }
    val exactAlarmOk = remember(tick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        else true
    }
    val isDefaultSmsApp = remember(tick) {
        val byTelephony = android.provider.Telephony.Sms.getDefaultSmsPackage(ctx) == ctx.packageName
        val byRole = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ctx.getSystemService(android.app.role.RoleManager::class.java)
                ?.isRoleHeld(android.app.role.RoleManager.ROLE_SMS) == true
        } else false
        byTelephony || byRole
    }
    val defaultSmsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { tick++ }

    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Text("Required permissions", style = MaterialTheme.typography.titleMedium)
                val missing = perms.filter { permStatus[it] == false }
                Button(
                    onClick = { if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray()) },
                    enabled = missing.isNotEmpty()
                ) { Text(if (missing.isEmpty()) "All granted" else "Grant all (${missing.size})") }
            }
        }
        items(perms) { p ->
            val granted = permStatus[p] == true
            ListItem(
                headlineContent = { Text(p.substringAfterLast('.')) },
                supportingContent = { StatusText(if (granted) "Granted" else "Missing", granted) },
                trailingContent = {
                    if (!granted) Button(onClick = { launcher.launch(arrayOf(p)) }) { Text("Grant") }
                    else StatusText("OK", true)
                }
            )
        }
        item {
            ListItem(
                headlineContent = { Text("Battery optimization disabled") },
                supportingContent = { StatusText(if (batteryOptOk) "OK" else "Required", batteryOptOk) },
                trailingContent = {
                    if (!batteryOptOk) Button(onClick = {
                        val i = Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                            .setData(Uri.parse("package:${ctx.packageName}"))
                        ctx.startActivity(i)
                    }) { Text("Open") } else StatusText("OK", true)
                }
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            item {
                ListItem(
                    headlineContent = { Text("Schedule exact alarms") },
                    supportingContent = { StatusText(if (exactAlarmOk) "OK" else "Required", exactAlarmOk) },
                    trailingContent = {
                        if (!exactAlarmOk) Button(onClick = {
                            ctx.startActivity(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
                        }) { Text("Open") } else StatusText("OK", true)
                    }
                )
            }
        }
        item {
            ListItem(
                headlineContent = { Text("Default SMS app") },
                supportingContent = {
                    Column {
                        StatusText(if (isDefaultSmsApp) "Yes (RCS disabled, all SMS owned by us)"
                                   else "No (RCS messages may be missed)", isDefaultSmsApp)
                        if (!isDefaultSmsApp) Text(
                            "Strongly recommended on a dedicated relay phone.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                trailingContent = {
                    if (!isDefaultSmsApp) Button(onClick = {
                        var launched = false
                        try {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                val rm = ctx.getSystemService(android.app.role.RoleManager::class.java)
                                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_SMS)) {
                                    val intent = rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_SMS)
                                    if (intent.resolveActivity(ctx.packageManager) != null) {
                                        defaultSmsLauncher.launch(intent); launched = true
                                    }
                                }
                            }
                            if (!launched) {
                                @Suppress("DEPRECATION")
                                val legacy = Intent(android.provider.Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                                    .putExtra(android.provider.Telephony.Sms.Intents.EXTRA_PACKAGE_NAME,
                                        ctx.packageName)
                                if (legacy.resolveActivity(ctx.packageManager) != null) {
                                    defaultSmsLauncher.launch(legacy); launched = true
                                }
                            }
                            if (!launched) {
                                // Fallback: open the system "Default apps" screen so the user can choose manually.
                                ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        } catch (_: Exception) {
                            try {
                                ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (_: Exception) {}
                        }
                    }) { Text("Set") } else StatusText("OK", true)
                }
            )
        }
        item {
            // Permission auto-revoke / app hibernation (API 30+).
            // Status is queryable via PackageManagerCompat asynchronously.
            val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            var revokeStatus by remember { mutableIntStateOf(-1) } // -1 unknown
            LaunchedEffect(tick) {
                if (!supported) return@LaunchedEffect
                revokeStatus = try {
                    val future = androidx.core.content.PackageManagerCompat
                        .getUnusedAppRestrictionsStatus(ctx)
                    awaitFuture(future)
                } catch (_: Throwable) { -1 }
            }
            // Status codes (from UnusedAppRestrictionsConstants):
            // 0 ERROR, 1 FEATURE_NOT_AVAILABLE, 2 DISABLED (good),
            // 3 API_30_BACKPORT, 4 API_30, 5 API_31 (these mean RESTRICTIONS ENABLED)
            val ok = revokeStatus == 2 || revokeStatus == 1 || !supported
            val statusText = when {
                !supported -> "Not applicable"
                revokeStatus == -1 -> "Checking…"
                revokeStatus == 2 -> "OK (disabled)"
                revokeStatus == 1 -> "OK (not applicable on this OEM)"
                revokeStatus == 0 -> "Unknown — please verify manually"
                else -> "Required (currently enabled)"
            }
            ListItem(
                headlineContent = { Text("Disable permission auto-revoke") },
                supportingContent = {
                    Column {
                        Text(
                            "Android auto-revokes permissions and stops apps that haven't been " +
                                "opened in a few months. This app is opened rarely by design, " +
                                "so without opting out its SMS permissions will eventually be " +
                                "revoked and forwarding will stop silently."
                        )
                        StatusText(statusText, ok)
                        if (supported && !ok) Text(
                            com.smsforwarder.app.util.OemAutostart.autoRevokeLabel(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                trailingContent = {
                    if (supported && !ok) Button(onClick = {
                        try {
                            val intent = androidx.core.content.IntentCompat
                                .createManageUnusedAppRestrictionsIntent(ctx, ctx.packageName)
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            ctx.startActivity(intent)
                        } catch (_: Exception) {
                            com.smsforwarder.app.util.OemAutostart.openAppInfo(ctx)
                        }
                    }) { Text("Open") } else StatusText("OK", true)
                }
            )
        }
        item {
            val isAggressive = remember { com.smsforwarder.app.util.OemAutostart.isLikelyAggressive() }
            ListItem(
                headlineContent = { Text("Auto-start on this device " +
                    "(" + Build.MANUFACTURER + ")") },
                supportingContent = {
                    Column {
                        Text(
                            "On many phones (Xiaomi/Huawei/Oppo/Vivo/Samsung etc.), the OS " +
                                "kills background apps after a while unless they are explicitly " +
                                "allowed to auto-start. Without this, the forwarder will stop " +
                                "running silently after the screen has been off for a few hours."
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            com.smsforwarder.app.util.OemAutostart.screenLabel(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!isAggressive) Text(
                            "Your manufacturer (${Build.MANUFACTURER}) is not known to be aggressive — usually safe to skip.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF1B8A3A)
                        )
                    }
                },
                trailingContent = {
                    Button(onClick = {
                        if (!com.smsforwarder.app.util.OemAutostart.tryOpen(ctx)) {
                            com.smsforwarder.app.util.OemAutostart.openAppInfo(ctx)
                        }
                    }) { Text("Open") }
                }
            )
        }
    }
}

@Composable
private fun StatusText(text: String, ok: Boolean) {
    Text(
        text = text,
        color = if (ok) Color(0xFF1B8A3A) else Color(0xFFC62828),
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun SettingsScreen(s: Settings) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as SmsForwarderApp
    val scope = rememberCoroutineScope()
    var destText by remember(s) { mutableStateOf(s.destinations.joinToString(", ")) }
    var template by remember(s) { mutableStateOf(s.template) }
    var pw by remember(s) { mutableStateOf(s.statusPassword) }
    var savedHint by remember { mutableStateOf("") }

    // Debounced autosave for the three text fields.
    LaunchedEffect(destText, template, pw) {
        // Skip the very first composition for this Settings snapshot
        kotlinx.coroutines.delay(600)
        val dests = destText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val changed = dests != s.destinations || template != s.template || pw != s.statusPassword
        if (changed) {
            app.settings.update {
                it.copy(destinations = dests, template = template,
                    statusPassword = pw, onboarded = true)
            }
            savedHint = "Saved"
            kotlinx.coroutines.delay(1500)
            savedHint = ""
        }
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Real-time and on-blur validation for destination numbers.
        var destFocused by remember { mutableStateOf(false) }
        val parsedDests = remember(destText) {
            destText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        // Real-time: characters that can never appear in a phone number.
        val invalidCharNumbers = remember(parsedDests) {
            val allowed = Regex("^[+0-9 \\-()]+$")
            parsedDests.filter { !allowed.matches(it) }
        }
        // On-blur: a "valid" number is +, country code, then 7-15 digits.
        val invalidFormatNumbers = remember(parsedDests) {
            parsedDests.filter { raw ->
                val digits = raw.filter { it.isDigit() }
                !raw.startsWith("+") || digits.length !in 7..15
            }
        }
        OutlinedTextField(
            value = destText,
            onValueChange = { destText = it },
            label = { Text("Destination phone numbers (comma-separated)") },
            placeholder = { Text("+15551234567, +442071234567") },
            isError = invalidCharNumbers.isNotEmpty() ||
                (!destFocused && invalidFormatNumbers.isNotEmpty() && parsedDests.isNotEmpty()),
            singleLine = false,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { destFocused = it.isFocused }
        )
        when {
            invalidCharNumbers.isNotEmpty() -> Text(
                "Invalid characters in: ${invalidCharNumbers.joinToString(", ")}. " +
                    "Allowed: digits, +, spaces, dashes, parentheses.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFC62828)
            )
            !destFocused && invalidFormatNumbers.isNotEmpty() -> Text(
                "Not a valid international phone number: " +
                    "${invalidFormatNumbers.joinToString(", ")}. " +
                    "Use leading + and country code (e.g. +15551234567).",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFC62828)
            )
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(checked = s.forwardSms, onCheckedChange = { v ->
                scope.launch { app.settings.update { it.copy(forwardSms = v) } }
            })
            Text("  Forward SMS")
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(checked = s.forwardMms, onCheckedChange = { v ->
                scope.launch { app.settings.update { it.copy(forwardMms = v) } }
            })
            Text("  Forward MMS (best-effort)")
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(checked = s.includeSender, onCheckedChange = { v ->
                scope.launch { app.settings.update { it.copy(includeSender = v) } }
            })
            Text("  Include sender")
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(checked = s.includeTime, onCheckedChange = { v ->
                scope.launch { app.settings.update { it.copy(includeTime = v) } }
            })
            Text("  Include timestamp")
        }

        WarningSection(s)
        WarningChannelsAndIntervalSection(s)

        SummaryIntervalRow(s)

        OutlinedTextField(
            value = pw, onValueChange = { pw = it },
            label = { Text("Remote STATUS password (blank = disabled)") },
            placeholder = { Text("e.g. mypw123") },
            modifier = Modifier.fillMaxWidth(), singleLine = true
        )
        OutlinedTextField(
            value = template, onValueChange = { template = it },
            label = { Text("Message template (Options: {sender} {time} {body})") },
            modifier = Modifier.fillMaxWidth(), minLines = 2
        )
        Text(
            text = if (savedHint.isNotEmpty()) savedHint else "Changes save automatically.",
            color = if (savedHint.isNotEmpty()) Color(0xFF1B8A3A) else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {
            scope.launch {
                val all = app.database.forwardLog().all()
                exportCsv(ctx, all)
            }
        }) { Text("Export log as CSV") }
        OutlinedButton(onClick = { shareCrashLog(ctx) }) { Text("Share crash log") }
        var confirmClear by remember { mutableStateOf(false) }
        OutlinedButton(onClick = { confirmClear = true }) { Text("Clear log") }
        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text("Clear forward log?") },
                text = { Text("This permanently deletes all log entries. This cannot be undone.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmClear = false
                        scope.launch {
                            app.database.forwardLog().pruneBefore(Long.MAX_VALUE)
                            savedHint = "Log cleared"
                            kotlinx.coroutines.delay(1500)
                            savedHint = ""
                        }
                    }) { Text("Clear") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
                }
            )
        }
    }
}

@Composable
private fun WarningSection(s: Settings) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as SmsForwarderApp
    val scope = rememberCoroutineScope()
    val all = com.smsforwarder.app.health.IssueCodes.ALL
    val allCodes = all.map { it.first }.toSet()
    // Resolve legacy "__ALL__" sentinel for parent-state computation
    val effectiveDisabled = if (s.disabledWarnings.contains("__ALL__")) allCodes
        else s.disabledWarnings
    val enabledCount = allCodes.count { it !in effectiveDisabled }
    val parentState = when (enabledCount) {
        allCodes.size -> ToggleableState.On
        0 -> ToggleableState.Off
        else -> ToggleableState.Indeterminate
    }
    var expanded by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.fillMaxWidth().toggleable(
                value = parentState == ToggleableState.On,
                role = Role.Checkbox,
                onValueChange = { _ ->
                    // Tri-state click semantics: On->Off, Off->On, Indeterminate->On
                    val turnAllOn = parentState != ToggleableState.On
                    scope.launch {
                        app.settings.update {
                            it.copy(disabledWarnings = if (turnAllOn) emptySet() else allCodes)
                        }
                    }
                }
            ),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            TriStateCheckbox(state = parentState, onClick = null)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Hourly warning when amiss",
                    style = MaterialTheme.typography.bodyLarge)
                val subtitle = when (parentState) {
                    ToggleableState.On -> "All ${allCodes.size} conditions enabled"
                    ToggleableState.Off -> "All conditions disabled — no warnings"
                    ToggleableState.Indeterminate ->
                        "$enabledCount of ${allCodes.size} conditions enabled"
                }
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Hide" else "Customize")
            }
        }
        if (expanded) {
            Column(Modifier.padding(start = 32.dp)) {
                for ((code, label) in all) {
                    val checked = code !in effectiveDisabled
                    Row(
                        Modifier.fillMaxWidth().toggleable(
                            value = checked,
                            role = Role.Checkbox,
                            onValueChange = { now ->
                                scope.launch {
                                    app.settings.update { cur ->
                                        // Materialize legacy sentinel before editing
                                        val base: Set<String> =
                                            if (cur.disabledWarnings.contains("__ALL__")) allCodes
                                            else cur.disabledWarnings
                                        val next = if (now) base - code else base + code
                                        cur.copy(disabledWarnings = next)
                                    }
                                }
                            }
                        ),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

private data class IntOption(val value: Int, val label: String)

@Composable
private fun OptionDropdown(
    title: String,
    options: List<IntOption>,
    selected: Int,
    onSelect: (Int) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.value == selected }?.label ?: "$selected"
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Box {
            TextButton(onClick = { expanded = true }) { Text(current) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { opt ->
                    DropdownMenuItem(
                        text = { Text(opt.label) },
                        onClick = { onSelect(opt.value); expanded = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryIntervalRow(s: Settings) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as SmsForwarderApp
    val scope = rememberCoroutineScope()
    OptionDropdown(
        title = "Periodic summary SMS",
        options = listOf(
            IntOption(0, "Off"),
            IntOption(7, "Every 1 week"),
            IntOption(14, "Every 2 weeks"),
            IntOption(21, "Every 3 weeks"),
            IntOption(28, "Every 4 weeks")
        ),
        selected = s.summaryIntervalDays,
        onSelect = { v ->
            scope.launch { app.settings.update { it.copy(summaryIntervalDays = v) } }
        }
    )
}

@Composable
private fun WarningChannelsAndIntervalSection(s: Settings) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as SmsForwarderApp
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(start = 32.dp)) {
        OptionDropdown(
            title = "Repeat warning every",
            options = listOf(
                IntOption(0, "Off"),
                IntOption(15, "15 min"),
                IntOption(30, "30 min"),
                IntOption(60, "60 min"),
                IntOption(120, "120 min")
            ),
            selected = s.warnIntervalMinutes,
            onSelect = { v ->
                scope.launch { app.settings.update { it.copy(warnIntervalMinutes = v) } }
            }
        )
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(checked = s.warnSound, onCheckedChange = { v ->
                scope.launch { app.settings.update { it.copy(warnSound = v) } }
            })
            Text("  Sound")
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(checked = s.warnFlashlight, onCheckedChange = { v ->
                scope.launch { app.settings.update { it.copy(warnFlashlight = v) } }
            })
            Text("  Flashlight")
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(checked = s.warnFullscreen, onCheckedChange = { v ->
                scope.launch { app.settings.update { it.copy(warnFullscreen = v) } }
            })
            Text("  Full-screen alert")
        }
    }
}

@Composable
private fun LogScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as SmsForwarderApp
    val entries by app.database.forwardLog().recent()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.US) }
    LazyColumn(Modifier.fillMaxSize()) {
        items(entries) { e ->
            ListItem(
                headlineContent = { Text("${e.status} → ${e.destination.ifBlank { "(none)" }}") },
                supportingContent = {
                    Column {
                        Text("${fmt.format(Date(e.timestamp))}  from ${e.sender}" +
                            if (e.subId >= 0) "  (SIM ${e.subId})" else "")
                        Text(e.body, maxLines = 2)
                        if (e.error != null) Text("err: ${e.error}", color = MaterialTheme.colorScheme.error)
                    }
                }
            )
            HorizontalDivider()
        }
    }
}

private suspend fun <T> awaitFuture(future: com.google.common.util.concurrent.ListenableFuture<T>): T =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        future.addListener({
            try { cont.resumeWith(Result.success(future.get())) }
            catch (t: Throwable) { cont.resumeWith(Result.failure(t)) }
        }, java.util.concurrent.Executors.newSingleThreadExecutor())
        cont.invokeOnCancellation { future.cancel(false) }
    }

private fun exportCsv(ctx: Context, all: List<ForwardLogEntry>) {
    val f = File(ctx.getExternalFilesDir(null), "forward_log.csv")
    f.bufferedWriter().use { w ->
        w.appendLine("timestamp,sender,destination,kind,status,sub_id,error,body")
        for (e in all) {
            fun esc(s: String?) = "\"" + (s ?: "").replace("\"", "\"\"") + "\""
            w.appendLine("${e.timestamp},${esc(e.sender)},${esc(e.destination)},${e.kind},${e.status},${e.subId},${esc(e.error)},${esc(e.body)}")
        }
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(
        ctx, "${ctx.packageName}.fileprovider", f
    )
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    ctx.startActivity(Intent.createChooser(send, "Export log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun shareCrashLog(ctx: Context) {
    val f = com.smsforwarder.app.util.CrashLog.file(ctx)
    if (!f.exists() || f.length() == 0L) {
        android.widget.Toast.makeText(ctx, "No crashes logged.", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(
        ctx, "${ctx.packageName}.fileprovider", f
    )
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "SMS Forwarder crash log")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    ctx.startActivity(Intent.createChooser(send, "Share crash log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
