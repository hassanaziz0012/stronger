package app.stronger.ui.components

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.stronger.data.ExerciseEntity
import app.stronger.data.FocusMetric
import app.stronger.data.MetricReading
import app.stronger.data.MetricUnit
import app.stronger.data.WeightUnit
import app.stronger.data.defaultFocus
import app.stronger.data.focus
import app.stronger.data.isAssisted
import app.stronger.ui.clean
import app.stronger.ui.formatClock
import app.stronger.ui.formatCompact
import app.stronger.ui.fromKg
import kotlin.math.abs
import kotlin.math.roundToInt

fun formatMetric(metric: FocusMetric, v: Double, unit: WeightUnit): String = when (metric.unit) {
    MetricUnit.WEIGHT -> "${formatCompact(unit.fromKg(v))} ${unit.label}"
    MetricUnit.REPS -> if (v == Math.floor(v)) v.toInt().toString() else ((v * 10).roundToInt() / 10.0).clean()
    MetricUnit.SECONDS -> formatClock(v.roundToInt().toLong())
    MetricUnit.DISTANCE -> "${((v * 100).roundToInt() / 100.0).clean()} km"
}

/** Focus metrics as small chips: today's value and the change since last session, or last session's while there's nothing yet. */
@Composable
fun FocusChips(readings: List<MetricReading>, unit: WeightUnit, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    if (readings.isEmpty()) return
    val up = MaterialTheme.colorScheme.primary
    val down = MaterialTheme.colorScheme.error
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        readings.forEach { r ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
            ) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = muted)) { append(r.metric.label + " ") }
                        when {
                            r.value != null -> append(formatMetric(r.metric, r.value, unit))
                            r.last != null -> withStyle(SpanStyle(color = muted)) { append("last ${formatMetric(r.metric, r.last, unit)}") }
                            else -> withStyle(SpanStyle(color = muted)) { append("—") }
                        }
                        r.changePct?.let { pct ->
                            val shown = (abs(pct) * 10).roundToInt() / 10.0
                            when {
                                shown == 0.0 -> withStyle(SpanStyle(color = muted)) { append(" · same as last") }
                                pct > 0 -> withStyle(SpanStyle(color = up)) { append(" ↑${shown.clean(1)}%") }
                                else -> withStyle(SpanStyle(color = down)) { append(" ↓${shown.clean(1)}%") }
                            }
                        }
                    },
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/** Picks which focus metrics an exercise shows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusPickerSheet(exercise: ExerciseEntity, onSave: (String?) -> Unit, onDismiss: () -> Unit) {
    val options = FocusMetric.entries.filter { it.appliesTo(exercise.tracking, exercise.isAssisted) }
    val chosen = remember { mutableStateListOf<FocusMetric>().apply { addAll(exercise.focus) } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("Focus metrics", style = MaterialTheme.typography.titleLargeEmphasized)
            Text(
                "Shown beside ${exercise.name} in workouts and history, with the change since last session. Warm-ups don't count.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            options.forEach { m ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .toggleable(value = m in chosen, role = Role.Checkbox) { on -> if (on) chosen.add(m) else chosen.remove(m) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = m in chosen, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                    Text(m.label, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onSave(null); onDismiss() }) {
                    Text("Default (${defaultFocus(exercise.tracking, exercise.isAssisted).label})")
                }
                Button(onClick = {
                    onSave(app.stronger.data.encodeFocus(options.filter { it in chosen }))
                    onDismiss()
                }) { Text("Save") }
            }
        }
    }
}
