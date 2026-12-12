package app.stronger.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.stronger.health.HealthSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** A real Repository over an in-memory Room database, for Robolectric tests. Health Connect is unavailable, so its writes are no-ops. */
class DbTestEnv {
    val context: Context = ApplicationProvider.getApplicationContext()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).addCallback(StampTriggers).allowMainThreadQueries().build()
    val settings = SettingsStore(context)
    val repo = Repository(db, settings, HealthSync(context, db, settings, scope), scope)

    fun close() { scope.cancel(); db.close() }
}
