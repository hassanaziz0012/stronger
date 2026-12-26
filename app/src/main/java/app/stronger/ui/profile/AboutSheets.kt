package app.stronger.ui.profile

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.stronger.container
import app.stronger.data.ChangelogEntry
import app.stronger.data.ReleaseSource
import app.stronger.data.changelog
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException

/** "About Stronger": what the app is, its version, and a link to the landing page. Slides up like the app's other sheets. */
@Composable
internal fun AboutSheet(version: String, onDismiss: () -> Unit) {
    val uri = LocalUriHandler.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Outlined.FitnessCenter, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Stronger", style = MaterialTheme.typography.headlineSmallEmphasized)
            Text(
                "Version $version",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "A workout tracker for Android in the spirit of Strong. Log live workouts with rest timers, " +
                    "templates and pools, track records and progressions, and sync with Health Connect and your own cloud.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Free and open source. It looks for a new version once a day and asks before installing it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { runCatching { uri.openUri(ReleaseSource.LANDING_PAGE) } }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text("Visit stronger.hassandev.me")
            }
        }
    }
}

/** "Changelog": each release's notes from GitHub, newest first. Shows the saved copy while it refreshes. */
@Composable
internal fun ChangelogSheet(currentVersion: String, onDismiss: () -> Unit) {
    val updater = LocalContext.current.container.updater
    val uri = LocalUriHandler.current
    var entries by remember { mutableStateOf(emptyList<ChangelogEntry>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        entries = withContext(Dispatchers.IO) { changelog(updater.cachedReleases()) }
        try {
            entries = changelog(updater.fetchReleases())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (entries.isEmpty()) "Couldn't load the changelog. Check your connection and try again." else "Offline: showing the last saved changelog."
        }
        loading = false
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Changelog", style = MaterialTheme.typography.titleLargeEmphasized, modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp))
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (loading && entries.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(48.dp)) }
            }
            error?.let { msg ->
                item {
                    Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
            items(entries, key = { it.version }) { ChangelogCard(it, it.version == currentVersion) }
            item {
                TextButton(onClick = { runCatching { uri.openUri(ReleaseSource.RELEASES_PAGE) } }, modifier = Modifier.fillMaxWidth()) {
                    Text("All releases on GitHub")
                }
            }
        }
    }
}

internal val dateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy")

@Composable
private fun ChangelogCard(entry: ChangelogEntry, current: Boolean) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Stronger ${entry.version}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (current) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small) {
                        Text(
                            "Installed",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            entry.date?.let { Text(it.format(dateFormat), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(entry.notes, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
