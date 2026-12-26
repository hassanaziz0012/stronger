package app.stronger.ui.exercises

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stronger.data.ExerciseEntity
import app.stronger.data.ProgressionEntity
import app.stronger.data.TrackingType
import app.stronger.data.active
import app.stronger.ui.components.TextInputSheet
import app.stronger.ui.components.VSpace
import app.stronger.ui.workout.stepGoalText

/** One line on a step's goals, e.g. "Start at 1 s · move on at 10 s"; empty when it has none. */
fun stepGoalsLine(p: ProgressionEntity, tracking: TrackingType): String = listOfNotNull(
    p.startGoal?.let { "Start at ${stepGoalText(it, tracking)}" },
    p.advanceGoal?.let { "move on at ${stepGoalText(it, tracking)}" },
).joinToString(" · ").replaceFirstChar { it.uppercase() }

/**
 * The exercise's progression: its steps, easiest first, with the one you're on marked. Tap a step
 * to move to it; each step's menu edits, reorders or removes it.
 */
@Composable
fun ProgressionsCard(
    e: ExerciseEntity,
    steps: List<ProgressionEntity>,
    unlabelledWorkouts: Int,
    onPick: (Long) -> Unit,
    onAdd: (name: String, notes: String, startGoal: Int?, advanceGoal: Int?) -> Unit,
    onSave: (List<ProgressionEntity>) -> Unit,
    onRemove: (ProgressionEntity) -> Unit,
    onLabelHistory: (Long) -> Unit,
) {
    val active = steps.active()
    var adding by rememberSaveable { mutableStateOf(false) }
    // Steps by id, so an open form survives a rotation.
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }
    var labelling by rememberSaveable { mutableStateOf(false) }
    val goals = e.tracking != TrackingType.DISTANCE_DURATION

    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(vertical = 16.dp).fillMaxWidth()) {
            Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Progression", style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(
                        if (active.isEmpty()) "Easier to harder versions of this exercise, to work through one at a time"
                        else "Tap a step to move to it. Records and history are kept per step.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Add step") }
            }
            if (active.isNotEmpty()) VSpace(4.dp)
            active.forEachIndexed { i, p ->
                val current = p.id == e.currentProgressionId
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = current, role = Role.RadioButton, onClick = { if (!current) onPick(p.id) })
                        .padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = current, onClick = null, modifier = Modifier.padding(horizontal = 12.dp))
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(
                            "${i + 1}. ${p.name}", maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = if (current) MaterialTheme.typography.bodyLargeEmphasized else MaterialTheme.typography.bodyLarge,
                        )
                        val line = listOf(stepGoalsLine(p, e.tracking), p.notes).filter { it.isNotBlank() }.joinToString("\n")
                        if (line.isNotEmpty()) {
                            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    StepMenu(
                        canMoveUp = i > 0, canMoveDown = i < active.lastIndex,
                        onEdit = { editing = p.id },
                        onMove = { by ->
                            val list = active.toMutableList()
                            list.add(i + by, list.removeAt(i))
                            onSave(list + steps.filter { it.isArchived })
                        },
                        onRemove = { removing = p.id },
                    )
                }
            }
            if (active.isNotEmpty() && unlabelledWorkouts > 0) {
                Text(
                    "$unlabelledWorkouts past workout${if (unlabelledWorkouts == 1) " has" else "s have"} no step · Label",
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 20.dp, top = 8.dp).clickable { labelling = true },
                )
            }
        }
    }

    if (adding) {
        StepEditorSheet(
            exercise = e, initial = null, goals = goals, onDismiss = { adding = false },
            onSave = { name, notes, start, advance -> adding = false; onAdd(name, notes, start, advance) },
        )
    }
    active.firstOrNull { it.id == editing }?.let { p ->
        StepEditorSheet(
            exercise = e, initial = p, goals = goals, onDismiss = { editing = null },
            onSave = { name, notes, start, advance ->
                editing = null
                onSave(active.map { if (it.id == p.id) it.copy(name = name, notes = notes, startGoal = start, advanceGoal = advance) else it } + steps.filter { it.isArchived })
            },
        )
    }
    active.firstOrNull { it.id == removing }?.let { p ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${p.name}?") },
            text = { Text("Workouts done at this step keep their label and records.") },
            confirmButton = { TextButton(onClick = { removing = null; onRemove(p) }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    if (labelling) LabelHistoryDialog(unlabelledWorkouts, active, e.currentProgressionId, onDismiss = { labelling = false }, onLabel = { labelling = false; onLabelHistory(it) })
}

@Composable
private fun StepMenu(canMoveUp: Boolean, canMoveDown: Boolean, onEdit: () -> Unit, onMove: (Int) -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "Step options") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { open = false; onEdit() })
            if (canMoveUp) DropdownMenuItem(text = { Text("Move earlier") }, leadingIcon = { Icon(Icons.Filled.ArrowUpward, null) }, onClick = { open = false; onMove(-1) })
            if (canMoveDown) DropdownMenuItem(text = { Text("Move later") }, leadingIcon = { Icon(Icons.Filled.ArrowDownward, null) }, onClick = { open = false; onMove(1) })
            DropdownMenuItem(
                text = { Text("Remove", color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { open = false; onRemove() },
            )
        }
    }
}

/** Asks which step the workouts logged before the progression existed were done at. */
@Composable
private fun LabelHistoryDialog(count: Int, steps: List<ProgressionEntity>, currentId: Long?, onDismiss: () -> Unit, onLabel: (Long) -> Unit) {
    var pick by rememberSaveable { mutableStateOf(currentId ?: steps.firstOrNull()?.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Which step were your past workouts?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "$count workout${if (count == 1) " was" else "s were"} logged before this progression. Labelling them keeps their records with that step.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                VSpace(8.dp)
                steps.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = pick == p.id, role = Role.RadioButton, onClick = { pick = p.id }).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = pick == p.id, onClick = null)
                        Text(p.name, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { pick?.let(onLabel) }, enabled = pick != null) { Text("Label them") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Leave unlabelled") } },
    )
}

/** Adds or edits a step: its name, notes, and the goals to start it at and to move on from it. */
@Composable
private fun StepEditorSheet(
    exercise: ExerciseEntity,
    initial: ProgressionEntity?,
    goals: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, notes: String, startGoal: Int?, advanceGoal: Int?) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial?.name ?: "") }
    var notes by rememberSaveable { mutableStateOf(initial?.notes ?: "") }
    var start by rememberSaveable { mutableStateOf(initial?.startGoal?.toString() ?: "") }
    var advance by rememberSaveable { mutableStateOf(initial?.advanceGoal?.toString() ?: "") }
    val unit = if (exercise.tracking == TrackingType.DURATION) "seconds" else "reps"
    fun parse(s: String) = s.trim().toIntOrNull()?.takeIf { it > 0 }

    TextInputSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(if (initial == null) "Add step" else "Edit step", style = MaterialTheme.typography.headlineSmallEmphasized)
            Text(exercise.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            VSpace(16.dp)
            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("Name") },
                placeholder = { Text("e.g. One hand") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            VSpace(8.dp)
            OutlinedTextField(
                value = notes, onValueChange = { notes = it }, label = { Text("Notes") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            if (goals) {
                VSpace(8.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = start, onValueChange = { start = it.filter(Char::isDigit) }, label = { Text("Start at") },
                        suffix = { Text(unit) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = advance, onValueChange = { advance = it.filter(Char::isDigit) }, label = { Text("Move on at") },
                        suffix = { Text(unit) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "Optional. Start at fills your first sets at this step. Move on at is what every working set needs before the next step is suggested.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
            }
            VSpace(16.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = { onSave(name.trim(), notes.trim(), parse(start), parse(advance)) }, enabled = name.isNotBlank()) {
                    Icon(Icons.Filled.Check, null, Modifier.size(18.dp)); Text("Save", Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}
