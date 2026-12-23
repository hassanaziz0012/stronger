package app.stronger.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import app.stronger.R
import app.stronger.container
import app.stronger.data.AppJson
import app.stronger.data.ChangelogEntry
import app.stronger.data.GitHubAsset
import app.stronger.data.GitHubRelease
import app.stronger.data.ReleaseSource
import app.stronger.data.changesSince
import app.stronger.data.newerRelease
import app.stronger.data.updateApk
import app.stronger.ui.components.Toast
import app.stronger.ui.components.ToastTone
import app.stronger.ui.components.Toaster
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where "Check for updates" is up to. Shown in its settings row; the download also shows in a notification. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    /** [progress] is 0..1, or null while the size is unknown. */
    data class Downloading(val version: String, val progress: Float?) : UpdateState
    /** Downloaded and checked; Android's install prompt is up, or can be brought back with [Updater.install]. */
    data class ReadyToInstall(val version: String, val file: File) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** A newer version to offer: what changed since the installed one, newest first. */
data class UpdatePrompt(val version: String, val changes: List<ChangelogEntry>)

/**
 * Checks this repo's GitHub releases for a newer version, downloads its APK in the background and
 * hands it to Android's package installer. Android always asks the user to confirm the install.
 */
class Updater(private val app: Context, private val scope: CoroutineScope, private val toaster: Toaster) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _prompt = MutableStateFlow<UpdatePrompt?>(null)
    /** The update the daily check found, until it's answered. */
    val prompt: StateFlow<UpdatePrompt?> = _prompt.asStateFlow()
    private var checkingDaily = false
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val today get() = LocalDate.now().toString()

    val currentVersion: String = runCatching { installedInfo(0).versionName }.getOrNull() ?: "?"
    private val currentCode: Long = runCatching { installedInfo(0).longVersionCode }.getOrDefault(0)

    private val cacheFile get() = File(app.filesDir, "releases.json")
    private val downloadDir get() = File(app.cacheDir, "update")

    /** The releases saved by the last successful fetch, for showing the changelog offline. */
    fun cachedReleases(): List<GitHubRelease> =
        runCatching { AppJson.decodeFromString<List<GitHubRelease>>(cacheFile.readText()) }.getOrDefault(emptyList())

    /** This repo's releases from GitHub, newest first; also refreshes the offline copy. */
    suspend fun fetchReleases(): List<GitHubRelease> = withContext(Dispatchers.IO) {
        val text = get(ReleaseSource.API_URL)
        val releases = AppJson.decodeFromString<List<GitHubRelease>>(text)
        runCatching { cacheFile.writeText(text) }
        prefs.edit().putString(CHECKED_ON, today).apply()
        releases
    }

    /**
     * Run whenever the app opens: asks GitHub once a day, and sets [prompt] when there's a newer
     * version that wasn't already put off today. Quiet when offline; the next opening tries again.
     */
    fun checkDaily() {
        val s = _state.value
        if (app.packageName != ReleaseSource.APP_ID || checkingDaily || _prompt.value != null) return
        if (s is UpdateState.Checking || s is UpdateState.Downloading) return
        checkingDaily = true
        scope.launch {
            try {
                if (prefs.getString(CHECKED_ON, null) != today) {
                    try {
                        fetchReleases()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("Updater", "Daily check failed", e)
                    }
                }
                val releases = withContext(Dispatchers.IO) { cachedReleases() }
                val release = newerRelease(releases, currentVersion) ?: return@launch
                val version = release.tag.removePrefix("v")
                if (prefs.getString(ANSWERED, null) == "$version@$today") return@launch
                // Someone pressed "Check for updates" meanwhile: that already installs it.
                if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return@launch
                _prompt.value = UpdatePrompt(version, changesSince(releases, currentVersion, release))
            } finally {
                checkingDaily = false
            }
        }
    }

    /** Closes [prompt]. It comes back tomorrow if the update still isn't installed. */
    fun closePrompt() {
        _prompt.value?.let { prefs.edit().putString(ANSWERED, "${it.version}@$today").apply() }
        _prompt.value = null
    }

    /** Checks for a newer release and, if there is one, downloads and installs it. Does nothing while a check or download runs. */
    fun checkAndUpdate() {
        val s = _state.value
        if (s is UpdateState.Checking || s is UpdateState.Downloading) return
        // An older download is no use once a newer version is on offer.
        val wanted = _prompt.value?.version
        if (s is UpdateState.ReadyToInstall && s.file.exists() && (wanted == null || s.version == wanted)) { install(s); return }
        _state.value = UpdateState.Checking
        scope.launch {
            try {
                val release = newerRelease(fetchReleases(), currentVersion)
                if (release == null) {
                    _state.value = UpdateState.UpToDate
                    return@launch
                }
                val version = release.tag.removePrefix("v")
                val file = download(version, updateApk(release)!!)
                withContext(Dispatchers.IO) { verify(file) }
                val ready = UpdateState.ReadyToInstall(version, file)
                _state.value = ready
                install(ready)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Updater", "Update failed", e)
                cancelNotification()
                val message = when (e) {
                    is UpdateException -> e.message!!
                    is IOException -> "Couldn't reach GitHub. Check your connection and try again."
                    else -> e.message ?: "Something went wrong."
                }
                _state.value = UpdateState.Failed(message)
                toaster.show(Toast("Update failed: $message", Icons.Filled.SystemUpdate, ToastTone.Error, key = "update", durationMs = 4_000))
            }
        }
    }

    /** Hands a downloaded update to Android's installer, which shows its own confirmation. */
    fun install(ready: UpdateState.ReadyToInstall) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val installer = app.packageManager.packageInstaller
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                        setAppPackageName(app.packageName)
                        setSize(ready.file.length())
                        // Android still asks unless Stronger itself installed the copy on the phone.
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                    val id = installer.createSession(params)
                    installer.openSession(id).use { session ->
                        session.openWrite("stronger.apk", 0, ready.file.length()).use { out ->
                            ready.file.inputStream().use { it.copyTo(out) }
                            session.fsync(out)
                        }
                        val callback = PendingIntent.getBroadcast(
                            app, id, Intent(app, UpdateReceiver::class.java),
                            // Mutable: the installer adds the status extras.
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                        )
                        session.commit(callback.intentSender)
                    }
                }
                notify("Stronger ${ready.version} is ready", "Confirm the install to finish updating.", null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.Failed("Couldn't start the install: ${e.message ?: "unknown error"}")
            }
        }
    }

    /** Called by [UpdateReceiver] with the installer's answer. */
    internal fun onInstallStatus(status: Int, message: String?, confirm: Intent?) {
        val ready = _state.value as? UpdateState.ReadyToInstall
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // Works while Stronger is on screen; otherwise the notification (or the settings row) brings the prompt up.
                runCatching { app.startActivity(confirm) }
                val tap = PendingIntent.getActivity(app, 0, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                notify("Stronger ${ready?.version ?: ""} is ready".trim(), "Tap to install the update.", tap)
            }
            // Android stops this process to replace the app, so there's rarely anyone left to tell.
            PackageInstaller.STATUS_SUCCESS -> { cancelNotification(); _state.value = UpdateState.Idle }
            // The user cancelled the prompt: keep the download so "Install" can bring it back.
            PackageInstaller.STATUS_FAILURE_ABORTED -> cancelNotification()
            else -> {
                cancelNotification()
                _state.value = UpdateState.Failed(
                    when (status) {
                        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                            "Android couldn't install it over this copy (${message ?: "conflict"})."
                        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage to install the update."
                        else -> "Android couldn't install the update${message?.let { ": $it" } ?: "."}"
                    },
                )
            }
        }
    }

    private suspend fun download(version: String, asset: GitHubAsset): File = withContext(Dispatchers.IO) {
        downloadDir.deleteRecursively()
        downloadDir.mkdirs()
        val file = File(downloadDir, "stronger-$version.apk")
        _state.value = UpdateState.Downloading(version, null)
        val conn = open(asset.url)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw UpdateException("GitHub answered $code for the download.")
            // GitHub redirects release files to its own file host; it must still be https.
            if (conn.url.protocol != "https") throw UpdateException("The download wasn't served over https.")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: asset.size.takeIf { it > 0 }
            if ((total ?: 0) > MAX_APK_BYTES) throw UpdateException("The download is unexpectedly large.")
            var done = 0L
            var shown: Int? = -1
            conn.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done > MAX_APK_BYTES) throw UpdateException("The download is unexpectedly large.")
                        val pct = total?.let { (done * 100 / it).toInt().coerceIn(0, 100) }
                        if (pct != shown) {
                            shown = pct
                            _state.value = UpdateState.Downloading(version, pct?.div(100f))
                            progressNotification(version, pct)
                        }
                    }
                }
            }
            if (total != null && done != total) throw UpdateException("The download stopped early. Try again.")
            file
        } finally {
            conn.disconnect()
        }
    }

    /** The APK must be Stronger, newer than this copy, and signed with the same key, or Android would refuse it anyway. */
    private fun verify(file: File) {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val apk = app.packageManager.getPackageArchiveInfo(file.path, flags)
            ?: throw UpdateException("The downloaded file isn't a valid app.")
        if (apk.packageName != app.packageName) throw UpdateException("The download isn't Stronger.")
        if (apk.longVersionCode <= currentCode) throw UpdateException("The download isn't newer than this copy.")
        val mine = installedInfo(PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners?.toSet().orEmpty()
        val theirs = apk.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        if (mine.isEmpty() || mine != theirs) {
            throw UpdateException("The update is signed with a different key than this copy, so Android can't install it over it.")
        }
    }

    private fun installedInfo(flags: Int): PackageInfo =
        app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))

    private fun get(url: String): String {
        val conn = open(url)
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            val code = conn.responseCode
            if (code == 403 || code == 429) throw UpdateException("GitHub is limiting requests right now. Try again in a while.")
            if (code !in 200..299) throw UpdateException("GitHub answered $code.")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection {
        require(url.startsWith("https://")) { "Only https addresses" }
        return (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Stronger/$currentVersion (Android)")
        }
    }

    private val notifications get() = app.getSystemService(NotificationManager::class.java)

    private fun progressNotification(version: String, pct: Int?) = runCatching {
        notifications.notify(
            NOTIFICATION_ID,
            Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Downloading Stronger $version")
                .setProgress(100, pct ?: 0, pct == null)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build(),
        )
    }

    private fun notify(title: String, text: String, tap: PendingIntent?) = runCatching {
        notifications.notify(
            NOTIFICATION_ID,
            Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .apply { tap?.let { setContentIntent(it) } }
                .build(),
        )
    }

    private fun cancelNotification() = runCatching { notifications.cancel(NOTIFICATION_ID) }

    companion object {
        private const val CHANNEL = "updates"
        private const val NOTIFICATION_ID = 40
        /** The day of the last successful check, and the "version@day" prompt last answered. */
        private const val CHECKED_ON = "checked_on"
        private const val ANSWERED = "answered"
        private const val MAX_APK_BYTES = 200L * 1024 * 1024

        fun createChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }
}

private class UpdateException(message: String) : Exception(message)

/** Receives the package installer's status for an update session. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        context.container.updater.onInstallStatus(status, message, confirm)
    }
}
