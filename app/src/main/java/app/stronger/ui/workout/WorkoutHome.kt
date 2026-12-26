package app.stronger.ui.workout

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.stronger.data.sectionsOf
import app.stronger.data.DEFAULT_POOL_DRAW
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Remove
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Info
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Balance
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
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
import app.stronger.data.AppSettings
import app.stronger.data.ExerciseEntity
import app.stronger.data.weekStart
import app.stronger.data.weekStreak
import app.stronger.data.Session
import app.stronger.data.elapsedMillis
import app.stronger.data.isPaused
import app.stronger.data.TemplateEntity
import app.stronger.data.WorkoutEntity
import app.stronger.data.Trend
import app.stronger.data.MeasureKind
import app.stronger.data.MonthRecap
import app.stronger.data.deloadSuggested
import app.stronger.data.PartLoad
import app.stronger.data.SkippedPart
import app.stronger.data.muscleBalance
import app.stronger.data.skippedBodyPart
import app.stronger.data.DefaultWorkoutNames
import app.stronger.data.monthRecap
import app.stronger.data.nextTemplate
import app.stronger.data.progressByExercise
import app.stronger.data.machineInUse
import app.stronger.data.isAssisted
import app.stronger.data.latestBodyWeightKg
import app.stronger.data.typicalDuration
import app.stronger.data.WeightUnit
import app.stronger.ui.clean
import app.stronger.ui.formatCompact
import app.stronger.ui.formatDurationShort
import app.stronger.ui.formatOneRm
import app.stronger.ui.fromKg
import app.stronger.ui.plural
import app.stronger.ui.Nav
import app.stronger.ui.components.EmptyState
import app.stronger.ui.components.HSpace
import app.stronger.ui.components.SectionHeader
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatClock
import app.stronger.ui.rememberNow
import app.stronger.ui.relativeDay
import app.stronger.ui.toLocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One of [DefaultWorkoutNames] by the time of day; finishing renames it by what you trained. */
fun defaultWorkoutName(): String = DefaultWorkoutNames[
    when (LocalTime.now().hour) {
        in 5..11 -> 0
        in 12..16 -> 1
        in 17..21 -> 2
        else -> 3
    }
]

@Composable
fun WorkoutHomeScreen(nav: Nav) {
    val c = LocalContext.current.container
    val templates by c.repo.templates.collectAsStateWithLifecycle(emptyList())
    val workouts by c.repo.workouts.collectAsStateWithLifecycle(emptyList())
    val exercises by c.repo.exerciseIndex.collectAsStateWithLifecycle(emptyMap())
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val active by c.active.session.collectAsStateWithLifecycle()
    // Plateaus look back 70 days and the recap 3 months before last month; nothing needs older sets.
    val now = rememberNow(60_000)
    val today = now.toLocalDate()
    val sets by remember(today) {
        val zone = ZoneId.systemDefault()
        val plateauFrom = today.minusDays(71)
        val recapFrom = YearMonth.from(today).minusMonths(4).atDay(1)
        c.repo.setsSince((if (today.dayOfMonth <= 7) minOf(plateauFrom, recapFrom) else plateauFrom).atStartOfDay(zone).toInstant().toEpochMilli())
    }.collectAsStateWithLifecycle(emptyList())
    val measurements by c.repo.measurements.collectAsStateWithLifecycle(emptyList())
    val assisted = remember(exercises) { exercises.filterValues { it.isAssisted }.keys }
    val plateaus by produceState(emptyMap(), sets, workouts, exercises, measurements) {
        value = withContext(Dispatchers.Default) {
            progressByExercise(
                sets, workouts.associate { it.id to it.startedAt }, exercises.mapValues { it.value.tracking },
                assisted = assisted, bodyKg = latestBodyWeightKg(measurements),
                currentStep = exercises.mapNotNull { (id, ex) -> ex.currentProgressionId?.let { id to it } }.toMap(),
                currentMachine = exercises.mapNotNull { (id, ex) -> ex.machineInUse?.let { id to it } }.toMap(),
            ).filterValues { it.trend != Trend.PROGRESSING }
        }
    }
    val deload = deloadSuggested(plateaus.values) && System.currentTimeMillis() - settings.deloadDismissedAt > 21 * 86_400_000L
    val upNext = remember(templates, workouts) { nextTemplate(templates, workouts) }
    val ordered = remember(templates, upNext) { templates.sortedByDescending { it.id == upNext } }
    // Last month's recap shows for the first week of the new one.
    val recapMonth = YearMonth.from(today).minusMonths(1)
    // Sleep before each workout, for the recap's "when you lift best" lines.
    val sleepDays by remember(today) {
        val end = recapMonth.plusMonths(1).atDay(1).toEpochDay()
        c.db.health().observeDays(end - 125, end)
    }.collectAsStateWithLifecycle(emptyList())
    val recapState = produceState<MonthRecap?>(null, workouts, sets, exercises, measurements, today, sleepDays) {
        value = if (today.dayOfMonth > 7) null
        else withContext(Dispatchers.Default) {
            monthRecap(
                recapMonth, workouts, sets, exercises.mapValues { it.value.tracking },
                measurements.filter { it.kind == MeasureKind.WEIGHT }.map { it.takenAt to it.value }, ZoneId.systemDefault(), assisted,
                sleepByDay = sleepDays.mapNotNull { d -> d.sleepMinutes?.let { d.id to it } }.toMap(),
            )
        }
    }
    val balance by produceState<Pair<SkippedPart, List<PartLoad>>?>(null, sets, workouts, exercises, today) {
        value = withContext(Dispatchers.Default) {
            val startedAt = workouts.associate { it.id to it.startedAt }
            val parts = exercises.mapValues { it.value.bodyPart }
            skippedBodyPart(sets, startedAt, parts, ZoneId.systemDefault())?.let { it to muscleBalance(sets, startedAt, parts) }
        }
    }
    val skipped = balance?.takeIf { (part, _) -> settings.balanceDismissed != "${part.part.name}@${part.lastTrained}" }
    val recap = recapState.value?.takeIf { settings.recapDismissed != recapMonth.toString() }
    var preview by remember { mutableStateOf<TemplateEntity?>(null) }
    var orderInfo by remember { mutableStateOf(false) }
    var pendingStart by remember { mutableStateOf<Session?>(null) }
    var deleting by remember { mutableStateOf<TemplateEntity?>(null) }
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    fun start(session: Session) {
        if (c.active.isActive) pendingStart = session
        else { c.active.start(session); nav.liveWorkout() }
    }

    Scaffold(
        topBar = { LargeFlexibleTopAppBar(title = { Text("Workout") }, scrollBehavior = scroll) },
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = 24.dp),
        ) {
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    val a = active
                    if (a != null) ResumeCard(a, nav::liveWorkout)
                    else Button(
                        onClick = { start(Session(name = defaultWorkoutName())) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MediumContainerHeight),
                        contentPadding = ButtonDefaults.MediumContentPadding,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(ButtonDefaults.MediumIconSize))
                        HSpace(8.dp)
                        Text("Start an empty workout", style = MaterialTheme.typography.titleMediumEmphasized)
                    }
                    VSpace(16.dp)
                    WeekCard(workouts, settings.weeklyGoal)
                    if (recap != null) {
                        VSpace(12.dp)
                        RecapCard(
                            recap, settings.unit, exercises,
                            onDismiss = { scope.launch { c.settings.update { s -> s.copy(recapDismissed = recap.month.toString()) } } },
                        )
                    }
                    skipped?.let { (part, loads) ->
                        VSpace(12.dp)
                        BalanceCard(
                            part, loads,
                            onDismiss = { scope.launch { c.settings.update { s -> s.copy(balanceDismissed = "${part.part.name}@${part.lastTrained}") } } },
                        )
                    }
                    if (deload) {
                        VSpace(12.dp)
                        DeloadCard(
                            plateaus.keys.mapNotNull { exercises[it] },
                            onOpen = { nav.exercise(it.id) },
                            onDismiss = { scope.launch { c.settings.update { s -> s.copy(deloadDismissedAt = System.currentTimeMillis()) } } },
                        )
                    }
                }
            }
            item {
                SectionHeader("Templates") {
                    IconButton(onClick = { orderInfo = true }) { Icon(Icons.Outlined.Info, "How templates are ordered") }
                    FilledTonalIconButton(onClick = { nav.template() }) { Icon(Icons.Filled.Add, "New template") }
                }
            }
            if (templates.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Outlined.ViewAgenda, "No templates yet",
                        "Save the workouts you repeat, like Push, Pull or Legs, and start them in one tap.",
                    ) { OutlinedButton(onClick = { nav.template() }) { Text("Create a template") } }
                }
            }
            items(ordered, key = { it.id }) { t ->
                val summary = remember(t.exercisesJson, exercises) {
                    c.repo.templateExercises(t).map { it.sets.size to (exercises[it.exerciseId]?.name ?: "Exercise") }
                }
                val sectionNames = remember(t.exercisesJson) { if (t.isPool) emptyList() else sectionsOf(c.repo.templateExercises(t)).map { it.name } }
                TemplateCard(
                    t, summary, sectionNames,
                    upNext = t.id == upNext,
                    duration = remember(workouts, t.id, t.name) { typicalDuration(workouts, t.id, t.name) },
                    onClick = { preview = t },
                    onEdit = { nav.template(t.id) },
                    onDuplicate = { scope.launch { c.repo.duplicateTemplate(t.id) } },
                    onDelete = { deleting = t },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }

    if (orderInfo) TemplateOrderSheet(templates.firstOrNull { it.id == upNext }?.name) { orderInfo = false }

    preview?.let { t ->
        val previewRows = remember(t.exercisesJson, exercises) {
            c.repo.templateExercises(t).map { Triple(it.sets.size, exercises[it.exerciseId], it.sectionKey?.let { _ -> it.sectionName ?: "Section" }) }
        }
        TemplatePreviewSheet(
            t, previewRows,
            onDismiss = { preview = null },
            onEdit = { preview = null; nav.template(t.id) },
            onStart = { count ->
                preview = null
                if (!t.isPool) start(c.repo.sessionFromTemplate(t))
                else scope.launch {
                    if (count != t.poolDraw) c.repo.setPoolDraw(t.id, count)
                    start(c.repo.sessionFromPool(t, count))
                }
            },
        )
    }
    pendingStart?.let { s ->
        AlertDialog(
            onDismissRequest = { pendingStart = null },
            title = { Text("Workout in progress") },
            text = { Text("You're already in the middle of \"${active?.name}\". Start a new one and throw that away?") },
            confirmButton = {
                TextButton(onClick = { pendingStart = null; c.active.discard(); c.active.start(s); nav.liveWorkout() }) {
                    Text("Start new", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pendingStart = null; nav.liveWorkout() }) { Text("Resume") } },
        )
    }
    deleting?.let { t ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${t.name}\"?") },
            text = { Text("Workouts you've done from it stay in your history.") },
            confirmButton = {
                TextButton(onClick = { deleting = null; scope.launch { c.repo.deleteTemplate(t.id) } }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ResumeCard(session: Session, onResume: () -> Unit) {
    val active = LocalContext.current.container.active
    val now = rememberNow()
    Card(
        onClick = onResume,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (session.isPaused) "Paused" else "In progress", style = MaterialTheme.typography.labelLargeEmphasized, color = MaterialTheme.colorScheme.primary)
                Text(session.name, style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatClock(session.elapsedMillis(now) / 1000), style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
            }
            // Tapping the card only opens a paused workout; the button also starts its clock again.
            Button(onClick = { active.resume(); onResume() }, shapes = ButtonDefaults.shapes()) { Text("Resume") }
        }
    }
}

@Composable
private fun WeekCard(workouts: List<WorkoutEntity>, goal: Int) {
    val today = rememberNow(60_000).toLocalDate()
    val start = today.weekStart()
    val days = (0L..6L).map { start.plusDays(it) }
    val worked = workouts.map { it.startedAt.toLocalDate() }.filter { it >= start }.toSet()
    val count = workouts.count { it.startedAt.toLocalDate() >= start }
    val streak = remember(workouts, today) { weekStreak(workouts) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                CircularWavyProgressIndicator(
                    progress = { (count.toFloat() / goal.coerceAtLeast(1)).coerceAtMost(1f) },
                    modifier = Modifier.size(84.dp),
                )
                Text("$count/$goal", style = MaterialTheme.typography.titleLargeEmphasized)
            }
            HSpace(20.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        count >= goal -> "Weekly goal smashed"
                        count == 0 -> "Fresh week"
                        else -> "${goal - count} more to hit your goal"
                    },
                    style = MaterialTheme.typography.titleMediumEmphasized,
                )
                if (streak > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.LocalFireDepartment, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
                        Text(
                            " $streak week streak", style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
                VSpace(10.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    days.forEach { d ->
                        val did = d in worked
                        val isToday = d == today
                        Box(
                            Modifier.size(26.dp)
                                .clearAndSetSemantics { contentDescription = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + if (did) ", trained" else "" }
                                .clip(if (did) MaterialShapes.Cookie6Sided.toShape() else RoundedCornerShape(50))
                                .background(
                                    when {
                                        did -> MaterialTheme.colorScheme.primary
                                        isToday -> MaterialTheme.colorScheme.secondaryContainer
                                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    }
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                                style = MaterialTheme.typography.labelSmallEmphasized,
                                color = if (did) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplateCard(
    t: TemplateEntity,
    lines: List<Pair<Int, String>>,
    sections: List<String>,
    upNext: Boolean,
    duration: Long?,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 16.dp)) {
            if (upNext) {
                Text("Up next", style = MaterialTheme.typography.labelLargeEmphasized, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.weight(1f))
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Template options") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; onEdit() })
                        DropdownMenuItem(text = { Text("Duplicate") }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) }, onClick = { menu = false; onDuplicate() })
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; onDelete() },
                        )
                    }
                }
            }
            if (t.isPool) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                    Icon(Icons.Filled.Shuffle, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
                    Text(
                        " Pool · draws ${minOf(t.poolDraw ?: DEFAULT_POOL_DRAW, lines.size)} of ${lines.size}",
                        style = MaterialTheme.typography.labelLargeEmphasized, color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            if (t.notes.isNotBlank()) {
                Text(t.notes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                VSpace(4.dp)
            }
            if (sections.isNotEmpty()) {
                Text(
                    sections.joinToString(" · "), style = MaterialTheme.typography.labelLargeEmphasized,
                    color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                VSpace(2.dp)
            }
            lines.take(6).forEach { (sets, name) ->
                Text(
                    "$sets × $name", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (lines.size > 6) Text("+ ${lines.size - 6} more", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
            VSpace(8.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Schedule, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.outline)
                Text(
                    " " + (t.lastUsedAt?.relativeDay() ?: "Never done") + (duration?.let { " · about ${formatDurationShort(it)}" } ?: ""),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun TemplatePreviewSheet(
    t: TemplateEntity,
    /** Sets, exercise and section name per exercise, in order. */
    lines: List<Triple<Int, ExerciseEntity?, String?>>,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onStart: (count: Int) -> Unit,
) {
    var count by remember(t.id) { mutableStateOf(minOf(t.poolDraw ?: DEFAULT_POOL_DRAW, lines.size).coerceAtLeast(1)) }
    // Open straight to the content's height (up to full screen) so long templates don't hide the buttons.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
            Text(t.name, style = MaterialTheme.typography.headlineMediumEmphasized)
            if (t.isPool) {
                Text(
                    "A pool: each workout draws a random set of these, favouring ones you haven't done lately and spreading them over body parts.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            t.lastUsedAt?.let { Text("Last done ${it.relativeDay().lowercase()}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (t.notes.isNotBlank()) { VSpace(8.dp); Text(t.notes, style = MaterialTheme.typography.bodyMedium) }
            VSpace(16.dp)
            // Only the list scrolls; the title, pool counter and buttons stay put however many exercises there are.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                lines.forEachIndexed { i, (sets, e, section) ->
                    if (section != null && section != lines.getOrNull(i - 1)?.third) {
                        Text(
                            section, style = MaterialTheme.typography.titleSmallEmphasized, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = if (i == 0) 0.dp else 12.dp, bottom = 2.dp),
                        )
                    }
                    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        app.stronger.ui.components.ExerciseAvatar(e?.name ?: "?", e?.bodyPart ?: app.stronger.data.BodyPart.OTHER, size = 40.dp)
                        HSpace(12.dp)
                        Column(Modifier.weight(1f)) {
                            Text(e?.name ?: "Exercise", style = MaterialTheme.typography.titleSmallEmphasized)
                            Text(e?.bodyPart?.label ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("$sets ${if (sets == 1) "set" else "sets"}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (t.isPool && lines.isNotEmpty()) {
                VSpace(12.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Exercises to draw", style = MaterialTheme.typography.titleSmallEmphasized, modifier = Modifier.weight(1f))
                    FilledTonalIconButton(onClick = { count = (count - 1).coerceAtLeast(1) }, enabled = count > 1) { Icon(Icons.Filled.Remove, "Fewer") }
                    Text("$count of ${lines.size}", style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.padding(horizontal = 8.dp))
                    FilledTonalIconButton(onClick = { count = (count + 1).coerceAtMost(lines.size) }, enabled = count < lines.size) { Icon(Icons.Filled.Add, "More") }
                }
            }
            VSpace(20.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f), shapes = ButtonDefaults.shapes()) { Text("Edit") }
                Button(onClick = { onStart(count) }, modifier = Modifier.weight(2f), shapes = ButtonDefaults.shapes(), enabled = lines.isNotEmpty() || !t.isPool) {
                    Icon(if (t.isPool) Icons.Filled.Shuffle else Icons.Filled.PlayArrow, null)
                    Text(if (t.isPool) " Draw and start" else " Start workout")
                }
            }
        }
    }
}

/** A body part skipped lately, with working sets per body part over the last 4 weeks. */
@Composable
private fun BalanceCard(skipped: SkippedPart, loads: List<PartLoad>, onDismiss: () -> Unit) {
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 20.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Balance, null)
                HSpace(8.dp)
                Text(
                    "No ${skipped.part.label.lowercase()} in ${skipped.days} days",
                    style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Dismiss") }
            }
            Text(
                "Until you train it again, pools draw from ${skipped.part.label} first.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 12.dp),
            )
            VSpace(12.dp)
            Text("Working sets, last 4 weeks", style = MaterialTheme.typography.labelLarge)
            VSpace(4.dp)
            val most = loads.maxOf { it.sets }.coerceAtLeast(1)
            loads.forEach { load ->
                Row(Modifier.padding(end = 12.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(load.part.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(84.dp))
                    Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                        Box(
                            Modifier.fillMaxWidth(load.sets / most.toFloat()).fillMaxHeight().clip(RoundedCornerShape(5.dp))
                                .background(if (load.part == skipped.part) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary),
                        )
                    }
                    Text(load.sets.toString(), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(32.dp).padding(start = 8.dp))
                }
            }
        }
    }
}

/** Several lifts stuck at once usually means fatigue, not the program. */
@Composable
private fun DeloadCard(stuck: List<ExerciseEntity>, onOpen: (ExerciseEntity) -> Unit, onDismiss: () -> Unit) {
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
    ) {
        Column(Modifier.padding(20.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.BatteryChargingFull, null)
                HSpace(8.dp)
                Text("Time for a lighter week?", style = MaterialTheme.typography.titleMediumEmphasized)
            }
            VSpace(6.dp)
            Text(
                "${plural(stuck.size, "lift")} haven't beaten their best in a while. For one week, do the same workouts with about half the sets at 90% of your usual weight. You'll usually come back stronger.",
                style = MaterialTheme.typography.bodyMedium,
            )
            VSpace(8.dp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                stuck.take(6).forEach { e -> AssistChip(onClick = { onOpen(e) }, label = { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Dismiss for 3 weeks") }
        }
    }
}

/** Last month at a glance, shown for the first week of the new one. */
@Composable
private fun RecapCard(recap: MonthRecap, unit: WeightUnit, exercises: Map<Long, ExerciseEntity>, onDismiss: () -> Unit) {
    val monthName = recap.month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 20.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CalendarMonth, null)
                HSpace(8.dp)
                Text("$monthName in review", style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Dismiss") }
            }
            VSpace(4.dp)
            Row(Modifier.padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val diff = recap.workouts - recap.previousWorkouts
                val m = Modifier.weight(1f)
                RecapStat(recap.workouts.toString(), if (recap.workouts == 1) "workout" else "workouts", if (recap.previousWorkouts > 0 && diff != 0) (if (diff > 0) "+$diff" else "$diff") else null, m)
                // Whole hours once there are many, so the stat fits its column.
                val hours = recap.durationMillis / 3_600_000
                RecapStat(if (hours >= 10) "${hours}h" else formatDurationShort(recap.durationMillis), "training", null, m)
                RecapStat(formatCompact(unit.fromKg(recap.volumeKg)), "${unit.label} lifted", null, m)
                RecapStat(recap.records.toString(), if (recap.records == 1) "record" else "records", null, m)
            }
            if (recap.gains.isNotEmpty() || recap.bodyWeightChange != null) VSpace(12.dp)
            recap.gains.take(3).forEach { (id, gain) ->
                Text(
                    "${exercises[id]?.name ?: "Exercise"}: +${formatOneRm(gain, unit)} ${unit.label} est. 1RM",
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            recap.bodyWeightChange?.let { unit.fromKg(it) }?.takeIf { kotlin.math.abs(it) >= 0.05 }?.let { change ->
                Text(
                    "Body weight: " + (if (change > 0) "+" else "−") + kotlin.math.abs(change).clean(1) + " ${unit.label}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (recap.timing.isNotEmpty()) VSpace(8.dp)
            recap.timing.forEach { line -> Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 12.dp)) }
        }
    }
}

@Composable
private fun RecapStat(value: String, label: String, change: String?, modifier: Modifier) {
    Column(modifier) {
        // Lowercase values ("1h 2m") measure taller than digits in this font; a shared minimum keeps the labels in line.
        Row(Modifier.heightIn(min = 32.dp)) {
            Text(value, style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline())
            change?.let { Text(" $it", style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.alignByBaseline()) }
        }
        Text(
            label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Explains "Up next": the rules in [nextTemplate], and what they say right now. */
@Composable
private fun TemplateOrderSheet(upNext: String?, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            Text("How templates are ordered", style = MaterialTheme.typography.headlineSmallEmphasized)
            VSpace(8.dp)
            Text(
                "Templates are listed newest first. The one your routine says comes next is moved to the top and marked \"Up next\".",
                style = MaterialTheme.typography.bodyLarge,
            )
            VSpace(16.dp)
            listOf(
                "Stronger looks at your last 12 workouts started from a template, within the past 8 weeks.",
                "A template is in your rotation when you did it at least twice in those 12, and at least once in the latest 6. One-offs and templates you've dropped fall out.",
                "The rotation template you did longest ago is up next.",
                "It takes two or more templates in rotation. Until then nothing is moved.",
            ).forEachIndexed { i, line ->
                Row(Modifier.padding(vertical = 6.dp)) {
                    Text("${i + 1}", style = MaterialTheme.typography.titleMediumEmphasized, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(28.dp))
                    Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            VSpace(16.dp)
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Text(
                    if (upNext != null) "Right now: $upNext is up next."
                    else "Right now: no rotation yet, so nothing is moved.",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}
