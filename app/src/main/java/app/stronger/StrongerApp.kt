package app.stronger

import android.app.Application
import android.content.Context
import app.stronger.data.ActiveWorkout
import app.stronger.data.AppDatabase
import app.stronger.data.CloudSync
import app.stronger.data.Repository
import app.stronger.data.SettingsStore
import app.stronger.data.SyncResult
import app.stronger.ui.components.Toast
import app.stronger.ui.components.ToastTone
import app.stronger.ui.components.Toaster
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import app.stronger.health.HealthSync
import app.stronger.service.GoalReminder
import app.stronger.service.WorkoutService
import app.stronger.update.Updater
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class StrongerApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        WorkoutService.createChannels(this)
        Updater.createChannel(this)
        container = AppContainer(this)
    }
}

class AppContainer(private val app: Application) {
    val scope = MainScope()
    val db = AppDatabase.create(app)
    val settings = SettingsStore(app)
    val health = HealthSync(app, db, settings, scope)
    val repo = Repository(db, settings, health, scope)
    val active = ActiveWorkout(app, repo, scope)
    val cloud = CloudSync(app, db, settings, onPulled = { repo.afterCloudChanges(it) })
    val toaster = Toaster()
    val updater = Updater(app, scope, toaster)

    init {
        scope.launch { repo.seedIfNeeded(); repo.migrateRecords() }
        scope.launch { GoalReminder.schedule(app) }
        cloud.start(scope)
        scope.launch { cloud.results.collect { toaster.show(it.toast()) } }
        scope.launch {
            active.session.map { it != null }.distinctUntilChanged().collect { running ->
                if (running) WorkoutService.start(app) else WorkoutService.stop(app)
            }
        }
    }
}

private fun SyncResult.toast() = when (this) {
    is SyncResult.Done -> Toast(
        when {
            sent == 0 && received == 0 -> "Cloud sync done · already up to date"
            received == 0 -> "Cloud sync done · ${changes(sent)} sent"
            sent == 0 -> "Cloud sync done · ${changes(received)} from the cloud"
            else -> "Cloud sync done · ${changes(sent)} sent, ${changes(received)} from the cloud"
        },
        Icons.Filled.CloudDone, key = "cloud-sync",
    )
    is SyncResult.Failed -> Toast("Cloud sync failed: ${message ?: "unknown error"}", Icons.Filled.CloudOff, ToastTone.Error, key = "cloud-sync", durationMs = 4_000)
}

private fun changes(n: Int) = "$n ${if (n == 1) "change" else "changes"}"

val Context.container: AppContainer get() = (applicationContext as StrongerApp).container
