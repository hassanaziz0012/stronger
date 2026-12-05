package app.stronger.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.stronger.data.SetType

/**
 * Hands out the labels down a list of sets: W for warm-ups, 1, 2, 3 for normal sets, and the type's
 * letter for the rest (which still take a number, so the next normal set doesn't repeat it).
 */
class SetLabels {
    private var normal = 0
    fun next(type: SetType): String = when (type) {
        SetType.WARMUP -> "W"
        SetType.NORMAL -> (++normal).toString()
        else -> { normal++; type.short }
    }
}

/**
 * A finished set as one line: its [label], the formatted [text], the 1RM estimate when there is one
 * ([oneRm], already formatted) and a trophy when it set a record.
 */
@Composable
fun SetSummaryRow(
    label: String,
    text: String,
    oneRm: String?,
    record: String?,
    verticalPadding: Dp,
    labelModifier: Modifier,
) {
    Row(Modifier.padding(vertical = verticalPadding), verticalAlignment = Alignment.CenterVertically) {
        Text(label, labelModifier, style = MaterialTheme.typography.labelLargeEmphasized, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (oneRm != null) Text("$oneRm 1RM", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (record != null) {
            HSpace(6.dp)
            Icon(Icons.Filled.EmojiEvents, record, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
        }
    }
}
