package app.stronger.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stronger.update.UpdateState
import app.stronger.update.Updater

/** Offers the version the daily check found: what's new in it, then the download's progress until Android asks to install it. */
@Composable
internal fun UpdateDialog(updater: Updater) {
    val prompt by updater.prompt.collectAsStateWithLifecycle()
    val p = prompt ?: return
    val state by updater.state.collectAsStateWithLifecycle()
    var started by rememberSaveable(p.version) { mutableStateOf(false) }
    LaunchedEffect(started, state) { if (started && state is UpdateState.ReadyToInstall) updater.closePrompt() }
    val busy = started && (state is UpdateState.Checking || state is UpdateState.Downloading)
    val failed = (state as? UpdateState.Failed)?.takeIf { started }

    AlertDialog(
        onDismissRequest = updater::closePrompt,
        icon = { Icon(Icons.Outlined.SystemUpdate, null) },
        title = { Text("Stronger ${p.version} is out") },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("You have ${updater.currentVersion}.")
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    p.changes.forEach { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                listOfNotNull("What's new in ${entry.version}", entry.date?.format(dateFormat)).joinToString(" · "),
                                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(entry.notes)
                        }
                    }
                }
                if (busy) {
                    val progress = (state as? UpdateState.Downloading)?.progress
                    Text(if (progress == null) "Downloading…" else "Downloading ${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                    if (progress == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    else LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
                failed?.let { Text(it.message, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (!busy) Button(onClick = { started = true; updater.checkAndUpdate() }) { Text(if (failed == null) "Update" else "Try again") }
        },
        // The download carries on when hidden; its notification brings up the install.
        dismissButton = { TextButton(onClick = updater::closePrompt) { Text(if (busy) "Hide" else "Later") } },
    )
}
