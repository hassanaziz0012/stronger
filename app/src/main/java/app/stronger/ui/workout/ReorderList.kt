package app.stronger.ui.workout

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.stronger.data.SessionExercise
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * An exercise being held and dragged: where the finger is, and where the exercise would land.
 * Every row of the names-only list has the same height, so places are plain arithmetic. A slot is a
 * position among [rows], which leave out the dragged exercise: slot 0 is before the first of them.
 * Heights are pixels from the top of the list's area.
 */
@Stable
class ReorderState(val dragged: SessionExercise, allRows: List<SectionRow>, grabbedAt: Float, private val slop: Float) {
    private val shown = allRows.filter { it !is SectionRow.Empty }
    val rows = shown.filter { it.key != dragged.key }
    val startSlot = shown.indexOfFirst { it.key == dragged.key }.coerceAtLeast(0)

    var slot by mutableIntStateOf(startSlot)
        private set
    var fingerY by mutableFloatStateOf(grabbedAt)
        private set
    /** Row height including the gap below it; 0 until [fit]. */
    var pitch by mutableFloatStateOf(0f)
        private set
    /** Where the first row starts; negative once a list too long for the screen is scrolled. */
    var top by mutableFloatStateOf(0f)
        private set

    private val startY = grabbedAt
    private var viewport = 0f
    // Until the finger really moves, letting go leaves the order alone.
    private var moved = false

    /** Sizes the rows to fit [height] if they can, and puts the held exercise's row as near the finger as that allows. */
    fun fit(height: Float, minPitch: Float, maxPitch: Float) {
        viewport = height
        pitch = (height / (rows.size + 1)).coerceIn(minPitch, maxPitch)
        top = clampTop(if (moved) top else startY - (startSlot + 0.5f) * pitch)
        if (moved) retarget()
    }

    /** Moves the finger; true when the exercise would now land somewhere else. */
    fun drag(dy: Float): Boolean {
        fingerY += dy
        if (abs(fingerY - startY) > slop) moved = true
        return moved && retarget()
    }

    /** Scrolls a list that's too long while the finger is within [edge] of its top or bottom, faster nearer the end. */
    fun scrollAtEdge(edge: Float, maxStep: Float): Boolean {
        if (!moved) return false
        val step = when {
            fingerY < edge -> (edge - fingerY) / edge
            fingerY > viewport - edge -> (viewport - edge - fingerY) / edge
            else -> return false
        }.coerceIn(-1f, 1f) * maxStep
        val next = clampTop(top + step)
        if (next == top) return false
        top = next
        return retarget()
    }

    private fun clampTop(y: Float): Float {
        val spare = viewport - (rows.size + 1) * pitch
        return y.coerceIn(minOf(spare, 0f), maxOf(spare, 0f))
    }

    private fun retarget(): Boolean {
        if (pitch <= 0f) return false
        val next = nearestSlot(rows, dragged, (fingerY - top) / pitch - 0.5f)
        return (next != slot).also { slot = next }
    }
}

/**
 * Shown over the workout while an exercise is dragged: only the names, so (nearly) all of them fit on
 * the screen. The held one follows the finger and the others make room where it would land.
 */
@Composable
fun ReorderList(state: ReorderState, nameOf: (SessionExercise) -> String, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).navigationBarsPadding().clipToBounds().padding(horizontal = 12.dp)
            .semantics { contentDescription = "Reordering exercises" },
    ) {
        val height = constraints.maxHeight.toFloat()
        remember(state, height, density) {
            with(density) {
                val scale = fontScale.coerceAtLeast(1f)
                state.fit(height, minPitch = 42.dp.toPx() * scale, maxPitch = 60.dp.toPx() * scale)
            }
        }
        LaunchedEffect(state) {
            val edge = with(density) { 72.dp.toPx() }
            val step = with(density) { 8.dp.toPx() }
            while (true) {
                if (state.scrollAtEdge(edge, step)) haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                delay(16)
            }
        }
        val rowHeight = with(density) { state.pitch.toDp() } - 6.dp
        Box(
            Modifier.offset { IntOffset(0, (state.top + state.slot * state.pitch).roundToInt()) }.fillMaxWidth().height(rowHeight)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest, RowShape),
        )
        state.rows.forEachIndexed { i, row ->
            key(row.key) {
                val place by animateFloatAsState((if (i >= state.slot) i + 1 else i).toFloat(), label = "place")
                val at = Modifier.offset { IntOffset(0, (state.top + place * state.pitch).roundToInt()) }
                when (row) {
                    is SectionRow.Header -> Box(at.fillMaxWidth().height(rowHeight).padding(horizontal = 8.dp), contentAlignment = Alignment.BottomStart) {
                        Text(
                            row.section.name, style = MaterialTheme.typography.titleMediumEmphasized,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    is SectionRow.Exercise -> NameRow(nameOf(row.ex), row.ex.supersetId != null, rowHeight, at)
                    is SectionRow.Empty -> Unit
                }
            }
        }
        NameRow(
            nameOf(state.dragged), state.dragged.supersetId != null, rowHeight, held = true,
            modifier = Modifier.offset {
                IntOffset(0, (state.fingerY - state.pitch / 2).coerceIn(0f, (height - state.pitch).coerceAtLeast(0f)).roundToInt())
            },
        )
    }
}

private val RowShape = RoundedCornerShape(16.dp)

@Composable
private fun NameRow(name: String, superset: Boolean, height: Dp, modifier: Modifier = Modifier, held: Boolean = false) {
    Surface(
        shape = RowShape,
        color = if (held) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = if (held) 8.dp else 0.dp,
        modifier = modifier.fillMaxWidth().height(height),
    ) {
        Box(contentAlignment = Alignment.CenterStart) {
            if (superset) {
                Box(Modifier.padding(start = 6.dp).width(4.dp).height(height - 16.dp).background(MaterialTheme.colorScheme.tertiary, RoundedCornerShape(2.dp)))
            }
            Text(
                name, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (held) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}
