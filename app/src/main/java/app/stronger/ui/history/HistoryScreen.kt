package app.stronger.ui.history

import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import app.stronger.ui.components.Stat
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stronger.container
import app.stronger.data.rirLabel
import app.stronger.ui.components.SetLabels
import app.stronger.ui.components.SetSummaryRow
import app.stronger.data.focus
import app.stronger.data.focusReadings
import app.stronger.data.metricSet
import app.stronger.ui.components.FocusChips
import app.stronger.data.AppSettings
import app.stronger.data.countsVolume
import app.stronger.data.isAssisted
import app.stronger.data.volumeLiftedKg
import app.stronger.data.loadUnit
import app.stronger.data.on
import app.stronger.data.withMachine
import app.stronger.data.ExerciseEntity
import app.stronger.data.SetEntity
import app.stronger.data.TrackingType
import app.stronger.data.WorkoutEntity
import app.stronger.data.freshCopy
import app.stronger.ui.Nav
import app.stronger.ui.components.EmptyState
import app.stronger.ui.components.HSpace
import app.stronger.ui.components.StatRow
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatCompact
import app.stronger.ui.formatDate
import app.stronger.ui.formatDurationShort
import app.stronger.ui.formatSet
import app.stronger.ui.formatOneRm
import app.stronger.ui.fromKg
import app.stronger.ui.rememberNow
import app.stronger.ui.toLocalDate
import app.stronger.data.firstDayOfWeek
import app.stronger.data.ProgressionEntity
import app.stronger.data.withStep
import app.stronger.data.weekStart
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

data class WorkoutCardData(
    val workout: WorkoutEntity,
    val volumeKg: Double,
    val records: Int,
    /** Exercise, number of sets, best set. */
    val lines: List<Triple<ExerciseEntity?, Int, SetEntity>>,
)

fun buildCards(workouts: List<WorkoutEntity>, sets: List<SetEntity>, exercises: Map<Long, ExerciseEntity>): List<WorkoutCardData> {
    val byWorkout = sets.groupBy { it.workoutId }
    return workouts.map { w ->
        val ws = byWorkout[w.id].orEmpty()
        WorkoutCardData(
            workout = w,
            volumeKg = volumeLiftedKg(ws) { countsVolume(exercises[it]) },
            records = ws.count { it.prMask != 0 },
            lines = ws.groupBy { it.exerciseIndex }.toSortedMap().values.map { group ->
                val e = exercises[group.first().exerciseId]
                // Assisted: the least help on a set with reps, then the most reps.
                val best = if (e?.isAssisted == true) group.maxWith(compareBy<SetEntity>({ (it.reps ?: 0) > 0 }, { -(it.load ?: 0.0) }, { it.reps ?: 0 }))
                    else group.maxWith(compareBy<SetEntity>({ it.oneRm }, { it.reps ?: 0 }, { it.seconds ?: 0 }, { it.distanceKm ?: 0.0 }))
                Triple(e, group.size, best)
            },
        )
    }
}

@Composable
fun HistoryScreen(nav: Nav) {
    val c = LocalContext.current.container
    val workouts by c.repo.workouts.collectAsStateWithLifecycle(emptyList())
    val exercises by c.repo.exerciseIndex.collectAsStateWithLifecycle(emptyMap())
    val stepIndex by c.repo.progressionIndex.collectAsStateWithLifecycle(emptyMap())
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val today = rememberNow(60_000).toLocalDate()
    var month by rememberSaveable(stateSaver = YearMonthSaver) { mutableStateOf(YearMonth.from(today)) }
    var pickDay by remember { mutableStateOf<List<WorkoutEntity>>(emptyList()) }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = { LargeFlexibleTopAppBar(title = { Text("History") }, scrollBehavior = scroll) },
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = 24.dp, start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                MonthCalendar(month, { month = it }, workouts, today) { day ->
                    if (day.size == 1) nav.workout(day.first().id) else pickDay = day
                }
            }
            if (workouts.isEmpty()) {
                item {
                    EmptyState(Icons.Outlined.CalendarMonth, "No workouts yet", "Finished workouts land here.")
                }
            }
            val perMonth = workouts.groupingBy { YearMonth.from(it.startedAt.toLocalDate()) }.eachCount()
            var lastMonth: YearMonth? = null
            workouts.forEach { w ->
                val ym = YearMonth.from(w.startedAt.toLocalDate())
                if (ym != lastMonth) {
                    lastMonth = ym
                    val count = perMonth[ym] ?: 0
                    item(key = "m$ym") {
                        Row(Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
                            Text(
                                ym.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + ym.year,
                                style = MaterialTheme.typography.titleLargeEmphasized,
                            )
                            Text(
                                "  $count ${if (count == 1) "workout" else "workouts"}",
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                // Each card reads just its own workout's sets, and only once it scrolls into view.
                item(key = w.id) {
                    val card by remember(w, exercises) {
                        c.repo.workoutSets(w.id).map { buildCards(listOf(w), it, exercises).first() }.flowOn(Dispatchers.Default)
                    }.collectAsStateWithLifecycle(WorkoutCardData(w, 0.0, 0, emptyList()))
                    WorkoutCard(card, settings, stepIndex) { nav.workout(w.id) }
                }
            }
        }
    }
    if (pickDay.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { pickDay = emptyList() },
            title = { Text(pickDay.first().startedAt.formatDate("EEE, MMM d")) },
            text = {
                Column {
                    pickDay.forEach { w ->
                        TextButton(onClick = { pickDay = emptyList(); nav.workout(w.id) }, Modifier.fillMaxWidth()) {
                            Text(
                                "${w.name} · ${w.startedAt.formatDate("h:mm a")}", Modifier.fillMaxWidth(),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickDay = emptyList() }) { Text("Cancel") } },
        )
    }
}

private val YearMonthSaver = Saver<YearMonth, String>(
    save = { it.toString() },
    restore = { YearMonth.parse(it) },
)

@Composable
private fun MonthCalendar(
    month: YearMonth, onMonth: (YearMonth) -> Unit, workouts: List<WorkoutEntity>, today: LocalDate, onOpen: (List<WorkoutEntity>) -> Unit,
) {
    val byDay = remember(workouts) { workouts.groupBy { it.startedAt.toLocalDate() } }
    val first = month.atDay(1)
    val gridStart = first.weekStart()
    val weeks = ((month.atEndOfMonth().toEpochDay() - gridStart.toEpochDay()) / 7 + 1).toInt()
    val inMonth = byDay.keys.count { YearMonth.from(it) == month }
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(
                        month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + month.year,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )
                    Text(
                        if (inMonth == 1) "1 workout day" else "$inMonth workout days", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { onMonth(month.minusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                IconButton(onClick = { onMonth(month.plusMonths(1)) }, enabled = month < YearMonth.from(today)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
                }
            }
            VSpace(4.dp)
            Row {
                (0L..6L).forEach { i ->
                    Text(
                        firstDayOfWeek.plus(i).getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                        Modifier.weight(1f).padding(vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            val cookie = MaterialShapes.Cookie6Sided.toShape()
            repeat(weeks) { w ->
                Row {
                    (0..6).forEach { d ->
                        val day = gridStart.plusDays((w * 7 + d).toLong())
                        val visible = YearMonth.from(day) == month
                        val did = byDay[day]
                        Box(Modifier.weight(1f).aspectRatio(1f).padding(3.dp), contentAlignment = Alignment.Center) {
                            if (visible) {
                                val base = Modifier.fillMaxSize()
                                val m = when {
                                    did != null -> base.clip(cookie).background(MaterialTheme.colorScheme.primary)
                                        .clickable(onClickLabel = "Open") { onOpen(did.sortedByDescending { it.startedAt }) }
                                        // Colour and shape alone mark a workout day; say it too.
                                        .semantics { stateDescription = if (did.size == 1) "Workout" else "${did.size} workouts" }
                                    day == today -> base.border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    else -> base
                                }
                                Box(m, contentAlignment = Alignment.Center) {
                                    Text(
                                        day.dayOfMonth.toString(),
                                        style = if (did != null) MaterialTheme.typography.labelLargeEmphasized else MaterialTheme.typography.labelLarge,
                                        color = when {
                                            did != null -> MaterialTheme.colorScheme.onPrimary
                                            day.isAfter(today) -> MaterialTheme.colorScheme.outline
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WorkoutCard(card: WorkoutCardData, settings: AppSettings, steps: Map<Long, ProgressionEntity> = emptyMap(), onClick: () -> Unit) {
    val w = card.workout
    val unit = settings.unit
    Surface(onClick = onClick, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(w.name, style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.weight(1f))
                if (card.records > 0) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.tertiaryContainer) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.EmojiEvents, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
                            Text(
                                " ${card.records} ${if (card.records == 1) "PR" else "PRs"}",
                                style = MaterialTheme.typography.labelMediumEmphasized, color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }
            }
            Text(
                listOfNotNull(
                    w.startedAt.formatDate("EEE, MMM d"),
                    formatDurationShort(w.durationMillis).takeIf { w.durationMillis > 0 },
                    "${formatCompact(unit.fromKg(card.volumeKg))} ${unit.label}".takeIf { card.volumeKg > 0 },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            VSpace(10.dp)
            card.lines.take(8).forEach { (e, n, best) ->
                Row(Modifier.padding(vertical = 1.dp)) {
                    Text(
                        "$n × ${withStep(e?.name ?: "Exercise", best.progressionId?.let(steps::get))}", style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    HSpace(8.dp)
                    Text(
                        formatSet(best, e?.tracking ?: TrackingType.WEIGHT_REPS, unit),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (card.lines.size > 8) Text("+ ${card.lines.size - 8} more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
fun WorkoutDetailScreen(id: Long, nav: Nav) {
    val c = LocalContext.current.container
    val workout by remember(id) { c.repo.workout(id) }.collectAsStateWithLifecycle(null)
    val sets by remember(id) { c.repo.workoutSets(id) }.collectAsStateWithLifecycle(emptyList())
    val exercises by c.repo.exerciseIndex.collectAsStateWithLifecycle(emptyMap())
    val stepIndex by c.repo.progressionIndex.collectAsStateWithLifecycle(emptyMap())
    val machineIndex by c.repo.machineIndex.collectAsStateWithLifecycle(emptyMap())
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val w = workout ?: return
    val unit = settings.unit
    val groups = sets.groupBy { it.exerciseIndex }.toSortedMap().values.toList()
    val exerciseIds = sets.map { it.exerciseId }.distinct()
    val stored = w.heartRateAvg?.let { app.stronger.health.HeartDay(w.heartRateMin ?: it, it, w.heartRateMax ?: it) }
    val live by produceState<app.stronger.health.HeartDay?>(null, w.startedAt, w.endedAt, stored == null) {
        // Stored once the daily health collection has measured it; until then, ask Health Connect.
        if (stored == null) value = runCatching { c.health.heartRateDuring(w.startedAt, w.endedAt) }.getOrNull()
    }
    val heart = stored ?: live
    val lastTime by produceState(emptyMap<Long, List<SetEntity>>(), exerciseIds, w.startedAt, sets.map { it.progressionId to it.machineId }) {
        // Last time at the same step, so the focus deltas compare like with like.
        val steps = sets.groupBy { it.exerciseId }.mapValues { (_, s) -> s.first().progressionId }
        value = c.repo.previousSets(exerciseIds, before = w.startedAt, steps = steps)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(w.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { nav.editWorkout(id) }) { Icon(Icons.Filled.Edit, "Edit workout") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Do it again") }, leadingIcon = { Icon(Icons.Filled.Replay, null) },
                                onClick = {
                                    menu = false
                                    scope.launch {
                                        val s = c.repo.sessionFromWorkout(id) ?: return@launch
                                        if (c.active.isActive) {
                                            snackbar.showSnackbar("Finish the workout in progress first")
                                        } else {
                                            // One-time notes were for that day.
                                            c.active.start(app.stronger.data.Session(name = s.name, templateId = s.templateId, exercises = s.exercises.freshCopy().map { it.copy(note = "") }))
                                            nav.liveWorkout()
                                        }
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Save as template") }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                                onClick = {
                                    menu = false
                                    scope.launch {
                                        c.repo.sessionFromWorkout(id)?.let { c.repo.saveTemplate(null, it) }
                                        snackbar.showSnackbar("Saved \"${w.name}\" as a template")
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; confirmDelete = true },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 4.dp, start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.padding(20.dp).fillMaxWidth()) {
                        Text(w.startedAt.formatDate("EEEE, MMMM d, yyyy · h:mm a") + if (w.pausedMs >= 60_000) " · paused ${formatDurationShort(w.pausedMs)}" else "", style = MaterialTheme.typography.labelLarge)
                        VSpace(12.dp)
                        StatRow(
                            formatDurationShort(w.durationMillis) to "Duration",
                            "${formatCompact(unit.fromKg(volumeLiftedKg(sets) { countsVolume(exercises[it]) }))} ${unit.label}" to "Volume",
                            sets.size.toString() to "Sets",
                            sets.count { it.prMask != 0 }.toString() to "PRs",
                        )
                        heart?.let { h ->
                            VSpace(16.dp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(40.dp).background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.MonitorHeart, "Heart rate", tint = MaterialTheme.colorScheme.onTertiaryContainer)
                                }
                                HSpace(12.dp)
                                Stat("${h.avg} bpm", "Avg heart rate", Modifier.weight(1f))
                                Stat("${h.max} bpm", "Peak", Modifier.weight(1f))
                            }
                        }
                        if (w.notes.isNotBlank()) {
                            VSpace(12.dp)
                            Text(w.notes, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            items(groups) { group ->
                val e = exercises[group.first().exerciseId]
                val tracking = e?.tracking ?: TrackingType.WEIGHT_REPS
                Surface(
                    onClick = { e?.let { nav.exercise(it.id) } },
                    shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(Modifier.padding(16.dp).fillMaxWidth()) {
                        Text(
                            withMachine(withStep(e?.name ?: "Exercise", group.first().progressionId?.let(stepIndex::get)), group.first().machineId?.let(machineIndex::get)),
                            style = MaterialTheme.typography.titleMediumEmphasized, color = MaterialTheme.colorScheme.primary,
                        )
                        group.first().exerciseNote.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (e != null) FocusChips(
                            focusReadings(e.focus, group.map { it.metricSet() }, lastTime.on(e.id, group.first().machineId)?.map { it.metricSet() }),
                            group.first().loadUnit(unit), Modifier.padding(top = 6.dp),
                        )
                        VSpace(6.dp)
                        val labels = SetLabels()
                        group.forEach { set ->
                            SetSummaryRow(
                                label = labels.next(set.type),
                                text = formatSet(set, tracking, unit) + (set.rir?.let { " · ${rirLabel(it)}" } ?: ""),
                                oneRm = if (tracking == TrackingType.WEIGHT_REPS && e?.isAssisted != true && set.oneRm > 0) formatOneRm(set.oneRm, set.loadUnit(unit)) else null,
                                record = if (set.prMask != 0) "Record: " + app.stronger.data.Pr.labels(set.prMask).joinToString() else null,
                                verticalPadding = 3.dp,
                                labelModifier = Modifier.size(width = 28.dp, height = 20.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this workout?") },
            text = { Text("It's removed from your history and stats for good.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    // Past this screen's life: records are worked out again after the workout is gone.
                    c.scope.launch { c.repo.deleteWorkout(id) }
                    nav.back()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
