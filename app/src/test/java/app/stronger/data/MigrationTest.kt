package app.stronger.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import app.stronger.health.HealthSync
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Runs every auto-migration, from every older version up to the newest one, against the exported schemas in app/schemas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    private val schemaDir = File("schemas/app.stronger.data.AppDatabase")
    private val versions get() = schemaDir.listFiles { f -> f.extension == "json" }!!.mapNotNull { it.nameWithoutExtension.toIntOrNull() }.sorted()
    private val latest get() = versions.max()

    private fun schema(version: Int): JsonObject = Json.parseToJsonElement(File(schemaDir, "$version.json").readText()).jsonObject["database"]!!.jsonObject

    /** One row per table of [version], filling every NOT NULL column, so each table's data has to survive the migrations. */
    private fun seeds(version: Int): Map<String, String> = schema(version)["entities"]!!.jsonArray.map { it.jsonObject }.associate { entity ->
        val table = entity["tableName"]!!.jsonPrimitive.content
        val columns = entity["fields"]!!.jsonArray.map { it.jsonObject }.filter { f ->
            f["columnName"]!!.jsonPrimitive.content == "id" || f["notNull"]?.jsonPrimitive?.boolean == true
        }
        val names = columns.joinToString(", ") { "`${it["columnName"]!!.jsonPrimitive.content}`" }
        val values = columns.joinToString(", ") {
            when (it["affinity"]!!.jsonPrimitive.content) {
                "TEXT" -> "''"
                "REAL" -> "1.5"
                else -> "1"
            }
        }
        table to "INSERT INTO `$table` ($names) VALUES ($values)"
    }

    @Test fun schemaFilesAreContiguous() {
        assertEquals((1..latest).toList(), versions)
    }

    @Test fun latestSchemaMatchesTheDatabaseVersion() {
        val declared = Regex("""version\s*=\s*(\d+)""").find(File("src/main/java/app/stronger/data/Database.kt").readText())!!.groupValues[1].toInt()
        assertEquals("@Database version vs the newest app/schemas file", latest, declared)
    }

    @Test fun migratesFromEveryVersionToTheLatestKeepingData() {
        for (from in 1 until latest) {
            val name = "migration-test-$from"
            val seeded = seeds(from)
            helper.createDatabase(name, from).apply {
                seeded.values.forEach { execSQL(it) }
                close()
            }
            val db = helper.runMigrationsAndValidate(name, latest, true)
            for (table in seeded.keys) {
                db.query("SELECT COUNT(*) FROM `$table`").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("rows of $table after migrating from version $from to $latest", 1, it.getInt(0))
                }
            }
            db.close()
        }
    }

    /** The update that brought plates (14): sets in kg, their records and their totals come out of it as they went in. */
    @Test fun setsInKgAreUntouchedByThePlatesUpdate() = runBlocking {
        val name = "plates-update"
        val day = 86_400_000L
        helper.createDatabase(name, 13).apply {
            execSQL("INSERT INTO exercises (id, name, bodyPart, equipment, notes, isCustom, isArchived) VALUES (1, 'Chest Press (Machine)', 'CHEST', 'MACHINE', '', 0, 0)")
            // Climbing, a lighter day, then a new best: no trophy for the first ever, then weight, 1RM and volume, none, and weight and 1RM.
            listOf(40.0 to 10, 45.0 to 10, 42.5 to 8, 47.5 to 9).forEachIndexed { i, (kg, reps) ->
                execSQL("INSERT INTO workouts (id, name, notes, startedAt, endedAt, pausedMs) VALUES (${i + 1}, 'Push', '', ${i * day}, ${i * day + 3_600_000}, 0)")
                execSQL(
                    "INSERT INTO sets (id, workoutId, exerciseId, exerciseIndex, setIndex, type, weightKg, reps, prMask, exerciseNote, pauseReps) " +
                        "VALUES (${i + 1}, ${i + 1}, 1, 0, 0, 'NORMAL', $kg, $reps, ${listOf(0, 7, 0, 3)[i]}, '', '[]')",
                )
            }
            close()
        }
        helper.runMigrationsAndValidate(name, 14, true).close()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name).addCallback(StampTriggers).allowMainThreadQueries().build()
        try {
            val settings = SettingsStore(context)
            val repo = Repository(db, settings, HealthSync(context, db, settings, scope), scope)
            suspend fun sets() = db.workouts().allSets().sortedBy { it.id }
            val sets = sets()
            assertEquals(listOf(40.0, 45.0, 42.5, 47.5), sets.map { it.weightKg })
            assertEquals(listOf(10, 10, 8, 9), sets.map { it.reps })
            assertTrue(sets.all { it.machineId == null && it.plates == null && it.goalPlates == null })
            assertEquals(47.5, repo.bests(listOf(1))[1]!!.weight, 0.0)
            assertEquals(40.0 * 10 + 45 * 10 + 42.5 * 8 + 47.5 * 9, totalVolumeKg(repo.volumeByExercise.first()) { true }, 1e-9)
            repo.refreshRecords(listOf(1))
            assertEquals("working the records out again gives the same trophies", sets, sets())
        } finally {
            db.close()
            scope.cancel()
        }
    }
}
