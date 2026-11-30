package app.stronger.ui.profile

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
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.stronger.container
import app.stronger.data.HealthDayEntity
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatDate
import java.time.LocalDate
import kotlinx.coroutines.delay

internal fun hm(minutes: Int) = "${minutes / 60}h ${minutes % 60}m"

/**
 * Today's activity, last night's sleep with its stages, and heart figures, from the stored daily
 * rows (which take a band's or watch's figures over the phone's), each against the week before.
 */
@Composable
fun BandCard(enabled: Boolean, onOpen: () -> Unit) {
    val c = LocalContext.current.container
    if (!enabled || !c.health.available) return
    val days by produceState(emptyList<HealthDayEntity>()) {
        while (true) {
            val today = LocalDate.now().toEpochDay()
            value = runCatching { c.db.health().days(today - 7, today) }.getOrDefault(emptyList()).sortedBy { it.id }
            delay(30_000)
        }
    }
    val todayId = LocalDate.now().toEpochDay()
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
fun DayFigures(today: HealthDayEntity?, week: List<HealthDayEntity>, against: String, isToday: Boolean = false) {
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
            SleepStages(today)
        }

        val activity = listOfNotNull(
            today?.steps?.let { Triple("%,d".format(it), "Steps", avg { d -> d.steps }?.let { a -> "%,d".format(a.toLong()) }) },
            today?.distanceM?.let { Triple("%.1f km".format(it / 1000), "Distance", avg { d -> d.distanceM }?.let { a -> "%.1f".format(a / 1000) }) },
            today?.activeKcal?.let { Triple("${it.toInt()}", "Active kcal", avg { d -> d.activeKcal }?.let { a -> "${a.toInt()}" }) },
        )
        if (activity.isNotEmpty()) { VSpace(16.dp); FigureRow(activity) }

        val heart = listOfNotNull(
            (today?.restingHeartRate ?: week.lastOrNull()?.restingHeartRate?.takeIf { isToday })?.let { Triple("$it", "Resting bpm", avg { d -> d.restingHeartRate }?.let { a -> "${a.toInt()}" }) },
            today?.heartRateAvg?.let { Triple("${today.heartRateMin}–${today.heartRateMax}", "Heart rate", "avg $it") },
            (today?.spo2 ?: week.lastOrNull()?.spo2?.takeIf { isToday })?.let { Triple("${"%.0f".format(it)}%", "SpO₂", avg { d -> d.spo2 }?.let { a -> "%.0f%%".format(a) }) },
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

@Composable
private fun SleepStages(d: HealthDayEntity) {
    val stages = listOf(
        Triple("Deep", d.sleepDeepMinutes ?: 0, MaterialTheme.colorScheme.primary),
        Triple("Light", d.sleepLightMinutes ?: 0, MaterialTheme.colorScheme.primaryContainer),
        Triple("REM", d.sleepRemMinutes ?: 0, MaterialTheme.colorScheme.tertiary),
        Triple("Awake", d.sleepAwakeMinutes ?: 0, MaterialTheme.colorScheme.errorContainer),
    ).filter { it.second > 0 }
    if (stages.size < 2) return
    val total = stages.sumOf { it.second }.toFloat()
    VSpace(10.dp)
    Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        stages.forEach { (_, m, color) -> Box(Modifier.weight(m / total).fillMaxHeight().background(color)) }
    }
    VSpace(6.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        stages.forEach { (label, m, color) -> Legend(color, "$label ${hm(m)}") }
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
    val context = LocalContext.current
    return runCatching { context.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } }.getOrNull()
}
