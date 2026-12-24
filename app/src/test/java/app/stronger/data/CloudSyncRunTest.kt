package app.stronger.data

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A stand-in for the Worker: remembers which ids each table holds and answers verify requests with counts. */
private class FakeServer : CloudTransport {
    class Req(val reset: Boolean, val verify: Boolean, val rows: Int)

    val requests = mutableListOf<Req>()
    val held = mutableMapOf<String, MutableSet<Long>>()
    /** The next verify answer claims one row fewer than the server really holds. */
    var lieOnce = false
    /** Workouts it says it has when a phone is about to connect. */
    var workouts = 0
    /** Throws on the n-th (1-based) sync request counted from now. */
    var failOn: Int? = null
    private var seen = 0

    override fun send(base: String, token: String, method: String, path: String, body: String?): String {
        if (path == "/api/overview") return """{"totals":{"workouts":$workouts}}"""
        if (path != "/api/sync") return "{}"
        seen++
        if (seen == failOn) throw IOException("connection lost")
        val json = Json.parseToJsonElement(body!!).jsonObject
        val reset = json["reset"]!!.jsonPrimitive.boolean
        val verify = json["verify"]!!.jsonPrimitive.boolean
        if (reset) held.clear()
        var rows = 0
        json["upserts"]?.jsonObject?.forEach { (table, list) ->
            (list as JsonArray).forEach { held.getOrPut(table) { mutableSetOf() } += it.jsonObject["id"]!!.jsonPrimitive.content.toLong(); rows++ }
        }
        json["deletes"]?.jsonObject?.forEach { (table, ids) ->
            // Editable tables send {id, _t}; health tables bare ids.
            (ids as JsonArray).forEach { held[table]?.remove(((it as? JsonObject)?.get("id") ?: it).jsonPrimitive.content.toLong()); rows++ }
        }
        requests += Req(reset, verify, rows)
        if (!verify) return "{}"
        val lie = lieOnce
        lieOnce = false
        val counts = CloudTables.joinToString(",") { "\"$it\":${(held[it]?.size ?: 0) - (if (lie && it == "sets") 1 else 0)}" }
        return "{\"counts\":{$counts}}"
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudSyncRunTest {
    private lateinit var env: DbTestEnv
    private val server = FakeServer()
    private lateinit var sync: CloudSync
    private val config = CloudConfig("https://example.test", "token")
    private lateinit var manifestFile: File

    @Before fun setUp() {
        env = DbTestEnv()
        sync = CloudSync(env.context, env.db, env.settings, server)
        manifestFile = File(env.context.filesDir, "cloud_manifest.json")
        manifestFile.delete()
    }

    @After fun tearDown() = env.close()

    private suspend fun addSets(n: Int) {
        val ex = env.repo.insertExercise(ExerciseEntity(name = "Bench Press", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL))
        val w = env.db.workouts().insert(WorkoutEntity(name = "Push", startedAt = 1_000, endedAt = 2_000))
        env.db.workouts().insertSets((1..n).map { SetEntity(workoutId = w, exerciseId = ex, exerciseIndex = 0, setIndex = it, weightKg = 60.0, reps = 5) })
    }

    private suspend fun rowsHere() = env.db.exercises().all().size + env.db.workouts().all().size + env.db.workouts().allSets().size +
        env.db.templates().all().size + env.db.measurements().all().size

    private fun manifestRows() = Json.decodeFromString<Map<String, Map<Long, String>>>(manifestFile.readText()).values.sumOf { it.size }

    @Test fun firstSyncResetsTheServerAndSendsEverything() = runBlocking {
        addSets(5)
        val total = rowsHere()
        val sent = sync.syncLocked(config, verify = false, gen = 0)
        assertEquals(total, sent)
        val req = server.requests.single()
        assertTrue(req.reset)
        assertTrue("a reset always verifies", req.verify)
        assertEquals(total, manifestRows())
        // With nothing changed the next sync sends nothing at all.
        assertEquals(0, sync.syncLocked(config, verify = false, gen = 0))
        assertEquals(1, server.requests.size)
    }

    @Test fun aCountMismatchStartsOverOnceFromAnEmptyCopy() = runBlocking {
        addSets(5)
        val total = rowsHere()
        server.lieOnce = true
        val sent = sync.syncLocked(config, verify = false, gen = 0)
        assertEquals(total * 2, sent)
        assertEquals(listOf(true, true), server.requests.map { it.reset })
        assertEquals(total, server.held.values.sumOf { it.size })
    }

    @Test fun aFailedResetRequestLeavesNoStaleManifest() = runBlocking {
        addSets(5)
        server.lieOnce = true
        server.failOn = 2 // the second pass's reset request
        try {
            sync.syncLocked(config, verify = false, gen = 0)
            fail("the lost request should surface")
        } catch (_: IOException) {}
        // The server may have been emptied by the lost request; a manifest from pass one would claim it is still full.
        assertFalse(manifestFile.exists())
    }

    @Test fun anInterruptedSyncResumesWhereItStopped() = runBlocking {
        addSets(2100)
        val total = rowsHere()
        server.failOn = 2
        try {
            sync.syncLocked(config, verify = false, gen = 0)
            fail("the second batch should fail")
        } catch (_: IOException) {}
        assertEquals(2000, manifestRows())
        server.requests.clear()
        val sent = sync.syncLocked(config, verify = false, gen = 0)
        assertEquals(total - 2000, sent)
        assertFalse("resuming doesn't empty the server", server.requests.first().reset)
        assertEquals(total, manifestRows())
        assertEquals(total, server.held.values.sumOf { it.size })
    }

    /** A routine sync, started a moment after the last write like the real debounced one: the tracker reports writes asynchronously. */
    private suspend fun routine(): Int {
        env.db.invalidationTracker.refreshVersionsSync()
        Thread.sleep(300)
        return sync.syncLocked(config, verify = false, gen = 0)
    }

    @Test fun aRoutineSyncOnlyRereadsTheTablesThatChanged() = runBlocking {
        addSets(5)
        routine()
        assertEquals("the first sync reads everything", CloudTables.toSet(), sync.lastRead)

        assertEquals(0, routine())
        assertEquals("nothing changed, nothing read", emptySet<String>(), sync.lastRead)

        val m = env.db.measurements().insert(MeasurementEntity(kind = MeasureKind.WEIGHT, takenAt = 5_000, value = 80.0))
        assertEquals(1, routine())
        assertEquals(setOf("measurements"), sync.lastRead)

        // Edits and deletes in a single table still reach the server, and other tables aren't touched.
        val set = env.db.workouts().allSets().first()
        env.db.workouts().updateSets(listOf(set.copy(reps = 99)))
        assertEquals(1, routine())
        assertEquals(setOf("sets"), sync.lastRead)
        assertEquals(5 + 2 + 1, server.held.values.sumOf { it.size })
        assertTrue(m in server.held.getValue("measurements"))
    }

    @Test fun aFailedSyncRereadsItsTablesNextTime() = runBlocking {
        addSets(5)
        routine()
        env.db.measurements().insert(MeasurementEntity(kind = MeasureKind.WEIGHT, takenAt = 5_000, value = 80.0))
        server.failOn = 2
        try {
            routine()
            fail("the request should fail")
        } catch (_: IOException) {}
        assertEquals(1, routine())
        assertEquals(setOf("measurements"), sync.lastRead)
    }

    @Test fun aVerifySyncAlwaysReadsEverythingAndRepairsTheServer() = runBlocking {
        addSets(5)
        routine()
        server.held.getValue("sets").clear() // the server drifted; nothing changed here
        assertEquals(0, routine())
        sync.syncLocked(config, verify = true, gen = 0)
        assertEquals(CloudTables.toSet(), sync.lastRead)
        assertEquals(5, server.held.getValue("sets").size)
    }

    @Test fun deletesInOneTableReachTheServer() = runBlocking {
        addSets(5)
        routine()
        env.db.workouts().delete(env.db.workouts().all().first().id) // cascades to sets
        routine()
        assertEquals(setOf("workouts", "sets"), sync.lastRead)
        assertTrue(server.held.getValue("sets").isEmpty())
    }

    @Test fun connectingWarnsOnlyWhenTheCloudHoldsMoreWorkouts() = runBlocking {
        addSets(1)
        server.workouts = 214
        assertEquals(CloudLoss(cloud = 214, phone = 1), sync.wouldLose(config.url, config.token))
        server.workouts = 1
        assertEquals(null, sync.wouldLose(config.url, config.token))
    }
}
