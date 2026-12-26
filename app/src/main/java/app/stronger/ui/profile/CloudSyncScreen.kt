package app.stronger.ui.profile

import androidx.compose.runtime.saveable.rememberSaveable
import app.stronger.data.CloudLoss
import java.util.Locale
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stronger.container
import app.stronger.data.CloudStatus
import app.stronger.ui.Nav
import app.stronger.ui.components.HSpace
import app.stronger.ui.components.SectionHeader
import app.stronger.ui.components.VSpace
import app.stronger.ui.rememberNow
import kotlinx.coroutines.launch

/** "Synced 3 minutes ago", "Syncing…", or what went wrong: the one-line state of cloud sync. */
fun CloudStatus.summary(now: Long): String = when {
    !config.configured -> "Off"
    syncing -> "Syncing…"
    error != null -> error
    lastSyncAt != null && now - lastSyncAt < DateUtils.MINUTE_IN_MILLIS -> "Synced just now"
    lastSyncAt != null -> "Synced ${DateUtils.getRelativeTimeSpanString(lastSyncAt, now, DateUtils.MINUTE_IN_MILLIS)}"
    else -> "Waiting to sync"
}

@Composable
fun CloudSyncScreen(nav: Nav) {
    val context = LocalContext.current
    val cloud = context.container.cloud
    val status by cloud.status.collectAsStateWithLifecycle()
    var confirmDisconnect by remember { mutableStateOf(false) }
    var confirmResend by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Cloud sync") },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            modifier = Modifier.imePadding(),
        ) {
            if (!status.config.configured) {
                item { ConnectForm() }
                return@LazyColumn
            }
            item { StatusCard(status) }
            item { SectionHeader("Server", Modifier.padding(start = 0.dp)) }
            val rows = listOf<@Composable (Pair<Int, Int>) -> Unit>(
                {
                    CloudRow(Icons.Outlined.Sync, "Sync now", "Send any changes and check the copy matches this phone", it) {
                        cloud.syncNow(verify = true)
                    }
                },
                {
                    CloudRow(Icons.Outlined.OpenInBrowser, "Open the web app", status.config.url.removePrefix("https://"), it) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, status.config.url.toUri())) }
                    }
                },
                {
                    CloudRow(Icons.Outlined.CloudUpload, "Upload everything again", "Replaces the cloud copy with this phone's data", it) {
                        confirmResend = true
                    }
                },
                {
                    CloudRow(Icons.Outlined.LinkOff, "Disconnect", "Stop syncing. The cloud copy stays where it is.", it) { confirmDisconnect = true }
                },
            )
            rows.forEachIndexed { i, row -> item { row(i to rows.size) } }
            item {
                Text(
                    "Stronger sends what changed a few seconds after you finish or edit a workout, template or measurement, " +
                        "and checks in every few hours. A workout in progress goes up once you finish it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp, start = 4.dp, end = 4.dp),
                )
            }
        }
    }

    if (confirmResend) {
        AlertDialog(
            onDismissRequest = { confirmResend = false },
            title = { Text("Upload everything again?") },
            text = { Text("The cloud copy is replaced with what's on this phone. Anything only in the cloud is lost.") },
            confirmButton = { TextButton(onClick = { confirmResend = false; cloud.resendEverything() }) { Text("Upload", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmResend = false }) { Text("Cancel") } },
        )
    }
    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = { Text("Stop syncing?") },
            text = { Text("This phone forgets the server and its token. Everything already in the cloud stays there.") },
            confirmButton = { TextButton(onClick = { confirmDisconnect = false; cloud.disconnect() }) { Text("Disconnect", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StatusCard(status: CloudStatus) {
    val now = rememberNow(30_000)
    val failed = status.error != null && !status.syncing
    Surface(
        color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        contentColor = if (failed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (status.syncing) LoadingIndicator(Modifier.size(40.dp))
            else Icon(if (failed) Icons.Outlined.CloudOff else Icons.Outlined.CloudDone, null, Modifier.size(40.dp))
            HSpace(16.dp)
            Column {
                Text(status.summary(now), style = MaterialTheme.typography.titleMediumEmphasized)
                status.rows?.let {
                    Text("%,d rows in the cloud".format(Locale.US, it), style = MaterialTheme.typography.bodyMedium)
                }
                if (failed && status.lastSyncAt != null) {
                    Text(
                        "Last good sync ${DateUtils.getRelativeTimeSpanString(status.lastSyncAt, now, DateUtils.MINUTE_IN_MILLIS)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectForm() {
    val cloud = LocalContext.current.container.cloud
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf("") }
    // Not saved: a token has no place in the saved state Android writes to disk.
    var token by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Set when the server holds more workouts than this phone, to ask before replacing them.
    var loss by remember { mutableStateOf<CloudLoss?>(null) }

    Column(Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp)) {
        Icon(Icons.Outlined.CloudSync, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        VSpace(16.dp)
        Text("Keep a copy in the cloud", style = MaterialTheme.typography.headlineSmall)
        VSpace(8.dp)
        Text(
            "Stronger can mirror your workouts, templates, exercises and body measurements to your own " +
                "Stronger server (a Cloudflare Worker), so you can browse them on the web. It syncs by itself after every change.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        VSpace(24.dp)
        OutlinedTextField(
            url, { url = it.trim(); error = null },
            label = { Text("Server address") },
            placeholder = { Text("stronger-cloud.you.workers.dev") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        VSpace(12.dp)
        OutlinedTextField(
            token, { token = it.trim(); error = null },
            label = { Text("Sync token") },
            singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            trailingIcon = {
                IconButton(onClick = { showToken = !showToken }) {
                    Icon(if (showToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (showToken) "Hide token" else "Show token")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            VSpace(8.dp)
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        VSpace(20.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (busy) { LoadingIndicator(Modifier.size(40.dp)); HSpace(12.dp) }
            Button(
                enabled = !busy && url.isNotBlank() && token.isNotBlank(),
                onClick = {
                    busy = true
                    // As they are now: the fields can still be typed in while these are checked.
                    val (address, key) = url to token
                    scope.launch {
                        error = cloud.test(address, key)
                        if (error == null) runCatching { cloud.wouldLose(address, key) }
                            .onSuccess { if (it == null) cloud.connect(address, key) else { url = address; token = key; loss = it } }
                            .onFailure { error = "Couldn't check what's already in the cloud: ${it.message ?: it::class.simpleName}" }
                        busy = false
                    }
                },
            ) { Text("Connect") }
        }
    }

    loss?.let { l ->
        AlertDialog(
            onDismissRequest = { loss = null },
            title = { Text("Replace the cloud copy?") },
            text = {
                Text(
                    "The cloud has ${workoutCount(l.cloud)}, this phone has ${workoutCount(l.phone)}. Connecting replaces the cloud copy " +
                        "with what's on this phone.\n\nTo keep your history, cancel and restore a backup in Settings first.",
                )
            },
            confirmButton = { TextButton(onClick = { loss = null; cloud.connect(url, token) }) { Text("Replace", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { loss = null }) { Text("Cancel") } },
        )
    }
}

private fun workoutCount(n: Int) = "%,d workout%s".format(Locale.US, n, if (n == 1) "" else "s")

@Composable
private fun CloudRow(icon: ImageVector, title: String, subtitle: String, position: Pair<Int, Int>, onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        leadingContent = { Icon(icon, null) },
        supportingContent = { Text(subtitle) },
        shapes = ListItemDefaults.segmentedShapes(position.first, position.second),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) { Text(title) }
}
