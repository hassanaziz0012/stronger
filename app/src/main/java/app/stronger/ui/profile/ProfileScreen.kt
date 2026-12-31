package app.stronger.ui.profile

import androidx.compose.runtime.saveable.rememberSaveable
import java.util.Locale
import java.time.format.DateTimeFormatter
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stronger.container
import app.stronger.data.AppSettings
import app.stronger.data.countsVolume
import app.stronger.data.totalVolumeKg
import app.stronger.data.Pr
import app.stronger.ui.Nav
import app.stronger.ui.rememberNow
import app.stronger.ui.charts.BarChart
import app.stronger.ui.components.EmptyState
import app.stronger.ui.components.SectionHeader
import app.stronger.ui.components.StatRow
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatCompact
import app.stronger.ui.formatSet
import app.stronger.ui.fromKg
import app.stronger.ui.relativeDay
import app.stronger.ui.toLocalDate
import app.stronger.ui.workout.PlateCalculatorSheet
import app.stronger.data.weekStart
import app.stronger.data.weekStreak
import app.stronger.data.MeasureKind
import app.stronger.data.MeasurementEntity
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProfileScreen(nav: Nav) {
    val c = LocalContext.current.container
    val workouts by c.repo.workouts.collectAsStateWithLifecycle(emptyList())
    val volumes by c.repo.volumeByExercise.collectAsStateWithLifecycle(emptyList())
    val recentRecords by remember { c.repo.recentRecords(8) }.collectAsStateWithLifecycle(emptyList())
    val exercises by c.repo.exerciseIndex.collectAsStateWithLifecycle(emptyMap())
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val measurements by c.repo.measurements.collectAsStateWithLifecycle(emptyList())
    var plates by remember { mutableStateOf(false) }
    var logging by rememberSaveable(stateSaver = MeasurementSaver) { mutableStateOf<MeasurementEntity?>(null) }
    val scope = rememberCoroutineScope()
    val connect = rememberHealthConnect()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val unit = settings.unit

    val today = rememberNow(60_000).toLocalDate()
    val allTime by produceState(AllTime(), workouts, volumes, exercises) {
        value = withContext(Dispatchers.Default) {
            AllTime(workouts.sumOf { it.durationMillis } / 3_600_000, totalVolumeKg(volumes) { countsVolume(exercises[it]) }, weekStreak(workouts))
        }
    }
    val weeks = remember(workouts, today) {
        val thisWeek = today.weekStart()
        val counts = workouts.groupingBy { it.startedAt.toLocalDate().weekStart() }.eachCount()
        (11 downTo 0).map { i ->
            val w = thisWeek.minusWeeks(i.toLong())
            w.formatShort() to (counts[w] ?: 0).toDouble()
        }
    }
    val starts = remember(workouts) { workouts.associateBy { it.id } }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Profile") },
                actions = { IconButton(onClick = { nav.settings() }) { Icon(Icons.Filled.Settings, "Settings") } },
                scrollBehavior = scroll,
            )
        },
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.padding(20.dp).fillMaxWidth()) {
                        Text("All time", style = MaterialTheme.typography.labelLargeEmphasized, color = MaterialTheme.colorScheme.primary)
                        VSpace(8.dp)
                        StatRow(
                            workouts.size.toString() to "Workouts",
                            "${allTime.hours}h" to "Time",
                            "${formatCompact(unit.fromKg(allTime.volumeKg))} ${unit.label}" to "Lifted",
                            "${allTime.streak}w" to "Streak",
                        )
                    }
                }
            }
            item {
                // One item for both: without health data there is no BandCard, and an item of its own would leave a double gap.
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BandCard(settings.healthConnect, nav::health)
                    BodyWeightCard(
                        measurements, unit, onOpen = { nav.body() },
                        onLog = { logging = MeasurementEntity(kind = MeasureKind.WEIGHT, takenAt = System.currentTimeMillis(), value = 0.0) },
                    )
                }
            }
            item {
                // strongerCardio only looks at the last 7 days; read a day's slack more than that.
                val cardioSets by remember(today) { c.repo.setsSince(today.minusDays(8).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()) }
                    .collectAsStateWithLifecycle(emptyList())
                val local by produceState(emptyList(), cardioSets, workouts, exercises) {
                    value = withContext(Dispatchers.Default) { strongerCardio(cardioSets, workouts, exercises) }
                }
                ActivityCard(settings.healthConnect, local, onConnect = connect)
            }
            item {
                Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.padding(20.dp)) {
                        Text("Workouts per week", style = MaterialTheme.typography.titleMediumEmphasized)
                        Text(
                            "Last 12 weeks · goal ${settings.weeklyGoal}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        VSpace(12.dp)
                        BarChart(weeks, goal = settings.weeklyGoal.toDouble(), description = "Workouts per week")
                    }
                }
            }
            item { SectionHeader("Recent records", Modifier.padding(start = 0.dp)) }
            if (recentRecords.isEmpty()) {
                item { EmptyState(Icons.Filled.EmojiEvents, "No records yet", "Beat a previous best and it'll be celebrated here.") }
            }
            recentRecords.forEach { s ->
                item(key = "pr${s.id}") {
                    val e = exercises[s.exerciseId]
                    ListItem(
                        onClick = { nav.exercise(s.exerciseId) },
                        leadingContent = { Icon(Icons.Filled.EmojiEvents, null, tint = MaterialTheme.colorScheme.tertiary) },
                        supportingContent = {
                            Text("${formatSet(s, e?.tracking ?: app.stronger.data.TrackingType.WEIGHT_REPS, unit)} · ${Pr.labels(s.prMask).joinToString()}")
                        },
                        trailingContent = { Text(starts[s.workoutId]?.startedAt?.relativeDay() ?: "", style = MaterialTheme.typography.labelMedium) },
                        shapes = ListItemDefaults.segmentedShapes(recentRecords.indexOf(s), recentRecords.size),
                        colors = segmentedColors(),
                    ) { Text(e?.name ?: "Exercise", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            item { SectionHeader("Tools", Modifier.padding(start = 0.dp)) }
            item {
                ListItem(
                    onClick = { plates = true },
                    leadingContent = { Icon(Icons.Filled.Calculate, null) },
                    supportingContent = { Text("How to load the bar for any weight") },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                    shapes = ListItemDefaults.segmentedShapes(0, 1),
                    colors = segmentedColors(),
                ) { Text("Plate calculator") }
            }
        }
    }
    if (plates) PlateCalculatorSheet(null, settings) { plates = false }
    logging?.let { m ->
        MeasurementSheet(
            m, unit, onSave = { saved -> logging = null; scope.launch { c.repo.saveMeasurement(saved) } },
            onDelete = null, onDismiss = { logging = null },
        )
    }
}

private data class AllTime(val hours: Long = 0, val volumeKg: Double = 0.0, val streak: Int = 0)

/** The day and month in the order the phone's region writes them. */
private fun LocalDate.formatShort(): String = format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "Md")))

/** Segmented rows sit on a tonal container so each one reads as its own surface. */
@Composable
internal fun segmentedColors() = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
