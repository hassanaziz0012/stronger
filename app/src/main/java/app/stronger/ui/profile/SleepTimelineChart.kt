package app.stronger.ui.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.stronger.data.HealthDayEntity
import app.stronger.data.SleepSegment
import app.stronger.data.SleepStage
import app.stronger.data.SleepTimeline
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatDate
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Each stage's colour, shared by the timeline and the stage bar. */
@Composable
fun sleepStageColor(stage: SleepStage): Color = when (stage) {
    SleepStage.AWAKE -> MaterialTheme.colorScheme.error
    SleepStage.REM -> MaterialTheme.colorScheme.tertiary
    SleepStage.LIGHT -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    SleepStage.DEEP -> MaterialTheme.colorScheme.primary
}

/** The night's stages for [day], or empty when its app recorded none. */
fun mainNightStages(day: HealthDayEntity): List<SleepSegment> =
    SleepTimeline.mainNight(SleepTimeline.decode(day.sleepStages), day.sleepStart, day.sleepEnd)

/**
 * The night as a hypnogram: one lane per stage (awake on top, deep at the bottom) against the
 * clock, with a thin line at each change. Tap or drag across it to read a stretch's times.
 */
@Composable
fun SleepTimelineChart(segments: List<SleepSegment>, modifier: Modifier = Modifier) {
    if (segments.isEmpty()) return
    val from = segments.minOf { it.start }
    val to = segments.maxOf { it.end }
    val span = (to - from).coerceAtLeast(60_000L)
    val lanes = SleepStage.entries
    val colors = lanes.associateWith { sleepStageColor(it) }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val link = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val ticks = remember(from, to) { hourTicks(from, to) }
    var picked by remember(segments) { mutableStateOf<SleepSegment?>(null) }

    fun at(x: Float, width: Float): SleepSegment? {
        val t = from + (x / width * span).toLong()
        return segments.firstOrNull { t in it.start until it.end }
            ?: segments.minByOrNull { minOf(kotlin.math.abs(it.start - t), kotlin.math.abs(it.end - t)) }
    }

    Column(modifier.fillMaxWidth()) {
        Text(
            picked?.let { "${it.stage.label} · ${it.start.formatDate("h:mm a")} – ${it.end.formatDate("h:mm a")} · ${hm(it.minutes.coerceAtLeast(1))}" }
                ?: "Tap or drag across the night for each stage's times",
            style = MaterialTheme.typography.bodySmall,
            color = if (picked != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
        )
        VSpace(8.dp)
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.width(48.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                lanes.forEach { stage ->
                    Row(Modifier.height(LANE), verticalAlignment = Alignment.CenterVertically) {
                        Text(stage.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Canvas(
                Modifier.weight(1f).height(LANE * lanes.size + AXIS)
                    .semantics { contentDescription = "Sleep stages from ${from.formatDate("h:mm a")} to ${to.formatDate("h:mm a")}" }
                    .pointerInput(segments) { detectTapGestures { picked = at(it.x, size.width.toFloat()) } }
                    .pointerInput(segments) {
                        detectHorizontalDragGestures(onDragEnd = {}) { change, _ -> picked = at(change.position.x, size.width.toFloat()) }
                    },
            ) {
                val lane = LANE.toPx()
                val chartH = lane * lanes.size
                fun x(t: Long) = ((t - from).toFloat() / span) * size.width
                fun laneTop(s: SleepStage) = lanes.indexOf(s) * lane

                // Lane separators and hour lines.
                for (i in 0..lanes.size) drawLine(grid, Offset(0f, i * lane), Offset(size.width, i * lane), strokeWidth = 1f)
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                ticks.forEach { t ->
                    val tx = x(t)
                    drawLine(grid, Offset(tx, 0f), Offset(tx, chartH), strokeWidth = 1f, pathEffect = dash)
                    val label = measurer.measure(t.formatDate("h a"), labelStyle)
                    val lx = (tx - label.size.width / 2f).coerceIn(0f, size.width - label.size.width)
                    drawText(label, topLeft = Offset(lx, chartH + 4.dp.toPx()))
                }

                // A thin line at each change of stage, then the stretches over it.
                segments.zipWithNext().forEach { (a, b) ->
                    if (b.start - a.end > 5 * 60_000L || a.stage == b.stage) return@forEach
                    val tx = x(b.start)
                    val y1 = laneTop(a.stage) + lane / 2
                    val y2 = laneTop(b.stage) + lane / 2
                    drawLine(link, Offset(tx, minOf(y1, y2)), Offset(tx, maxOf(y1, y2)), strokeWidth = 1.5.dp.toPx())
                }
                val inset = lane * 0.14f
                segments.forEach { s ->
                    val left = x(s.start)
                    val w = (x(s.end) - left).coerceAtLeast(1.5.dp.toPx())
                    val selected = picked == s
                    drawRoundRect(
                        colors.getValue(s.stage),
                        topLeft = Offset(left, laneTop(s.stage) + inset),
                        size = Size(w, lane - inset * 2),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                        alpha = if (picked == null || selected) 1f else 0.55f,
                    )
                }
                picked?.let { s ->
                    val mid = x(s.start) + (x(s.end) - x(s.start)) / 2
                    drawLine(colors.getValue(s.stage), Offset(mid, 0f), Offset(mid, chartH), strokeWidth = 1.dp.toPx())
                }
            }
        }
    }
}

private val LANE = 28.dp
private val AXIS = 20.dp

/** Whole hours between [from] and [to], every 1, 2 or 3 hours so about five fit. */
internal fun hourTicks(from: Long, to: Long, zone: ZoneId = ZoneId.systemDefault()): List<Long> {
    val hours = (to - from) / 3_600_000.0
    val step = when { hours <= 6 -> 1L; hours <= 12 -> 2L; else -> 3L }
    var t = Instant.ofEpochMilli(from).atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1)
    while (t.hour % step.toInt() != 0) t = t.plusHours(1)
    val out = mutableListOf<Long>()
    while (t.toInstant().toEpochMilli() < to) {
        out += t.toInstant().toEpochMilli()
        t = t.plusHours(step)
    }
    return out
}
