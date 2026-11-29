package app.stronger.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Runs every auto-migration against the exported schemas in app/schemas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun migratesFromVersion1ToTheLatestKeepingData() {
        helper.createDatabase("migration-test", 1).apply {
            execSQL("INSERT INTO exercises (id, name, bodyPart, equipment, notes, isCustom, isArchived) VALUES (1, 'Squat', 'LEGS', 'BARBELL', '', 0, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate("migration-test", 7, true)
        db.query("SELECT name FROM exercises WHERE id = 1").use {
            it.moveToFirst()
            assertEquals("Squat", it.getString(0))
        }
    }
}
