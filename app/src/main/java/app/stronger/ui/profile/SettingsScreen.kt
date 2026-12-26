package app.stronger.ui.profile

import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModel
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stronger.container
import app.stronger.data.AppSettings
import app.stronger.data.BackupManager
import app.stronger.data.DefaultKgPlates
import app.stronger.data.DefaultLbPlates
import app.stronger.data.WeightUnit
import app.stronger.data.withUnit
import app.stronger.health.HealthSync
import app.stronger.ui.Nav
import app.stronger.ui.clean
import app.stronger.ui.components.SectionHeader
import app.stronger.ui.formatClock
import app.stronger.ui.fromKg
import app.stronger.ui.plural
import app.stronger.ui.rememberNow
import app.stronger.ui.toKg
import app.stronger.ui.workout.RestPickerSheet
import app.stronger.update.UpdateState
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val kgPlates = DefaultKgPlates + 0.5
private val lbPlates = DefaultLbPlates

private typealias Update = ((AppSettings) -> AppSettings) -> Unit

/** The dialogs and sheets the settings rows open, and the work in progress they report. Kept when the phone turns. */
private class SettingsUi : ViewModel() {
    var restSheet by mutableStateOf(false)
    var barDialog by mutableStateOf(false)
    var sourceDialog by mutableStateOf(false)
    var busy by mutableStateOf<String?>(null)
    var message by mutableStateOf<Pair<String, String>?>(null)
    var pendingRestore by mutableStateOf<Uri?>(null)
    var aboutSheet by mutableStateOf(false)
    var changelogSheet by mutableStateOf(false)

    /** Runs [work] to its end even if you leave the screen, showing [busy] and then the title and text it returns. */
    fun run(scope: CoroutineScope, busy: String, failed: String, unknown: String, work: suspend () -> Pair<String, String>) {
        scope.launch {
            this@SettingsUi.busy = busy
            message = runCatching { work() }.getOrElse { failed to (it.message ?: unknown) }
            this@SettingsUi.busy = null
        }
    }
}

@Composable
fun SettingsScreen(nav: Nav) {
    val context = LocalContext.current
    val c = context.container
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val scope = rememberCoroutineScope()
    val ui = viewModel { SettingsUi() }
    val cloudStatus by c.cloud.status.collectAsStateWithLifecycle()
    val now = rememberNow(30_000)
    val granted by c.health.granted.collectAsStateWithLifecycle()
    val updateState by c.updater.state.collectAsStateWithLifecycle()
    val updateSettings: Update = { f -> scope.launch { c.settings.update(f) } }
    val connectHealth = rememberHealthConnect { ok ->
        if (!ok) ui.message = "No access given" to "Stronger can't sync without Health Connect access. If the dialog didn't appear, allow Stronger in Health Connect's app permissions."
    }

    val files = context.applicationContext.contentResolver
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        ui.run(c.scope, "Backing up…", "Backup failed", "Couldn't write the file.") {
            val json = withContext(Dispatchers.Default) { BackupManager(c.repo).export() }
            // "wt" empties the file first: writing over a longer one could leave its end behind.
            withContext(Dispatchers.IO) { files.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) } }
            "Backup saved" to "Everything's in that file. Restore it from here on any phone."
        }
    }
    val restoreBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> ui.pendingRestore = uri }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            workoutSettings(settings, updateSettings, ui)
            timerSettings(settings, updateSettings)
            plateSettings(settings, updateSettings, ui)
            if (c.health.available) healthSettings(settings, updateSettings, ui, c.health, granted, connectHealth, c.scope)
            dataSettings(
                cloudStatus.summary(now), onCloud = { nav.cloudSync() },
                onBackup = { exportBackup.launch("stronger-backup-${LocalDate.now()}.json") },
                onRestore = { restoreBackup.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
            )
            aboutSettings(
                updateState, onAbout = { ui.aboutSheet = true }, onChangelog = { ui.changelogSheet = true },
                onCheck = { c.updater.checkAndUpdate() },
            )
            item(key = "version") {
                Text(
                    "Stronger v${c.updater.currentVersion}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                )
            }
        }
    }
    SettingsDialogs(settings, updateSettings, ui)
}

private fun LazyListScope.workoutSettings(settings: AppSettings, update: Update, ui: SettingsUi) = group("Workouts") {
    listOf(
        {
            Row1(Icons.Outlined.FitnessCenter, "Weight unit", null, it) {
                Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                    WeightUnit.settable.forEachIndexed { i, u ->
                        ToggleButton(
                            checked = settings.unit == u,
                            onCheckedChange = { update { s -> s.withUnit(u) } },
                            shapes = if (i == 0) ButtonGroupDefaults.connectedLeadingButtonShapes() else ButtonGroupDefaults.connectedTrailingButtonShapes(),
                        ) { Text(u.label) }
                    }
                }
            }
        },
        {
            Row1(Icons.Outlined.Timer, "Default rest", formatClock(settings.defaultRestSeconds.toLong()), it, onClick = { ui.restSheet = true })
        },
        {
            Row1(Icons.Filled.EmojiEvents, "Weekly goal", "${settings.weeklyGoal} workouts a week", it) {
                Stepper(
                    settings.weeklyGoal.toString(), "Fewer", "More",
                    onMinus = { update { s -> s.copy(weeklyGoal = (s.weeklyGoal - 1).coerceAtLeast(1)) } },
                    onPlus = { update { s -> s.copy(weeklyGoal = (s.weeklyGoal + 1).coerceAtMost(7)) } },
                )
            }
        },
        {
            Row1(Icons.Outlined.Speed, "Ask how hard each set was", "Reps left in the tank, after each working set", it) {
                Switch(settings.trackEffort, { v -> update { s -> s.copy(trackEffort = v) } })
            }
        },
        {
            Row1(Icons.Outlined.LightMode, "Keep screen on", "While a workout is open", it) {
                Switch(settings.keepScreenOn, { v -> update { s -> s.copy(keepScreenOn = v) } })
            }
        },
    )
}

private fun LazyListScope.timerSettings(settings: AppSettings, update: Update) = group("Timers") {
    listOf(
        {
            Row1(Icons.Outlined.HourglassTop, "Set timer countdown", "Time to get into position before a timed set starts", it) {
                Stepper(
                    if (settings.setCountdownSeconds == 0) "Off" else "${settings.setCountdownSeconds}s", "Shorter", "Longer",
                    onMinus = { update { s -> s.copy(setCountdownSeconds = (s.setCountdownSeconds - 1).coerceAtLeast(0)) } },
                    onPlus = { update { s -> s.copy(setCountdownSeconds = (s.setCountdownSeconds + 1).coerceAtMost(60)) } },
                )
            }
        },
        {
            Row1(Icons.Filled.EmojiEvents, "Goal grace", "Stopping a timed set this soon after its goal logs just the goal", it) {
                Stepper(
                    if (settings.goalGraceSeconds == 0) "Off" else "${settings.goalGraceSeconds}s", "Shorter", "Longer",
                    onMinus = { update { s -> s.copy(goalGraceSeconds = (s.goalGraceSeconds - 1).coerceAtLeast(0)) } },
                    onPlus = { update { s -> s.copy(goalGraceSeconds = (s.goalGraceSeconds + 1).coerceAtMost(30)) } },
                )
            }
        },
        { Row1(Icons.Outlined.Vibration, "Vibrate", null, it) { Switch(settings.timerVibrate, { v -> update { s -> s.copy(timerVibrate = v) } }) } },
        { Row1(Icons.Outlined.VolumeUp, "Sound", null, it) { Switch(settings.timerSound, { v -> update { s -> s.copy(timerSound = v) } }) } },
    )
}

private fun LazyListScope.plateSettings(settings: AppSettings, update: Update, ui: SettingsUi) = group("Plate calculator") {
    listOf(
        {
            Row1(
                Icons.Filled.Calculate, "Bar weight",
                "${settings.unit.fromKg(settings.barWeightKg).clean(1)} ${settings.unit.label}", it, onClick = { ui.barDialog = true },
            )
        },
        {
            val options = if (settings.unit == WeightUnit.KG) kgPlates else lbPlates
            ListItem(
                supportingContent = {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        options.forEach { p ->
                            val on = settings.plates.any { kotlin.math.abs(it - p) < 1e-6 }
                            FilterChip(
                                selected = on,
                                onClick = {
                                    update { s -> s.copy(plates = if (on) s.plates.filterNot { kotlin.math.abs(it - p) < 1e-6 } else (s.plates + p).sortedDescending()) }
                                },
                                label = { Text(p.clean()) },
                            )
                        }
                    }
                },
                shapes = ListItemDefaults.segmentedShapes(it.first, it.second),
                colors = segmentedColors(),
            ) { Text("Plates you have (${settings.unit.label})") }
        },
    )
}

private fun LazyListScope.healthSettings(
    settings: AppSettings, update: Update, ui: SettingsUi, health: HealthSync, granted: Set<String>,
    connectHealth: () -> Unit, scope: CoroutineScope,
) = group("Health Connect") {
    buildList<@Composable (Pair<Int, Int>) -> Unit> {
        add {
            Row1(
                Icons.Outlined.MonitorHeart, "Sync with Health Connect",
                if (settings.healthConnect) "Workouts and body weight go out; weight, cardio, steps and sleep come in" else "Off", it,
            ) {
                Switch(settings.healthConnect, { on -> if (on) connectHealth() else update { s -> s.copy(healthConnect = false) } })
            }
        }
        if (settings.healthConnect) {
            if (!granted.containsAll(health.permissions)) add {
                Row1(Icons.Outlined.MonitorHeart, "Allow more health data", "Heart rate, SpO2, HRV, calories and distance, from your band", it, onClick = connectHealth)
            }
            add {
                Row1(Icons.Outlined.Watch, "Preferred source", sourceLabel(settings.healthSource), it, onClick = { ui.sourceDialog = true })
            }
            add {
                Row1(Icons.Outlined.Sync, "Sync now", "Write every workout and pull in new measurements", it, onClick = {
                    ui.run(scope, "Syncing with Health Connect…", "Sync failed", "Health Connect didn't respond.") {
                        val r = health.syncAll()
                        "Synced" to "${plural(r.workouts, "workout")} written to Health Connect. ${plural(r.imported, "new measurement")} brought in."
                    }
                })
            }
            add {
                val context = LocalContext.current
                Row1(Icons.Outlined.Shield, "Manage access", "Choose what Stronger can read and write", it, onClick = {
                    runCatching { context.startActivity(HealthConnectClient.getHealthConnectManageDataIntent(context)) }
                })
            }
        }
    }
}

private fun LazyListScope.dataSettings(cloudSummary: String, onCloud: () -> Unit, onBackup: () -> Unit, onRestore: () -> Unit) = group("Your data") {
    listOf(
        { Row1(Icons.Outlined.CloudSync, "Cloud sync", cloudSummary, it, onClick = onCloud) },
        { Row1(Icons.Outlined.Backup, "Back up", "Save everything to a file", it, onClick = onBackup) },
        { Row1(Icons.Outlined.Restore, "Restore a backup", "Replaces everything on this phone", it, onClick = onRestore) },
    )
}

private fun LazyListScope.aboutSettings(state: UpdateState, onAbout: () -> Unit, onChangelog: () -> Unit, onCheck: () -> Unit) = group("About") {
    listOf(
        { Row1(Icons.Outlined.Info, "About Stronger", "What it is, and its website", it, onClick = onAbout) },
        { Row1(Icons.Outlined.History, "Changelog", "What's new in each version", it, onClick = onChangelog) },
        { UpdateRow(state, it, onCheck) },
    )
}

/** "Check for updates": its subtitle follows the check and download, which carry on if you leave this screen. */
@Composable
private fun UpdateRow(state: UpdateState, position: Pair<Int, Int>, onClick: () -> Unit) {
    val subtitle = when (state) {
        UpdateState.Idle -> "Look for a newer version on GitHub"
        UpdateState.Checking -> "Checking GitHub…"
        UpdateState.UpToDate -> "You're on the newest version"
        is UpdateState.Downloading -> "Downloading ${state.version}${state.progress?.let { " · ${(it * 100).toInt()}%" } ?: "…"} You can keep using the app."
        is UpdateState.ReadyToInstall -> "Stronger ${state.version} is downloaded. Tap to install."
        is UpdateState.Failed -> "${state.message} Tap to try again."
    }
    ListItem(
        onClick = onClick,
        enabled = state !is UpdateState.Checking && state !is UpdateState.Downloading,
        leadingContent = { Icon(Icons.Outlined.SystemUpdate, null) },
        supportingContent = {
            Column {
                Text(subtitle, color = if (state is UpdateState.Failed) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
                if (state is UpdateState.Downloading) {
                    val p = state.progress
                    if (p == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                    else LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                } else if (state is UpdateState.Checking) {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                }
            }
        },
        shapes = ListItemDefaults.segmentedShapes(position.first, position.second),
        colors = segmentedColors(),
    ) { Text("Check for updates") }
}

@Composable
private fun SettingsDialogs(settings: AppSettings, update: Update, ui: SettingsUi) {
    val context = LocalContext.current
    val c = context.container

    if (ui.restSheet) {
        RestPickerSheet(
            title = "Default rest", current = settings.defaultRestSeconds, allowDefault = false, defaultSeconds = settings.defaultRestSeconds,
            onPick = { v -> ui.restSheet = false; v?.let { update { s -> s.copy(defaultRestSeconds = it) } } },
            onDismiss = { ui.restSheet = false },
        )
    }
    if (ui.sourceDialog) {
        val sources by produceState(emptyList<String>()) { value = runCatching { c.health.recentSources() }.getOrDefault(emptyList()) }
        val options = listOf("", "*") + (sources + listOfNotNull(settings.healthSource.takeIf { it != "" && it != "*" })).distinct()
        AlertDialog(
            onDismissRequest = { ui.sourceDialog = false },
            title = { Text("Preferred source") },
            text = {
                Column {
                    Text(
                        "When several apps record steps, sleep or heart rate, Stronger uses this one on days it has data, and everything else otherwise.",
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp),
                    )
                    options.forEach { o ->
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = settings.healthSource == o, role = Role.RadioButton) {
                                ui.sourceDialog = false
                                c.scope.launch { c.settings.update { s -> s.copy(healthSource = o) }; c.health.recollect() }
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = settings.healthSource == o, onClick = null)
                            Text(sourceLabel(o), Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { ui.sourceDialog = false }) { Text("Close") } },
        )
    }
    if (ui.barDialog) {
        var text by remember { mutableStateOf(settings.unit.fromKg(settings.barWeightKg).clean(1)) }
        AlertDialog(
            onDismissRequest = { ui.barDialog = false },
            title = { Text("Bar weight") },
            text = {
                OutlinedTextField(
                    text, { text = it.replace(',', '.') }, singleLine = true, suffix = { Text(settings.unit.label) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    text.toDoubleOrNull()?.takeIf { it >= 0 }?.let { v -> update { s -> s.copy(barWeightKg = s.unit.toKg(v)) } }
                    ui.barDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { ui.barDialog = false }) { Text("Cancel") } },
        )
    }
    ui.pendingRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { ui.pendingRestore = null },
            title = { Text("Restore this backup?") },
            text = { Text("All workouts, templates and exercises on this phone are replaced by the ones in the backup.") },
            confirmButton = {
                TextButton(onClick = {
                    ui.pendingRestore = null
                    val files = context.applicationContext.contentResolver
                    ui.run(c.scope, "Restoring…", "Restore failed", "That file isn't a Stronger backup.") {
                        check(!c.active.isActive) { "Finish or cancel your live workout before restoring a backup." }
                        val text = withContext(Dispatchers.IO) { files.openInputStream(uri)!!.bufferedReader().use { it.readText() } }
                        val b = withContext(Dispatchers.Default) { BackupManager(c.repo).restore(text) }
                        c.health.syncInBackground()
                        "Restored" to "${plural(b.workouts.size, "workout")}, ${plural(b.templates.size, "template")} and ${plural(b.exercises.size, "exercise")} are back."
                    }
                }) { Text("Restore", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { ui.pendingRestore = null }) { Text("Cancel") } },
        )
    }
    if (ui.aboutSheet) AboutSheet(c.updater.currentVersion) { ui.aboutSheet = false }
    if (ui.changelogSheet) ChangelogSheet(c.updater.currentVersion) { ui.changelogSheet = false }
    ui.busy?.let { text ->
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LoadingIndicator(Modifier.size(48.dp))
                    Text("  $text", style = MaterialTheme.typography.bodyLarge)
                }
            },
        )
    }
    ui.message?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { ui.message = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = { TextButton(onClick = { ui.message = null }) { Text("OK") } },
        )
    }
}

/** A titled run of segmented list rows; each row gets its (index, count) for shape. */
private fun LazyListScope.group(title: String, rows: () -> List<@Composable (Pair<Int, Int>) -> Unit>) {
    item(key = "t$title") { SectionHeader(title, Modifier.padding(start = 0.dp)) }
    val list = rows()
    list.forEachIndexed { i, row -> item(key = "$title$i") { row(i to list.size) } }
}

/** A − value + control for small whole-number settings. */
@Composable
private fun Stepper(value: String, minusLabel: String, plusLabel: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onMinus) { Icon(Icons.Filled.Remove, minusLabel) }
        Text(value, style = MaterialTheme.typography.titleMediumEmphasized)
        IconButton(onClick = onPlus) { Icon(Icons.Filled.Add, plusLabel) }
    }
}

@Composable
private fun Row1(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    position: Pair<Int, Int>,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shapes = ListItemDefaults.segmentedShapes(position.first, position.second)
    val colors = segmentedColors()
    if (onClick != null) {
        ListItem(
            onClick = onClick,
            leadingContent = { Icon(icon, null) },
            supportingContent = subtitle?.let { { Text(it) } },
            trailingContent = trailing,
            shapes = shapes, colors = colors,
        ) { Text(title) }
    } else {
        ListItem(
            leadingContent = { Icon(icon, null) },
            supportingContent = subtitle?.let { { Text(it) } },
            trailingContent = trailing,
            shapes = shapes, colors = colors,
        ) { Text(title) }
    }
}

@Composable
private fun sourceLabel(source: String): String {
    val context = LocalContext.current
    return when (source) {
        "" -> "Your band or watch (automatic)"
        "*" -> "All apps, merged by Health Connect"
        else -> appName(context, source) ?: source
    }
}
