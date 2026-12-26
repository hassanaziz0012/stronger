package app.stronger.ui.profile

import java.util.Locale
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Waves
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.LeadingIconTab
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stronger.container
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stronger.data.HealthDayEntity
import app.stronger.data.HealthMetric
import app.stronger.data.HealthSessionEntity
import app.stronger.data.healthSeries
import app.stronger.data.healthSummary
import app.stronger.ui.Nav
import app.stronger.ui.charts.ChartPoint
import app.stronger.ui.charts.LineChart
import app.stronger.ui.clean
import app.stronger.ui.components.EmptyState
import app.stronger.ui.components.HSpace
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatDate
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val HealthMetric.icon: ImageVector get() = when (this) {
    HealthMetric.SLEEP -> Icons.Outlined.Bedtime
    HealthMetric.STEPS -> Icons.AutoMirrored.Outlined.DirectionsWalk
    HealthMetric.RESTING_HR -> Icons.Outlined.FavoriteBorder
    HealthMetric.HRV -> Icons.Outlined.Waves
    HealthMetric.HEART_RATE -> Icons.Outlined.MonitorHeart
    HealthMetric.SPO2 -> Icons.Outlined.Air
    HealthMetric.ACTIVE_KCAL -> Icons.Outlined.LocalFireDepartment
    HealthMetric.DISTANCE -> Icons.Outlined.Route
}

private fun HealthMetric.format(v: Double): String = when (this) {
    HealthMetric.SLEEP -> hm(v.roundToInt())
    HealthMetric.STEPS -> "%,d".format(Locale.US, v.roundToLong())
    HealthMetric.RESTING_HR, HealthMetric.HEART_RATE -> "${v.roundToInt()} bpm"
    HealthMetric.HRV -> "${v.roundToInt()} ms"
    HealthMetric.SPO2 -> "${v.clean(1)}%"
    HealthMetric.ACTIVE_KCAL -> "${v.roundToInt()} kcal"
    HealthMetric.DISTANCE -> "${(v / 1000).clean(1)} km"
}

/** Short enough to sit beside others in a day's summary line. */
private fun HealthMetric.brief(v: Double): String = when (this) {
    HealthMetric.SLEEP -> "${hm(v.roundToInt())} asleep"
    HealthMetric.STEPS -> "${format(v)} steps"
    HealthMetric.RESTING_HR -> "${v.roundToInt()} resting"
    HealthMetric.HRV -> "HRV ${v.roundToInt()}"
    HealthMetric.HEART_RATE -> "avg ${v.roundToInt()} bpm"
    HealthMetric.SPO2 -> "SpO₂ ${v.clean(0)}%"
    HealthMetric.ACTIVE_KCAL, HealthMetric.DISTANCE -> format(v)
}

private fun HealthMetric.axis(v: Double): String = when (this) {
    HealthMetric.SLEEP -> "${(v / 60).clean(1)}h"
    HealthMetric.STEPS -> if (v >= 1000) "${(v / 1000).clean(1)}k" else v.roundToInt().toString()
    HealthMetric.DISTANCE -> (v / 1000).clean(1)
    else -> v.clean(1)
}

private enum class HealthRange(val days: Int, val label: String) { MONTH(30, "30 days"), QUARTER(90, "90 days"), YEAR(365, "1 year") }

private fun dayMillis(id: Long): Long = LocalDate.ofEpochDay(id).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** A list entry: a month heading or a day within that month (with its place, for segmented shapes). */
private sealed interface HealthRow
private data class MonthHeading(val label: String) : HealthRow
private data class DayRow(val day: HealthDayEntity, val index: Int, val count: Int) : HealthRow

/**
 * Health Connect's daily figures over time: pick a metric and a range for its average and trend,
 * then every day below it, newest first; tap one for its full breakdown.
 */
@Composable
fun HealthScreen(nav: Nav) {
    val c = LocalContext.current.container
    val loadedDays by remember { c.db.health().observeAllDays() }.collectAsStateWithLifecycle(null)
    val loadedSessions by remember { c.db.health().observeAllSessions() }.collectAsStateWithLifecycle(emptyList())
    val days = loadedDays.orEmpty()
    val metrics = remember(days) { HealthMetric.entries.filter { m -> days.any { m.of(it) != null } } }
    var picked by rememberSaveable { mutableStateOf(HealthMetric.SLEEP) }
    val metric = picked.takeIf { it in metrics } ?: metrics.firstOrNull() ?: HealthMetric.SLEEP
    var range by rememberSaveable { mutableStateOf(HealthRange.MONTH) }
    var openedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val today = LocalDate.now().toEpochDay()
    val rows = remember(days, range, today) {
        val shown = days.filter { it.id > today - range.days }.sortedByDescending { it.id }
        shown.groupBy { LocalDate.ofEpochDay(it.id).withDayOfMonth(1) }.flatMap { (month, inMonth) ->
            listOf(MonthHeading(month.format(DateTimeFormatter.ofPattern(if (month.year == LocalDate.now().year) "MMMM" else "MMMM yyyy")))) +
                inMonth.mapIndexed { i, d -> DayRow(d, i, inMonth.size) }
        }
    }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            Column {
                LargeFlexibleTopAppBar(
                    title = { Text("Health") },
                    navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    scrollBehavior = scroll,
                )
                if (metrics.isNotEmpty()) {
                    // Same switch as the app bar's own fill (surface → surface container past half collapsed).
                    val tabFill by animateColorAsState(
                        if (scroll.state.collapsedFraction > 0.5f) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
                        MaterialTheme.motionScheme.defaultEffectsSpec(),
                    )
                    MetricTabs(metrics, metric, tabFill) { picked = it }
                }
            }
        },
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
    ) { padding ->
        when {
            loadedDays == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { LoadingIndicator() }
            metrics.isEmpty() -> Box(Modifier.padding(padding).padding(16.dp)) {
                EmptyState(Icons.Outlined.MonitorHeart, "No health data yet", "Once your band or watch syncs to Health Connect, every day's sleep, steps and heart figures collect here.")
            }
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = padding.calculateTopPadding() + 16.dp, start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                item(key = "range") { RangePicker(range) { range = it } }
                item(key = "hero") { MetricHero(days, metric, range, today) }
                items(rows, key = { r -> if (r is DayRow) r.day.id else (r as MonthHeading).label }) { r ->
                    when (r) {
                        is MonthHeading -> Text(
                            r.label, style = MaterialTheme.typography.titleSmallEmphasized, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
                        )
                        is DayRow -> DayItem(r, metric, today) { openedId = r.day.id }
                    }
                }
            }
        }
    }

    days.firstOrNull { it.id == openedId }?.let { d -> DaySheet(d, days, loadedSessions) { openedId = null } }
}

/** Every metric with data, as scrollable primary tabs: they switch everything below them. */
@Composable
private fun MetricTabs(metrics: List<HealthMetric>, selected: HealthMetric, fill: Color, onPick: (HealthMetric) -> Unit) {
    PrimaryScrollableTabRow(selectedTabIndex = metrics.indexOf(selected).coerceAtLeast(0), containerColor = fill) {
        metrics.forEach { m ->
            LeadingIconTab(
                selected = m == selected,
                onClick = { onPick(m) },
                text = { Text(m.label, maxLines = 1) },
                icon = { Icon(m.icon, null, Modifier.size(24.dp)) },
            )
        }
    }
}

/** 30 days, 90 days or a year, as a connected button group. */
@Composable
private fun RangePicker(selected: HealthRange, onPick: (HealthRange) -> Unit) {
    val all = HealthRange.entries
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        all.forEachIndexed { i, r ->
            ToggleButton(
                checked = r == selected,
                onCheckedChange = { onPick(r) },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    all.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
            ) { Text(r.label, maxLines = 1) }
        }
    }
}

/** The metric's average over the range, how it moved against the range before, and its trend. */
@Composable
private fun MetricHero(days: List<HealthDayEntity>, metric: HealthMetric, range: HealthRange, today: Long) {
    val summary = remember(days, metric, range, today) { healthSummary(days, metric, today, range.days) }
    val end = if (metric.ongoing) today - 1 else today
    val series = remember(days, metric, range, end) { healthSeries(days, metric, end - range.days + 1, end, weekly = range != HealthRange.MONTH) }
    val cs = MaterialTheme.colorScheme

    Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerLow, modifier = Modifier.padding(bottom = 4.dp)) {
        Column(Modifier.padding(20.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // One decorative shape for every metric: M3 shapes carry no fixed meaning.
                Surface(shape = MaterialShapes.Cookie9Sided.toShape(), color = cs.primaryContainer, modifier = Modifier.size(56.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(metric.icon, null, Modifier.size(26.dp), tint = cs.onPrimaryContainer) }
                }
                HSpace(16.dp)
                Column {
                    Text(
                        if (range == HealthRange.MONTH) "Daily average" else "Daily average · weekly points",
                        style = MaterialTheme.typography.labelLargeEmphasized, color = cs.primary,
                    )
                    Text(summary.average?.let(metric::format) ?: "—", style = MaterialTheme.typography.displaySmallEmphasized)
                }
            }
            VSpace(12.dp)
            val avg = summary.average
            val prev = summary.previous
            if (avg != null && prev != null) {
                val delta = avg - prev
                // A change under 1% (or a minute of sleep) reads as steady.
                val steady = abs(delta) < maxOf(abs(prev) * 0.01, if (metric == HealthMetric.SLEEP) 1.0 else 0.0)
                val better = metric.higherIsBetter?.let { up -> if (steady) null else (delta > 0) == up }
                val tint = when (better) { true -> cs.primary; false -> cs.tertiary; null -> cs.onSurfaceVariant }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        when { steady -> Icons.AutoMirrored.Filled.TrendingFlat; delta > 0 -> Icons.AutoMirrored.Filled.TrendingUp; else -> Icons.AutoMirrored.Filled.TrendingDown },
                        null, Modifier.size(20.dp), tint = tint,
                    )
                    HSpace(6.dp)
                    Text(
                        if (steady) "Steady against the ${range.label} before"
                        else "${if (delta > 0) "+" else "−"}${metric.format(abs(delta))} against the ${range.label} before",
                        style = MaterialTheme.typography.bodyMedium, color = tint,
                    )
                }
            }
            val possible = range.days
            Text(
                "${summary.daysWithData} of $possible days have data" + (if (metric.ongoing) " · not counting today" else ""),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
            if (series.size >= 2) {
                VSpace(16.dp)
                LineChart(
                    points = series.map { ChartPoint(dayMillis(it.epochDay), it.value, metric.format(it.value)) },
                    formatY = metric::axis,
                    formatX = { it.formatDate("MMM d") },
                    description = metric.label,
                )
            }
        }
    }
}

/** A day: its date, a few other figures, and the selected metric on the right. */
@Composable
private fun DayItem(row: DayRow, metric: HealthMetric, today: Long, onOpen: () -> Unit) {
    val d = row.day
    val cs = MaterialTheme.colorScheme
    val isToday = d.id == today
    val others = listOf(HealthMetric.SLEEP, HealthMetric.STEPS, HealthMetric.RESTING_HR, HealthMetric.HRV)
        .filter { it != metric }.mapNotNull { m -> m.of(d)?.let(m::brief) }
    ListItem(
        onClick = onOpen,
        leadingContent = {
            Surface(
                shape = if (isToday) MaterialShapes.Cookie9Sided.toShape() else CircleShape,
                color = if (isToday) cs.primaryContainer else cs.secondaryContainer,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        "${LocalDate.ofEpochDay(d.id).dayOfMonth}", style = MaterialTheme.typography.titleMediumEmphasized,
                        color = if (isToday) cs.onPrimaryContainer else cs.onSecondaryContainer,
                    )
                }
            }
        },
        supportingContent = if (others.isNotEmpty()) ({ Text(others.joinToString(" · "), maxLines = 1) }) else null,
        trailingContent = {
            Text(metric.of(d)?.let(metric::format) ?: "—", style = MaterialTheme.typography.titleMedium)
        },
        shapes = ListItemDefaults.segmentedShapes(row.index, row.count),
        colors = ListItemDefaults.segmentedColors(containerColor = cs.surfaceContainer),
    ) {
        Text(
            when (d.id) {
                today -> "Today"
                today - 1 -> "Yesterday"
                else -> dayMillis(d.id).formatDate("EEEE")
            },
        )
    }
}

/** A day's full breakdown against the week before it, plus other apps' workouts that day. */
@Composable
private fun DaySheet(day: HealthDayEntity, days: List<HealthDayEntity>, sessions: List<HealthSessionEntity>, onDismiss: () -> Unit) {
    val week = remember(day, days) { days.filter { it.id in (day.id - 7) until day.id } }
    val start = dayMillis(day.id)
    val dayWorkouts = remember(day, sessions) { sessions.filter { it.startedAt in start until dayMillis(day.id + 1) }.sortedBy { it.startedAt } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(start.formatDate("EEEE, MMMM d"), style = MaterialTheme.typography.headlineSmallEmphasized)
            DayFigures(day, week, "Against the 7 days before", isToday = day.id == LocalDate.now().toEpochDay(), timeline = true)
            if (dayWorkouts.isNotEmpty()) {
                VSpace(20.dp)
                Text("Workouts from other apps", style = MaterialTheme.typography.titleSmallEmphasized)
                dayWorkouts.forEach { s ->
                    VSpace(8.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Outlined.DirectionsRun, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        HSpace(8.dp)
                        Text(s.title.ifBlank { s.typeLabel }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1)
                        Text(
                            "${(s.endedAt - s.startedAt) / 60_000} min · ${s.startedAt.formatDate("h:mm a")}",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
