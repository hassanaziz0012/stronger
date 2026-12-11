package app.stronger.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stronger.data.ProgressionEntity
import app.stronger.data.SessionExercise
import app.stronger.data.SetEntity
import app.stronger.data.SetType
import app.stronger.data.TrackingType
import app.stronger.data.active
import app.stronger.data.nextStep
import app.stronger.data.readyForNextStep
import app.stronger.data.readyForNextStepNow
import app.stronger.ui.formatSeconds

/** A step's goal as text: "30 s" for timed exercises, "8 reps" otherwise. */
fun stepGoalText(goal: Int, tracking: TrackingType): String =
    if (tracking == TrackingType.DURATION) formatSeconds(goal) else "$goal reps"

/**
 * The progression step an exercise is done at, under its name: tap to pick another step. In a live
 * workout it also says when you've earned the next step, and moves you up on a tap.
 *
 * [steps] are this exercise's steps; [currentId] is the exercise's current step (what the next
 * workout starts at). [onPick] picks a step for this workout; [onMoveUpNextTime] only changes the
 * current step, for when today's sets are already done. Null [onPick] shows the step read-only.
 */
@Composable
fun StepRow(
    ex: SessionExercise,
    steps: List<ProgressionEntity>,
    currentId: Long?,
    tracking: TrackingType,
    live: Boolean,
    previous: List<SetEntity>?,
    onPick: ((Long) -> Unit)?,
    onMoveUpNextTime: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = steps.active()
    if (active.isEmpty() && ex.progressionId == null) return
    val shownId = ex.progressionId ?: currentId
    val step = steps.firstOrNull { it.id == shownId }
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Box {
            Row(
                Modifier.clip(RoundedCornerShape(8.dp))
                    .let { if (onPick != null) it.clickable { open = true } else it }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val position = active.indexOfFirst { it.id == shownId }
                Text(
                    (if (position >= 0) "Step ${position + 1} of ${active.size}: " else "Step: ") + (step?.name ?: "none"),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (onPick != null) Icon(Icons.Filled.ArrowDropDown, "Change step", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onPick != null) DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                active.forEachIndexed { i, s ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text("${i + 1}. ${s.name}")
                                s.advanceGoal?.let {
                                    Text("Move on at ${stepGoalText(it, tracking)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                        leadingIcon = { if (s.id == shownId) Icon(Icons.Filled.Check, null) else Box(Modifier.size(24.dp)) },
                        onClick = { open = false; if (s.id != shownId) onPick(s.id) },
                    )
                }
            }
        }
        if (!live || step == null) return@Column
        val next = nextStep(steps, step.id) ?: return@Column
        val working = ex.sets.filter { it.type == SetType.NORMAL || it.type == SetType.FAILURE }
        val finished = working.isNotEmpty() && working.all { it.done }
        val movedUp = currentId == next.id
        val (text, action) = when {
            finished && movedUp -> "Next time: ${next.name}" to null
            finished && readyForNextStepNow(ex, step, tracking) -> "Ready for ${next.name} next time" to { onMoveUpNextTime(next.id) }
            !finished && readyForNextStep(previous, step, tracking) && onPick != null -> "Ready for ${next.name}" to { onPick(next.id) }
            else -> return@Column
        }
        Row(
            Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .let { m -> if (action != null) m.clickable(onClick = action) else m }
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.ArrowUpward, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Text(
                " $text" + if (action != null) " · Move up" else "",
                style = MaterialTheme.typography.labelLargeEmphasized, color = MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
