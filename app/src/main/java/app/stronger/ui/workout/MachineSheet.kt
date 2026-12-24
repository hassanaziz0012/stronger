package app.stronger.ui.workout

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stronger.container
import app.stronger.data.MachineEntity
import app.stronger.data.WeightUnit
import app.stronger.data.active
import app.stronger.ui.clean
import app.stronger.ui.components.TextInputSheet
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatWeightWithUnit
import app.stronger.ui.fromKg
import app.stronger.ui.toKg
import kotlinx.coroutines.launch

/** The machine an exercise is counted in plates on, under its name; null [onClick] shows it read-only. */
@Composable
fun MachineRow(name: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(8.dp)).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "On $name", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (onClick != null) Icon(Icons.Filled.ArrowDropDown, "Change machine", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What the sheet shows: the list to pick from, or the form for a new machine (null) or an old one. */
private sealed interface MachineView {
    data object Pick : MachineView
    data class Edit(val machine: MachineEntity?) : MachineView
}

/**
 * Picks what an exercise is measured in: weight, or plates on one of your machines. Also adds and
 * edits machines. [unit] is the weight unit from settings; [note] says what a pick does here.
 */
@Composable
fun MachineSheet(exerciseName: String, current: Long?, unit: WeightUnit, note: String, onPick: (Long?) -> Unit, onDismiss: () -> Unit) {
    val c = LocalContext.current.container
    val repo = c.repo
    val scope = rememberCoroutineScope()
    val all by repo.machines.collectAsStateWithLifecycle(emptyList())
    var view by remember { mutableStateOf<MachineView>(MachineView.Pick) }
    TextInputSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp).navigationBarsPadding()) {
            when (val v = view) {
                MachineView.Pick -> PickMachine(
                    exerciseName, all.filter { !it.isArchived || it.id == current }, current, unit, note,
                    onPick = { if (it != current) onPick(it); onDismiss() },
                    onEdit = { view = MachineView.Edit(it) },
                )
                is MachineView.Edit -> MachineForm(
                    v.machine, unit,
                    onCancel = { view = MachineView.Pick },
                    onSave = { name, plateKg ->
                        val old = v.machine
                        scope.launch {
                            if (old == null) { onPick(repo.addMachine(name, plateKg)); onDismiss() }
                            else { repo.saveMachine(old.copy(name = name, plateKg = plateKg)); view = MachineView.Pick }
                        }
                    },
                    onRemove = {
                        scope.launch {
                            v.machine?.let { repo.removeMachine(it.id, c.active.session.value) }
                            if (v.machine?.id == current) { onPick(null); onDismiss() } else view = MachineView.Pick
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PickMachine(
    exerciseName: String, machines: List<MachineEntity>, current: Long?, unit: WeightUnit, note: String,
    onPick: (Long?) -> Unit, onEdit: (MachineEntity?) -> Unit,
) {
    Column(Modifier.padding(horizontal = 24.dp)) {
        Text("Count plates", style = MaterialTheme.typography.headlineSmallEmphasized)
        Text(exerciseName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        VSpace(8.dp)
        Text(
            "For machines with no weights written on the plates. Each machine keeps its own records, targets and progress.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    VSpace(8.dp)
    Choice(selected = current == null, title = "Weight in ${unit.label}", detail = null, onClick = { onPick(null) })
    machines.forEach { m ->
        Choice(
            selected = m.id == current, title = m.name,
            detail = m.plateKg?.let { "1 plate = ${formatWeightWithUnit(it, unit)}" } ?: "Counted in plates",
            onClick = { onPick(m.id) }, onEdit = { onEdit(m) },
        )
    }
    TextButton(onClick = { onEdit(null) }, modifier = Modifier.padding(horizontal = 12.dp)) {
        Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text("Add a machine", Modifier.padding(start = 8.dp))
    }
    Text(
        note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

@Composable
private fun Choice(selected: Boolean, title: String, detail: String?, onClick: () -> Unit, onEdit: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(start = 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onEdit != null) IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Edit $title") }
    }
}

@Composable
private fun MachineForm(machine: MachineEntity?, unit: WeightUnit, onCancel: () -> Unit, onSave: (String, Double?) -> Unit, onRemove: () -> Unit) {
    var name by remember { mutableStateOf(machine?.name ?: "") }
    val before = machine?.plateKg?.let { unit.fromKg(it).clean(2) } ?: ""
    var plate by remember { mutableStateOf(before) }
    Column(Modifier.padding(horizontal = 24.dp)) {
        Text(if (machine == null) "Add a machine" else "Edit machine", style = MaterialTheme.typography.headlineSmallEmphasized)
        VSpace(16.dp)
        OutlinedTextField(
            value = name, onValueChange = { name = it }, label = { Text("Name") }, placeholder = { Text("e.g. Blue chest press") }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), modifier = Modifier.fillMaxWidth(),
        )
        VSpace(8.dp)
        OutlinedTextField(
            value = plate, onValueChange = { plate = it.replace(',', '.') }, label = { Text("One plate weighs") }, suffix = { Text(unit.label) }, singleLine = true,
            supportingText = {
                Text("Leave empty if you don't know. Once you fill it in, every set done here also counts towards your volume, past ones too.")
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
        )
        VSpace(16.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (machine != null) {
                TextButton(onClick = onRemove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                Row(Modifier.weight(1f)) {}
            }
            TextButton(onClick = onCancel) { Text("Cancel") }
            Button(
                // An untouched weight is saved as it was, not as rounded for showing.
                onClick = { onSave(name.trim(), if (plate == before) machine?.plateKg else plate.toDoubleOrNull()?.takeIf { it > 0 }?.let(unit::toKg)) },
                enabled = name.isNotBlank() && (plate.isBlank() || (plate.toDoubleOrNull() ?: 0.0) > 0),
            ) { Text("Save") }
        }
    }
}
