package app.stronger.ui.exercises

import app.stronger.ui.components.ReadyBadge
import app.stronger.data.readyToProgress
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stronger.container
import app.stronger.data.rirLabel
import app.stronger.ui.components.SetLabels
import app.stronger.ui.components.SetSummaryRow
import app.stronger.data.AppSettings
import app.stronger.data.BodyPart
import app.stronger.data.Equipment
import app.stronger.data.SessionExercise
import app.stronger.data.SessionSet
import app.stronger.data.Trend
import app.stronger.data.progressStatus
import app.stronger.data.repTarget
import app.stronger.data.sessionScore
import app.stronger.data.isAssisted
import app.stronger.data.latestBodyWeightKg
import app.stronger.data.strengthKg
import app.stronger.data.canCountPlates
import app.stronger.data.loadUnit
import app.stronger.data.machineInUse
import app.stronger.data.targetFor
import app.stronger.ui.plural
import app.stronger.ui.workout.TargetsSheet
import app.stronger.data.focus
import app.stronger.data.metricSet
import app.stronger.data.ExerciseEntity
import app.stronger.data.ExerciseUsage
import app.stronger.data.SetType
import app.stronger.data.SetWithWorkout
import app.stronger.data.TrackingType
import app.stronger.data.WeightUnit
import app.stronger.ui.Nav
import app.stronger.ui.charts.ChartPoint
import app.stronger.ui.charts.LineChart
import app.stronger.ui.clean
import app.stronger.ui.components.EmptyState
import app.stronger.ui.components.ExerciseAvatar
import app.stronger.ui.components.HSpace
import app.stronger.ui.components.Stat
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatDate
import app.stronger.ui.formatSeconds
import app.stronger.ui.formatSet
import app.stronger.ui.formatWeightWithUnit
import app.stronger.ui.formatOneRm
import app.stronger.ui.fromKg
import app.stronger.ui.relativeDay
import kotlinx.coroutines.launch

private enum class Sort(val label: String) { NAME("Name"), FREQUENCY("Most performed"), RECENT("Recently performed") }

@Composable
fun ExercisesScreen(nav: Nav) {
    val c = LocalContext.current.container
    val exercises by c.repo.exercises.collectAsStateWithLifecycle(emptyList())
    val usage by c.repo.exerciseUsage.collectAsStateWithLifecycle(emptyList<ExerciseUsage>())
    var query by rememberSaveable { mutableStateOf("") }
    var part by remember { mutableStateOf<BodyPart?>(null) }
    var sort by rememberSaveable { mutableStateOf(Sort.NAME) }
    var sortMenu by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()
    val fabExpanded by remember { derivedStateOf { listState.firstVisibleItemIndex < 2 } }

    val usageById = remember(usage) { usage.associateBy { it.exerciseId } }
    val shown = remember(exercises, query, part, sort, usageById) {
        val f = exercises.filtered(query, part)
        when (sort) {
            Sort.NAME -> f
            Sort.FREQUENCY -> f.sortedByDescending { usageById[it.id]?.workouts ?: 0 }
            Sort.RECENT -> f.sortedByDescending { usageById[it.id]?.lastAt ?: 0 }
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Exercises") },
                actions = {
                    Box {
                        IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            Sort.entries.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(s.label) },
                                    trailingIcon = { if (s == sort) Icon(Icons.Filled.Check, null) },
                                    onClick = { sort = s; sortMenu = false },
                                )
                            }
                        }
                    }
                },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                expanded = fabExpanded,
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("New exercise") },
            )
        },
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = 96.dp),
        ) {
            item { SearchField(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            item { BodyPartChips(part, { part = it }, Modifier.padding(vertical = 8.dp)) }
            if (shown.isEmpty()) {
                item {
                    EmptyState(Icons.Outlined.SearchOff, "No matches", "Try another search, or create it as a custom exercise.") {
                        TextButton(onClick = { creating = true }) { Text("Create \"${query.trim()}\"") }
                    }
                }
            }
            val grouped = sort == Sort.NAME
            var lastLetter: Char? = null
            shown.forEach { e ->
                val letter = e.name.firstOrNull()?.uppercaseChar()?.let { if (it.isLetter()) it else '#' } ?: '#'
                if (grouped && letter != lastLetter) {
                    lastLetter = letter
                    stickyHeader(key = "h$letter") {
                        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                letter.toString(), style = MaterialTheme.typography.titleMediumEmphasized,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                item(key = e.id) {
                    val u = usageById[e.id]
                    ListItem(
                        onClick = { nav.exercise(e.id) },
                        leadingContent = { ExerciseAvatar(e.name, e.bodyPart) },
                        supportingContent = {
                            Text(
                                if (sort == Sort.RECENT && u != null) "${e.bodyPart.label} · ${u.lastAt.relativeDay()}"
                                else "${e.bodyPart.label} · ${e.equipment.label}"
                            )
                        },
                        trailingContent = { if (u != null) Text(u.workouts.toString(), style = MaterialTheme.typography.labelLarge) },
                        modifier = Modifier.animateItem().padding(horizontal = 8.dp),
                    ) { Text(e.name) }
                }
            }
        }
    }

    if (creating) {
        ExerciseEditorSheet(
            initial = null, initialName = query,
            onDismiss = { creating = false },
            onSave = { e -> scope.launch { val id = c.repo.createExercise(e); creating = false; nav.exercise(id) } },
        )
    }
}

// ---------------- Detail ----------------

/** The step filter's "all steps" choice; step ids start at 1. */
private const val ALL_STEPS = 0L

/** Chips to see one step's history, records and chart, or all steps together. */
@Composable
private fun StepFilterRow(steps: List<app.stronger.data.ProgressionEntity>, selected: Long, currentId: Long?, onPick: (Long) -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { androidx.compose.material3.FilterChip(selected = selected == ALL_STEPS, onClick = { onPick(ALL_STEPS) }, label = { Text("All steps") }) }
        items(steps, key = { it.id }) { p ->
            androidx.compose.material3.FilterChip(
                selected = selected == p.id, onClick = { onPick(p.id) },
                label = { Text(if (p.id == currentId) "${p.name} (now)" else p.name, maxLines = 1) },
            )
        }
    }
}

/** The machine filter's "in kg" choice; machine ids are never 0. */
private const val IN_KG = 0L

/** Chips to see the sets done on one machine, or those in kg: their numbers don't compare. */
@Composable
private fun MachineFilterRow(machines: List<app.stronger.data.MachineEntity>, showKg: Boolean, unit: WeightUnit, selected: Long, currentId: Long?, onPick: (Long) -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showKg) item { androidx.compose.material3.FilterChip(selected = selected == IN_KG, onClick = { onPick(IN_KG) }, label = { Text("In ${unit.label}") }) }
        items(machines, key = { it.id }) { m ->
            androidx.compose.material3.FilterChip(
                selected = selected == m.id, onClick = { onPick(m.id) },
                label = { Text(if (m.id == currentId) "${m.name} (now)" else m.name, maxLines = 1) },
            )
        }
    }
}

private data class ExerciseSession(val workoutId: Long, val startedAt: Long, val name: String, val sets: List<app.stronger.data.SetEntity>)

private enum class Metric(val label: String) {
    ONE_RM("Est. 1RM"), WEIGHT("Max weight"), ASSIST("Least assist"), VOLUME("Volume"), REPS("Max reps"),
    TOTAL_REPS("Total reps"), STRAIGHT("Unbroken reps"), TIME("Longest"), DISTANCE("Distance");

    /** Charted in kg (or plates, on a machine), so shown in the display unit. */
    val isKg get() = this == ONE_RM || this == WEIGHT || this == ASSIST || this == VOLUME
}

/**
 * Unbroken reps shows once the exercise has been rest-paused, to track working toward no pauses.
 * Assisted lifts chart least assistance and reps (less help is progress), plus est. 1RM of the load
 * moved once there's a body weight (see [movedKg]), which plates have no answer to; assistance isn't volume.
 */
private fun metricsFor(e: ExerciseEntity, restPaused: Boolean, bodyKg: Double?, unit: WeightUnit) = when (e.tracking) {
    TrackingType.WEIGHT_REPS if e.isAssisted -> listOfNotNull(Metric.ONE_RM.takeIf { bodyKg != null && unit != WeightUnit.PLATES }, Metric.ASSIST, Metric.REPS)
    TrackingType.WEIGHT_REPS -> listOf(Metric.ONE_RM, Metric.WEIGHT, Metric.VOLUME) + if (restPaused) listOf(Metric.STRAIGHT) else emptyList()
    TrackingType.REPS -> listOf(Metric.REPS, Metric.TOTAL_REPS)
    TrackingType.DURATION -> listOf(Metric.TIME)
    TrackingType.DISTANCE_DURATION -> listOf(Metric.DISTANCE, Metric.TIME)
}

/** A session's value for [m]; null when it has nothing to show (no weighed assisted set). */
private fun ExerciseSession.value(m: Metric, assisted: Boolean = false, bodyKg: Double? = null): Double? {
    val working = sets.filter { it.type != SetType.WARMUP }.ifEmpty { sets }
    return when (m) {
        Metric.ONE_RM -> working.maxOf { if (assisted) it.strengthKg(true, bodyKg) else it.oneRm }
        Metric.WEIGHT -> working.maxOf { it.load ?: 0.0 }
        Metric.ASSIST -> working.filter { (it.reps ?: 0) > 0 }.mapNotNull { it.load }.minOrNull()
        Metric.VOLUME -> working.sumOf { if (it.type != SetType.WARMUP) it.loadVolume else 0.0 }
        Metric.TOTAL_REPS -> working.sumOf { it.reps ?: 0 }.toDouble()
        Metric.REPS, Metric.STRAIGHT -> working.maxOf { it.straightReps.toDouble() }
        Metric.TIME -> working.maxOf { (it.seconds ?: 0).toDouble() }
        Metric.DISTANCE -> working.sumOf { it.distanceKm ?: 0.0 }
    }
}

private fun Metric.format(v: Double, unit: WeightUnit): String = when (this) {
    Metric.ONE_RM -> "${formatOneRm(v, unit)} ${unit.label}"
    Metric.WEIGHT, Metric.ASSIST -> formatWeightWithUnit(v, unit)
    Metric.VOLUME -> "${app.stronger.ui.formatCompact(unit.fromKg(v))} ${unit.label}"
    Metric.TOTAL_REPS -> "${v.toInt()} reps"
    Metric.REPS, Metric.STRAIGHT -> "${v.toInt()} reps"
    Metric.TIME -> formatSeconds(v.toInt())
    Metric.DISTANCE -> "${v.clean()} km"
}

@Composable
fun ExerciseDetailScreen(id: Long, nav: Nav) {
    val c = LocalContext.current.container
    val exercise by remember(id) { c.repo.exercise(id) }.collectAsStateWithLifecycle(null)
    val rows by remember(id) { c.repo.exerciseSets(id) }.collectAsStateWithLifecycle(emptyList<SetWithWorkout>())
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val measurements by c.repo.measurements.collectAsStateWithLifecycle(emptyList())
    val bodyKg = remember(measurements) { latestBodyWeightKg(measurements) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val e = exercise ?: return
    val allSessions = remember(rows) {
        rows.groupBy { it.set.workoutId }.map { (wid, r) -> ExerciseSession(wid, r.first().startedAt, r.first().workoutName, r.map { it.set }) }
    }
    val allSteps by c.repo.progressions.collectAsStateWithLifecycle(emptyList())
    val steps = remember(allSteps, id) { allSteps.filter { it.exerciseId == id } }
    // Steps worth filtering by: those you can pick, and removed ones that still have workouts.
    val filterSteps = remember(steps, rows) {
        val used = rows.mapNotNull { it.set.progressionId }.toSet()
        steps.filter { !it.isArchived || it.id in used }.sortedBy { it.position }
    }
    var chosenStep by rememberSaveable(id) { mutableStateOf<Long?>(null) }
    // Until you pick, history follows the step you're on: comparing across steps would look like a collapse.
    val stepFilter = chosenStep?.takeIf { it == ALL_STEPS || filterSteps.any { s -> s.id == it } }
        ?: e.currentProgressionId?.takeIf { cur -> filterSteps.any { it.id == cur } } ?: ALL_STEPS
    val machineIndex by c.repo.machineIndex.collectAsStateWithLifecycle(emptyMap())
    // Machines with sets of this exercise, and the one it's on now. Without any, everything is in kg as ever.
    val filterMachines = remember(rows, machineIndex, e.machineInUse) {
        (rows.mapNotNull { it.set.machineId } + listOfNotNull(e.machineInUse)).distinct().mapNotNull(machineIndex::get).sortedBy { it.name.lowercase() }
    }
    var chosenMachine by rememberSaveable(id) { mutableStateOf<Long?>(null) }
    val machineFilter = chosenMachine?.takeIf { it == IN_KG || filterMachines.any { m -> m.id == it } }
        ?: e.machineInUse?.takeIf { cur -> filterMachines.any { it.id == cur } } ?: IN_KG
    // What the shown sets are measured in.
    val unit = if (machineFilter == IN_KG) settings.unit else WeightUnit.PLATES
    var machineSheet by remember { mutableStateOf(false) }
    val sessions = remember(allSessions, stepFilter, machineFilter) {
        val here = allSessions.mapNotNull { s -> s.copy(sets = s.sets.filter { (it.machineId ?: IN_KG) == machineFilter }).takeIf { it.sets.isNotEmpty() } }
        if (stepFilter == ALL_STEPS) here
        else here.mapNotNull { s -> s.copy(sets = s.sets.filter { it.progressionId == stepFilter }).takeIf { it.sets.isNotEmpty() } }
    }
    val unlabelled = remember(rows) { rows.filter { it.set.progressionId == null }.map { it.set.workoutId }.distinct().size }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(e.name, maxLines = 1) },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { editing = true }) { Icon(Icons.Filled.Edit, "Edit exercise") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (canCountPlates(e)) DropdownMenuItem(
                                text = { Text("Count plates") },
                                leadingIcon = { Icon(Icons.Outlined.FitnessCenter, null) },
                                onClick = { menu = false; machineSheet = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete exercise", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; confirmDelete = true },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = tab) {
                listOf("Summary", "History", "Records").forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                }
            }
            if (filterSteps.isNotEmpty()) {
                StepFilterRow(filterSteps, stepFilter, currentId = e.currentProgressionId, onPick = { chosenStep = it })
            }
            if (filterMachines.isNotEmpty()) {
                MachineFilterRow(
                    filterMachines, showKg = e.machineInUse == null || rows.any { it.set.machineId == null }, settings.unit, machineFilter,
                    currentId = e.machineInUse, onPick = { chosenMachine = it },
                )
            }
            val stepNames = remember(steps) { steps.associate { it.id to it.name } }
            when (tab) {
                0 -> SummaryTab(e, sessions, unit, bodyKg, onSaveExercise = { scope.launch { c.repo.updateExercise(it) } }) {
                    ProgressionsCard(
                        e, steps, unlabelled,
                        onPick = { step -> chosenStep = null; scope.launch { c.repo.setCurrentProgression(e.id, step) } },
                        onAdd = { name, notes, start, advance -> scope.launch { c.repo.addProgression(e.id, name, notes, start, advance) } },
                        onSave = { scope.launch { c.repo.saveProgressions(it) } },
                        onRemove = { p -> scope.launch { c.repo.removeProgression(p.id) } },
                        onLabelHistory = { step -> scope.launch { c.repo.assignHistory(e.id, step) } },
                    )
                }
                1 -> HistoryTab(e, sessions, settings, nav, stepNames.takeIf { stepFilter == ALL_STEPS }.orEmpty())
                else -> RecordsTab(e, sessions, unit, settings)
            }
        }
    }

    if (machineSheet) app.stronger.ui.workout.MachineSheet(
        e.name, e.machineInUse, settings.unit, note = "Your next workout starts on the one you pick.",
        onPick = { m -> chosenMachine = null; scope.launch { c.repo.setCurrentMachine(e.id, m) } },
        onDismiss = { machineSheet = false },
    )
    if (editing) {
        ExerciseEditorSheet(
            initial = e, hasHistory = rows.isNotEmpty(), onDismiss = { editing = false },
            onSave = { updated -> scope.launch { c.repo.updateExercise(updated); editing = false } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${e.name}?") },
            text = { Text("It disappears from your exercise list. Workouts that used it keep their history.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { c.repo.archiveExercise(e.id); nav.back() }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SummaryTab(
    e: ExerciseEntity, sessions: List<ExerciseSession>, unit: WeightUnit, bodyKg: Double?, onSaveExercise: (ExerciseEntity) -> Unit,
    progression: @Composable () -> Unit,
) {
    val metrics = metricsFor(e, sessions.any { s -> s.sets.any { it.pauseReps.isNotEmpty() } }, bodyKg, unit)
    var targets by remember { mutableStateOf(false) }
    if (targets) TargetsSheet(e, unit, onSave = { targets = false; onSaveExercise(it) }, onDismiss = { targets = false })
    var focusSheet by remember { mutableStateOf(false) }
    if (focusSheet) app.stronger.ui.components.FocusPickerSheet(e, onSave = { onSaveExercise(e.copy(focusMetrics = it)) }, onDismiss = { focusSheet = false })
    var metric by remember(e.tracking, e.equipment, metrics) { mutableStateOf(metrics.first()) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExerciseAvatar(e.name, e.bodyPart, size = 72.dp)
                HSpace(16.dp)
                Column {
                    Text(e.name, style = MaterialTheme.typography.headlineSmallEmphasized)
                    Text(
                        "${e.bodyPart.label} · ${e.equipment.label}", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (e.notes.isNotBlank()) item {
            Text(e.notes, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { progression() }
        item {
            val recent = sessions.sortedByDescending { it.startedAt }
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, onClick = { focusSheet = true }) {
                Column(Modifier.padding(16.dp).fillMaxWidth()) {
                    Text("Focus metrics", style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(
                        if (recent.isEmpty()) "Tap to choose what to track" else "Last session, against the one before · tap to change",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val readings = app.stronger.data.focusReadings(
                        e.focus,
                        recent.getOrNull(0)?.sets?.map { it.metricSet() }.orEmpty(),
                        recent.getOrNull(1)?.sets?.map { it.metricSet() },
                    )
                    if (readings.isEmpty()) Text("None", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                    else app.stronger.ui.components.FocusChips(readings, unit, Modifier.padding(top = 8.dp))
                }
            }
        }
        if (e.tracking != TrackingType.DISTANCE_DURATION) item { ProgressCard(e, sessions, unit, bodyKg) { targets = true } }
        if (sessions.isEmpty()) {
            item { EmptyState(Icons.Outlined.FitnessCenter, "Not done yet", "Log this exercise in a workout and your progress shows up here.") }
            return@LazyColumn
        }
        item {
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp)) {
                    if (metrics.size > 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween), modifier = Modifier.fillMaxWidth()) {
                            metrics.forEachIndexed { i, m ->
                                ToggleButton(
                                    checked = metric == m,
                                    onCheckedChange = { metric = m },
                                    shapes = when (i) {
                                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        metrics.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                    },
                                    modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                                ) { Text(m.label, maxLines = 1) }
                            }
                        }
                        VSpace(12.dp)
                    }
                    val asc = sessions.sortedBy { it.startedAt }.takeLast(40)
                    val pts = asc.mapNotNull { s -> s.value(metric, e.isAssisted, bodyKg)?.let { v -> ChartPoint(s.startedAt, v, metric.format(v, unit)) } }
                    val toDisplay: (Double) -> Double = { if (metric.isKg) unit.fromKg(it) else it }
                    Text(metric.label, style = MaterialTheme.typography.titleMediumEmphasized)
                    Text("Last ${asc.size} workouts", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    VSpace(8.dp)
                    LineChart(
                        points = pts.map { it.copy(y = toDisplay(it.y)) },
                        formatY = { if (metric == Metric.TIME) formatSeconds(it.toInt()) else app.stronger.ui.formatCompact(it) },
                        formatX = { it.formatDate("MMM d") },
                    )
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.padding(20.dp).fillMaxWidth()) {
                    Stat(sessions.size.toString(), "Workouts", Modifier.weight(1f))
                    Stat(sessions.sumOf { it.sets.size }.toString(), "Sets", Modifier.weight(1f))
                    Stat(sessions.first().startedAt.relativeDay(), "Last done", Modifier.weight(1.3f))
                }
            }
        }
    }
}

/** Plateau status, rep targets and what to aim for next time. */
@Composable
private fun ProgressCard(e: ExerciseEntity, sessions: List<ExerciseSession>, unit: WeightUnit, bodyKg: Double?, onEditTargets: () -> Unit) {
    val status = remember(sessions, e, bodyKg) { progressStatus(sessions.map { it.startedAt to sessionScore(it.sets, e.tracking, e.isAssisted, bodyKg) }) }
    val target = e.repTarget(unit)
    val next = remember(sessions, e, unit) {
        val last = sessions.firstOrNull() ?: return@remember null
        val ex = SessionExercise(key = 0, exerciseId = e.id, sets = last.sets.map { SessionSet(key = 0, type = it.type) }, machineId = last.sets.first().machineId)
        ex.sets.indices.mapNotNull { targetFor(ex, it, last.sets, e, unit) }.takeIf { it.isNotEmpty() }
    }
    val canTarget = e.tracking == TrackingType.WEIGHT_REPS || e.tracking == TrackingType.REPS
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(20.dp).fillMaxWidth()) {
            Text("Progress", style = MaterialTheme.typography.titleMediumEmphasized)
            VSpace(8.dp)
            val (headline, detail, color) = when (status?.trend) {
                null if e.isAssisted && bodyKg == null -> Triple(
                    "Needs your body weight",
                    "Log your body weight on the Profile tab, and progress on assisted lifts shows up here.",
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
                null -> Triple(
                    "Not enough recent data",
                    "After four sessions within ten weeks, you'll see here whether this lift is still moving.",
                    MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Trend.PROGRESSING -> Triple(
                    "Progressing",
                    if (status.sessionsSinceBest == 0) "New best last session." else "Best was ${plural(status.sessionsSinceBest, "session")} ago.",
                    MaterialTheme.colorScheme.primary,
                )
                Trend.STALLED -> Triple(
                    "Stalled",
                    "No new best in ${status.sessionsSinceBest} sessions. Try taking about 10% off and building back up, changing the rep range, or a similar variation for a few weeks.",
                    MaterialTheme.colorScheme.tertiary,
                )
                Trend.REGRESSING -> Triple(
                    "Going backwards",
                    "Your last two sessions were well under your best. That's usually fatigue, sleep or food rather than this exercise; a lighter week tends to fix it.",
                    MaterialTheme.colorScheme.error,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    when (status?.trend) {
                        Trend.PROGRESSING -> Icons.AutoMirrored.Filled.TrendingUp
                        Trend.STALLED -> Icons.AutoMirrored.Filled.TrendingFlat
                        Trend.REGRESSING -> Icons.AutoMirrored.Filled.TrendingDown
                        null -> Icons.Filled.HourglassEmpty
                    },
                    null, tint = color,
                )
                HSpace(8.dp)
                Text(headline, style = MaterialTheme.typography.titleSmallEmphasized, color = color)
            }
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (remember(sessions, e, unit) { readyToProgress(sessions.firstOrNull()?.sets, e, unit) }) {
                VSpace(12.dp)
                ReadyBadge(null)
                Text(
                    when {
                        e.tracking == TrackingType.DURATION -> "You hit every goal last session. Aim longer next time, or move to a harder variation."
                        e.tracking == TrackingType.REPS -> "You hit every goal last session. Add reps or load next time, or move to a harder variation."
                        e.isAssisted -> "You hit every goal last session. Use less assistance next time."
                        unit == WeightUnit.PLATES -> "You hit every goal last session. Add a plate next time."
                        else -> "You hit every goal last session. Go heavier next time."
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (canTarget) {
                VSpace(16.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Rep targets", style = MaterialTheme.typography.titleSmallEmphasized)
                        Text(
                            when {
                                target == null -> "Off. Set a rep range and Stronger suggests the weight and reps for every set."
                                e.tracking == TrackingType.REPS -> "${target.min}–${target.max} reps"
                                else -> "${target.min}–${target.max} reps, then ${formatWeightWithUnit(target.incrementKg, unit)} ${if (e.equipment == Equipment.ASSISTED_BODYWEIGHT) "less assistance" else "more"}"
                            },
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onEditTargets) { Text(if (target == null) "Set" else "Edit") }
                }
                if (next != null) {
                    VSpace(8.dp)
                    Text("Next time", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        next.joinToString("  ·  ") { formatSet(it, e.tracking, unit) },
                        style = MaterialTheme.typography.titleMediumEmphasized, color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryTab(e: ExerciseEntity, sessions: List<ExerciseSession>, settings: AppSettings, nav: Nav, stepNames: Map<Long, String> = emptyMap()) {
    if (sessions.isEmpty()) {
        EmptyState(Icons.Outlined.FitnessCenter, "No history yet", "Every set you log for ${e.name} lands here.")
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(sessions, key = { it.workoutId }) { s ->
            Surface(
                onClick = { nav.workout(s.workoutId) },
                shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(Modifier.padding(16.dp).fillMaxWidth()) {
                    Text(s.name, style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(s.startedAt.formatDate("EEE, MMM d, yyyy"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val stepsDone = s.sets.mapNotNull { it.progressionId }.distinct().mapNotNull { stepNames[it] }
                    if (stepsDone.isNotEmpty()) {
                        Text(stepsDone.joinToString(", "), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    s.sets.first().exerciseNote.takeIf { it.isNotBlank() }?.let { note ->
                        VSpace(8.dp)
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.tertiaryContainer)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Outlined.StickyNote2, null, Modifier.padding(end = 8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
                            Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                        }
                    }
                    VSpace(8.dp)
                    val labels = SetLabels()
                    s.sets.forEach { set ->
                        SetSummaryRow(
                            label = labels.next(set.type),
                            text = formatSet(set, e.tracking, settings.unit) + (set.rir?.let { " · ${rirLabel(it)}" } ?: ""),
                            oneRm = if (e.tracking == TrackingType.WEIGHT_REPS && !e.isAssisted && set.oneRm > 0) formatOneRm(set.oneRm, set.loadUnit(settings.unit)) else null,
                            record = if (set.prMask != 0) "Record" else null,
                            verticalPadding = 2.dp,
                            labelModifier = Modifier.padding(end = 12.dp).size(width = 20.dp, height = 20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordsTab(e: ExerciseEntity, sessions: List<ExerciseSession>, unit: WeightUnit, settings: AppSettings) {
    val all = sessions.flatMap { s -> s.sets.map { s to it } }.filter { it.second.type != SetType.WARMUP }
    if (all.isEmpty()) {
        EmptyState(Icons.Filled.EmojiEvents, "No records yet", "Your personal bests for ${e.name} will show up after your first workout with it.")
        return
    }
    val inPlates = unit == WeightUnit.PLATES
    data class Rec(val title: String, val value: String, val date: Long)
    val records = buildList {
        when (e.tracking) {
            TrackingType.WEIGHT_REPS if e.isAssisted -> {
                all.filter { (it.second.reps ?: 0) > 0 && it.second.load != null }.minByOrNull { it.second.load!! }
                    ?.let { (s, set) -> add(Rec("Least assistance", formatWeightWithUnit(set.load ?: 0.0, unit), s.startedAt)) }
                all.maxByOrNull { it.second.straightReps }?.let { (s, set) -> add(Rec("Max reps", formatSet(set, e.tracking, settings.unit), s.startedAt)) }
            }
            TrackingType.WEIGHT_REPS -> {
                all.maxByOrNull { it.second.oneRm }?.let { (s, set) -> add(Rec("Estimated 1RM", "${formatOneRm(set.oneRm, unit)} ${unit.label}", s.startedAt)) }
                all.filter { (it.second.reps ?: 0) > 0 }.maxByOrNull { it.second.load ?: 0.0 }?.let { (s, set) -> add(Rec(if (inPlates) "Most plates" else "Max weight", formatWeightWithUnit(set.load ?: 0.0, unit), s.startedAt)) }
                all.maxByOrNull { it.second.loadVolume }?.let { (s, set) -> add(Rec("Best set", formatSet(set, e.tracking, settings.unit), s.startedAt)) }
                sessions.maxByOrNull { it.value(Metric.VOLUME)!! }?.let { s -> add(Rec("Best workout volume", Metric.VOLUME.format(s.value(Metric.VOLUME)!!, unit), s.startedAt)) }
            }
            TrackingType.REPS -> {
                all.maxByOrNull { it.second.straightReps }?.let { (s, set) -> add(Rec("Max reps", "${set.straightReps} reps", s.startedAt)) }
                sessions.maxByOrNull { it.value(Metric.TOTAL_REPS)!! }?.let { s -> add(Rec("Most reps in a workout", Metric.TOTAL_REPS.format(s.value(Metric.TOTAL_REPS)!!, unit), s.startedAt)) }
            }
            TrackingType.DURATION -> all.maxByOrNull { it.second.seconds ?: 0 }?.let { (s, set) -> add(Rec("Longest", formatSeconds(set.seconds ?: 0), s.startedAt)) }
            TrackingType.DISTANCE_DURATION -> {
                all.maxByOrNull { it.second.distanceKm ?: 0.0 }?.let { (s, set) -> add(Rec("Longest distance", "${(set.distanceKm ?: 0.0).clean()} km", s.startedAt)) }
                all.maxByOrNull { it.second.seconds ?: 0 }?.let { (s, set) -> add(Rec("Longest time", formatSeconds(set.seconds ?: 0), s.startedAt)) }
            }
        }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(records) { r ->
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                Row(Modifier.padding(20.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onTertiaryContainer)
                        Text(r.value, style = MaterialTheme.typography.headlineSmallEmphasized, color = MaterialTheme.colorScheme.onTertiaryContainer)
                    }
                    Text(r.date.formatDate("MMM d, yyyy"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                }
            }
        }
        if (e.tracking == TrackingType.WEIGHT_REPS) {
            item {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Rep records", style = MaterialTheme.typography.titleMediumEmphasized)
                        Text(
                            if (e.isAssisted) "Least assistance you've needed for each rep count" else if (inPlates) "Most plates you've moved for each rep count" else "Heaviest weight you've moved for each rep count",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        VSpace(8.dp)
                        (1..12).forEach { reps ->
                            val reached = all.filter { it.second.straightReps >= reps }
                            val best = if (e.isAssisted) reached.filter { it.second.load != null }.minByOrNull { it.second.load!! }
                                else reached.maxByOrNull { it.second.load ?: 0.0 }?.takeIf { (it.second.load ?: 0.0) > 0 }
                            if (best != null) {
                                Row(Modifier.padding(vertical = 4.dp)) {
                                    Text("$reps RM", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                    Text(formatWeightWithUnit(best.second.load ?: 0.0, unit), style = MaterialTheme.typography.titleSmallEmphasized)
                                    Text("  " + best.first.startedAt.formatDate("MMM d"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
