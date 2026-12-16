package app.stronger.ui.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stronger.data.Session
import app.stronger.data.SessionExercise
import app.stronger.data.SessionSection
import app.stronger.data.exercisesIn
import app.stronger.ui.components.TextInputSheet
import app.stronger.ui.components.VSpace

/** What a section header's menu asks for. */
enum class SectionAction { ADD_EXERCISES, RENAME, MOVE_UP, MOVE_DOWN, DELETE }

/**
 * The header above a section's exercises. In a live workout it shows how many of the section's sets
 * are done; [editable] (templates) adds a menu to add exercises, rename, reorder and delete it.
 */
@Composable
fun SectionHeader(
    section: SessionSection,
    session: Session,
    live: Boolean,
    editable: Boolean,
    onAction: (SectionAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val exercises = session.exercisesIn(section.key)
    val index = session.sections.indexOf(section)
    val summary = when {
        exercises.isEmpty() -> "No exercises yet"
        live -> {
            val sets = exercises.sumOf { it.sets.size }
            "${exercises.sumOf { ex -> ex.sets.count { it.done } }} of $sets sets"
        }
        else -> "${exercises.size} ${if (exercises.size == 1) "exercise" else "exercises"}"
    }
    Column(modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    section.name,
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(summary, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (editable) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Section options for ${section.name}") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        val items = buildList {
                            add(Triple("Add exercises", Icons.Filled.Add, SectionAction.ADD_EXERCISES))
                            add(Triple("Rename", Icons.Filled.Edit, SectionAction.RENAME))
                            if (index > 0) add(Triple("Move section up", Icons.Filled.ArrowUpward, SectionAction.MOVE_UP))
                            if (index < session.sections.lastIndex) add(Triple("Move section down", Icons.Filled.ArrowDownward, SectionAction.MOVE_DOWN))
                        }
                        items.forEach { (text, icon, action) ->
                            DropdownMenuItem(text = { Text(text) }, leadingIcon = { Icon(icon, null) }, onClick = { menu = false; onAction(action) })
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Delete section", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; onAction(SectionAction.DELETE) },
                        )
                    }
                }
            }
        }
        VSpace(4.dp)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** Under an empty section in a template: a shortcut to fill it. */
@Composable
fun EmptySectionHint(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onAdd, modifier = modifier.padding(start = 0.dp)) {
        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
        Text("Add exercises", Modifier.padding(start = 8.dp))
    }
}

/** Names a new section, or renames [initial]. */
@Composable
fun SectionNameSheet(initial: SessionSection?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextInputSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(if (initial == null) "New section" else "Rename section", style = MaterialTheme.typography.headlineSmallEmphasized)
            Text(
                "Sections group a template's exercises, like Back and Biceps in a pull day.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            VSpace(16.dp)
            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("Name") },
                placeholder = { Text("e.g. Back") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onSave(name.trim()) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            VSpace(16.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank()) {
                    Icon(Icons.Filled.Check, null, Modifier.size(18.dp)); Text("Save", Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/** Asks what happens to a deleted section's exercises; an empty section goes without asking. */
@Composable
fun DeleteSectionDialog(section: SessionSection, count: Int, onDismiss: () -> Unit, onDelete: (withExercises: Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete ${section.name}?") },
        text = {
            Text(
                "Keep its ${if (count == 1) "exercise" else "$count exercises"} in the template without a section, or delete ${if (count == 1) "it" else "them"} too."
            )
        },
        confirmButton = {
            TextButton(onClick = { onDelete(true) }) {
                Text(if (count == 1) "Delete with exercise" else "Delete with exercises", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(onClick = { onDelete(false) }) { Text("Keep exercises") }
            }
        },
    )
}

/** Picks the section to move an exercise to; null is "No section". */
@Composable
fun MoveToSectionDialog(session: Session, current: Long?, onDismiss: () -> Unit, onPick: (Long?) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to section") },
        text = {
            Column {
                session.sections.filter { it.key != current }.forEach { s ->
                    ListItem(onClick = { onPick(s.key) }) { Text(s.name) }
                }
                if (current != null) ListItem(onClick = { onPick(null) }) { Text("No section") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** One row of the session list: an exercise, a section's header, or the hint under an empty section. */
sealed interface SectionRow {
    val key: Any

    data class Exercise(val ex: SessionExercise) : SectionRow { override val key: Any get() = ex.key }
    data class Header(val section: SessionSection) : SectionRow { override val key: Any get() = "section-${section.key}" }
    data class Empty(val section: SessionSection) : SectionRow { override val key: Any get() = "empty-${section.key}" }
}

/**
 * The rows to show for [session]: exercises without a section, then each section's header and
 * exercises. Empty sections show (with a hint) only when [showEmpty], in the template editor.
 */
fun sectionRows(session: Session, showEmpty: Boolean): List<SectionRow> = buildList {
    // An exercise naming a section the session doesn't have shows with those without one, never hidden.
    val known = session.sections.map { it.key }.toSet()
    session.exercises.filter { it.sectionKey == null || it.sectionKey !in known }.forEach { add(SectionRow.Exercise(it)) }
    for (section in session.sections) {
        val list = session.exercisesIn(section.key)
        if (list.isEmpty() && !showEmpty) continue
        add(SectionRow.Header(section))
        if (list.isEmpty()) add(SectionRow.Empty(section))
        list.forEach { add(SectionRow.Exercise(it)) }
    }
}

/** Where a dragged exercise lands: [index] among the exercises of [sectionKey] (null: those without a section). */
data class DropSpot(val sectionKey: Long?, val index: Int)

/**
 * Where exercise [dragKey] goes once its centre reaches row [target] of [rows], moving [below] or
 * above where it was. It lands just after the target when moving down, just before it when moving up;
 * a superset it doesn't belong to counts as one block, so it never lands in the middle of it.
 */
fun dropSpot(rows: List<SectionRow>, dragKey: Long, target: Int, below: Boolean): DropSpot? {
    val without = rows.filterNot { it is SectionRow.Exercise && it.ex.key == dragKey }
    val dragged = (rows.firstOrNull { it is SectionRow.Exercise && it.ex.key == dragKey } as? SectionRow.Exercise)?.ex ?: return null
    var t = without.indexOfFirst { it.key == rows.getOrNull(target)?.key }
    if (t < 0) return null
    val hit = without[t]
    if (hit is SectionRow.Exercise && hit.ex.supersetId != null && hit.ex.supersetId != dragged.supersetId) {
        val group = without.indices.filter { (without[it] as? SectionRow.Exercise)?.ex?.supersetId == hit.ex.supersetId }
        t = if (below) group.last() else group.first()
    }
    // The slot is just before row [slot] of [without]; its section is the nearest header above it.
    val slot = if (below) t + 1 else t
    val above = without.take(slot)
    val header = above.lastOrNull { it is SectionRow.Header } as? SectionRow.Header
    val index = above.takeLastWhile { it !is SectionRow.Header }.count { it is SectionRow.Exercise }
    return DropSpot(header?.section?.key, index)
}
