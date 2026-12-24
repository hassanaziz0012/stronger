package app.stronger.e2e

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import app.stronger.container
import app.stronger.data.BackupManager
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * In the e2e build only: lets a test start from saved data without 20 seconds of tapping through Settings > Restore
 * a backup (tests 7 and 8 do that). It ends in the same [BackupManager.restore]. From e2e/lib.sh, load_seed:
 *
 *     adb shell content write --uri content://app.stronger.e2e.seed/seed < seed.json
 *     adb shell content call --uri content://app.stronger.e2e.seed --method restore
 */
class SeedProvider : ContentProvider() {
    private val file get() = File(context!!.cacheDir, "seed.json")

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))

    // Runs on a binder thread, so it can block.
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle = runBlocking {
        check(method == "restore") { method }
        val repo = context!!.container.repo
        // Otherwise the app's first start could still be adding its own exercises on top.
        repo.seedIfNeeded()
        val restored = BackupManager(repo).restore(file.readText())
        Bundle().apply { putString("restored", "${restored.workouts.size} workouts, ${restored.exercises.size} exercises") }
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
