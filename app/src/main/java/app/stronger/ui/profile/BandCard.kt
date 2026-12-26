package app.stronger.ui.profile

import android.content.Context
import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.stronger.container
import app.stronger.data.HealthDayEntity
import app.stronger.data.SleepStage
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatDate
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate

internal fun hm(minutes: Int) = "${minutes / 60}h ${minutes % 60}m"

/**
 * Today's activity, last night's sleep with its stages, and heart figures, from the stored daily
 * rows (which take a band's or watch's figures over the phone's), each against the week before.
 */
@Composable
fun BandCard(enabled: Boolean, onOpen: () -> Unit) {
    val c = LocalContext.current.container
    if (!enabled || !c.health.available) return
    val todayId = LocalDate.now().toEpochDay()
    val days by remember(todayId) { c.db.health().observeDays(todayId - 7, todayId) }.collectAsStateWithLifecycle(emptyList())
    val today = days.lastOrNull { it.id == todayId }
    val week = days.filter { it.id < todayId }
    if (today == null && week.isEmpty()) return

    Surface(onClick = onOpen, shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(20.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Today and last night", style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Health history", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DayFigures(today, week, "Against your last 7 days", isToday = true)
        }
    }
}

/**
 * One day's sleep (with stages), activity and heart figures, each with the average of [week]
 * beneath it. [isToday] adds a hint when sleep or heart rate hasn't synced yet.
 */
@Composable
fun DayFigures(today: HealthDayEntity?, week: List<HealthDayEntity>, against: String, isToday: Boolean = false, timeline: Boolean = false) {
    fun <T : Number> avg(f: (HealthDayEntity) -> T?): Double? = week.mapNotNull(f).takeIf { it.isNotEmpty() }?.map { it.toDouble() }?.average()
    Column(Modifier.fillMaxWidth()) {
        Text(
            against + (sourceName(today?.source)?.let { " · from $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        today?.sleepMinutes?.let { asleep ->
            VSpace(16.dp)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(hm(asleep), style = MaterialTheme.typography.headlineSmallEmphasized)
                Text(
                    "  asleep" + (avg { it.sleepMinutes }?.let { " · avg ${hm(it.toInt())}" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            if (today.sleepStart != null && today.sleepEnd != null) {
                Text(
                    "${today.sleepStart.formatDate("h:mm a")} – ${today.sleepEnd.formatDate("h:mm a")}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val night = if (timeline) remember(today) { mainNightStages(today) } else emptyList()
            if (night.isNotEmpty()) {
                VSpace(16.dp)
                SleepTimelineChart(night)
                VSpace(8.dp)
                StageLegend(today)
            } else SleepStages(today)
        }

        val activity = listOfNotNull(
            today?.steps?.let { Triple("%,d".format(Locale.US, it), "Steps", avg { d -> d.steps }?.let { a -> "%,d".format(Locale.US, a.toLong()) }) },
            today?.distanceM?.let { Triple("%.1f km".format(Locale.US, it / 1000), "Distance", avg { d -> d.distanceM }?.let { a -> "%.1f".format(Locale.US, a / 1000) }) },
            today?.activeKcal?.let { Triple("${it.toInt()}", "Active kcal", avg { d -> d.activeKcal }?.let { a -> "${a.toInt()}" }) },
        )
        if (activity.isNotEmpty()) { VSpace(16.dp); FigureRow(activity) }

        val heart = listOfNotNull(
            (today?.restingHeartRate ?: week.lastOrNull()?.restingHeartRate?.takeIf { isToday })?.let { Triple("$it", "Resting bpm", avg { d -> d.restingHeartRate }?.let { a -> "${a.toInt()}" }) },
            today?.heartRateAvg?.let { Triple("${today.heartRateMin}–${today.heartRateMax}", "Heart rate", "avg $it") },
            (today?.spo2 ?: week.lastOrNull()?.spo2?.takeIf { isToday })?.let { Triple("${"%.0f".format(Locale.US, it)}%", "SpO₂", avg { d -> d.spo2 }?.let { a -> "%.0f%%".format(Locale.US, a) }) },
            (today?.hrvMs ?: week.lastOrNull()?.hrvMs?.takeIf { isToday })?.let { Triple("${it.toInt()} ms", "HRV", avg { d -> d.hrvMs }?.let { a -> "${a.toInt()}" }) },
        )
        if (heart.isNotEmpty()) { VSpace(16.dp); FigureRow(heart) }

        val missing = listOfNotNull(
            "sleep".takeIf { today?.sleepMinutes == null },
            "heart rate".takeIf { heart.isEmpty() },
        )
        if (isToday && missing.isNotEmpty()) {
            VSpace(16.dp)
            Text(
                "No ${missing.joinToString(" or ")} yet. It shows here once your band or watch syncs to Health Connect.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FigureRow(items: List<Triple<String, String, String?>>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        items.forEach { (value, label, average) ->
            Column(Modifier.weight(1f)) {
                Text(value, style = MaterialTheme.typography.titleLargeEmphasized)
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                average?.let { Text("avg $it".replace("avg avg", "avg"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
            }
        }
    }
}

private fun stageMinutes(d: HealthDayEntity) = listOf(
    SleepStage.DEEP to (d.sleepDeepMinutes ?: 0), SleepStage.LIGHT to (d.sleepLightMinutes ?: 0),
    SleepStage.REM to (d.sleepRemMinutes ?: 0), SleepStage.AWAKE to (d.sleepAwakeMinutes ?: 0),
).filter { it.second > 0 }

@Composable
private fun SleepStages(d: HealthDayEntity) {
    val stages = stageMinutes(d)
    if (stages.size < 2) return
    val total = stages.sumOf { it.second }.toFloat()
    VSpace(10.dp)
    Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        stages.forEach { (stage, m) -> Box(Modifier.weight(m / total).fillMaxHeight().background(sleepStageColor(stage))) }
    }
    VSpace(6.dp)
    StageLegend(d)
}

@Composable
private fun StageLegend(d: HealthDayEntity) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        stageMinutes(d).forEach { (stage, m) -> Legend(sleepStageColor(stage), "${stage.label} ${hm(m)}") }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(" $text", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun sourceName(source: String?): String? {
    val pkg = source?.split(',')?.firstOrNull { it.isNotBlank() } ?: return null
    return appName(LocalContext.current, pkg)
}

/** The name of the app [pkg], or null when it isn't installed. */
internal fun appName(context: Context, pkg: String): String? =
    runCatching { context.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } }.getOrNull()
