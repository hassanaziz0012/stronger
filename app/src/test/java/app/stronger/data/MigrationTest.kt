package app.stronger.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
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
}
