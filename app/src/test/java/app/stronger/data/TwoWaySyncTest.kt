package app.stronger.data

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Change times kept by the triggers, cloud changes applied on the phone, and a full pull-then-push sync. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TwoWaySyncTest {
    private lateinit var env: DbTestEnv
    private val db get() = env.db

    @Before fun setUp() { env = DbTestEnv(); File(env.context.filesDir, "cloud_manifest.json").delete() }
    @After fun tearDown() = env.close()

    private suspend fun stamp(table: String, id: Long) = db.sync().stamps(table, listOf(id)).singleOrNull()?.changedAt

    private suspend fun workoutWithSets(n: Int = 2): Pair<Long, Long> {
        val ex = env.repo.insertExercise(ExerciseEntity(name = "Bench Press", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL))
        val w = db.workouts().insertWithSets(
            WorkoutEntity(name = "Push", startedAt = 1_000, endedAt = 2_000),
            (1..n).map { SetEntity(workoutId = 0, exerciseId = ex, exerciseIndex = 0, setIndex = it, weightKg = 60.0, reps = 5) },
        )
        return ex to w
    }

    private fun changes(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test fun everyWriteStampsItsRowDeletesAndCascadesIncluded() = runBlocking {
        val before = System.currentTimeMillis() - 5_000
        val (ex, w) = workoutWithSets()
        val sets = db.workouts().sets(w)
        assertTrue(stamp("exercises", ex)!! >= before)
        assertTrue(stamp("workouts", w)!! >= before)
        sets.forEach { assertTrue(stamp("sets", it.id)!! >= before) }

        db.sync().setStamps(listOf(SyncStampEntity("sets", sets[0].id, 1)))
        db.workouts().updateSets(listOf(sets[0].copy(reps = 9)))
        assertTrue("an update moves the stamp on", stamp("sets", sets[0].id)!! > 1)

        db.sync().setStamps(sets.map { SyncStampEntity("sets", it.id, 1) })
        db.workouts().delete(w)
        sets.forEach { assertTrue("the cascade's deletes are stamped too", stamp("sets", it.id)!! > 1) }
        // Health tables aren't stamped: they only go one way.
        db.health().upsertDays(listOf(HealthDayEntity(id = 20_000, date = "2024-10-04", steps = 10)))
        assertNull(stamp("health_days", 20_000))
    }

    @Test fun cloudChangesApplyOnlyWhenNewerThanThePhonesOwn() = runBlocking {
        val (ex, w) = workoutWithSets()
        val (s1, s2) = db.workouts().sets(w)
        db.sync().setStamps(listOf(SyncStampEntity("sets", s1.id, 1_000), SyncStampEntity("sets", s2.id, 9_000)))
        val applied = applyCloudChanges(
            db,
            changes(
                """{
                  "workouts": [{"id": -1, "t": 5000, "deleted": false, "row": {"id": -1, "name": "Legs", "notes": "", "started_at": 3000, "ended_at": 4000,
                    "template_id": null, "heart_rate_min": null, "heart_rate_avg": null, "heart_rate_max": null}}],
                  "sets": [
                    {"id": ${s1.id}, "t": 5000, "deleted": false, "row": ${s1.copy(reps = 8).cloudRow()}},
                    {"id": ${s2.id}, "t": 5000, "deleted": false, "row": ${s2.copy(reps = 1).cloudRow()}},
                    {"id": -1, "t": 5000, "deleted": false, "row": ${JsonObject(SetEntity(id = -1, workoutId = -1, exerciseId = ex, exerciseIndex = 0, setIndex = 0, reps = 3).cloudRow() + ("pause_reps" to JsonPrimitive("[1]")))}},
                    {"id": -2, "t": 5000, "deleted": false, "row": ${SetEntity(id = -2, workoutId = -99, exerciseId = ex, exerciseIndex = 0, setIndex = 0).cloudRow()}}
                  ],
                  "measurements": [{"id": 77, "t": 5000, "deleted": true, "row": null}]
                }""",
            ),
        )
        assertEquals("the older phone change gives way; the newer one stays", 8, db.workouts().sets(w).first { it.id == s1.id }.reps)
        assertEquals(s2.reps, db.workouts().sets(w).first { it.id == s2.id }.reps)
        assertEquals(listOf(3), db.workouts().sets(-1).map { it.reps })
        assertEquals("the server sends JSON columns as text", listOf(1), db.workouts().sets(-1).single().pauseReps)
        assertEquals("a set whose workout isn't here waits", null, db.sync().sets(listOf(-2)).singleOrNull())
        assertEquals("the stamp becomes the cloud's time", 5_000L, stamp("sets", s1.id))
        assertEquals(5_000L, stamp("workouts", -1))
        assertEquals(9_000L, stamp("sets", s2.id))
        assertEquals(setOf(ex), applied.exerciseIds)
        assertEquals(setOf(w, -1L), applied.workoutsSaved)
        // A delete of a row this phone never had is still recorded, so an old copy can't come back.
        assertEquals(5_000L, stamp("measurements", 77))
        assertEquals(4, applied.rows)

        // Applying the same changes again does nothing.
        val again = applyCloudChanges(db, changes("""{"sets": [{"id": ${s1.id}, "t": 5000, "deleted": false, "row": ${s1.copy(reps = 2).cloudRow()}}]}"""))
        assertEquals(0, again.rows)
        assertEquals(8, db.workouts().sets(w).first { it.id == s1.id }.reps)
    }

    @Test fun aCloudDeleteTakesTheWorkoutAndReportsItsExercises() = runBlocking {
        val (ex, w) = workoutWithSets()
        val m = MeasurementEntity(kind = MeasureKind.WEIGHT, takenAt = 1, value = 80.0)
        val mid = db.measurements().insert(m)
        val far = System.currentTimeMillis() + 60_000
        val applied = applyCloudChanges(
            db,
            changes("""{"workouts": [{"id": $w, "t": $far, "deleted": true, "row": null}], "measurements": [{"id": $mid, "t": $far, "deleted": true, "row": null}]}"""),
        )
        assertEquals(0, db.workouts().count())
        assertTrue(db.workouts().allSets().isEmpty())
        assertEquals(setOf(w), applied.workoutsDeleted)
        assertTrue(applied.workoutsSaved.isEmpty())
        assertEquals(setOf(ex), applied.exerciseIds)
        assertEquals(listOf(m.copy(id = mid)), applied.measurementsDeleted)
    }

    @Test fun recordsAreWorkedOutAgainAfterCloudChanges() = runBlocking {
        val (ex, _) = workoutWithSets()
        suspend fun lift(at: Long, kg: Double) = db.workouts().insertWithSets(
            WorkoutEntity(name = "Push", startedAt = at, endedAt = at + 1_000),
            listOf(SetEntity(workoutId = 0, exerciseId = ex, exerciseIndex = 0, setIndex = 0, weightKg = kg, reps = 5)),
        )
        val heavier = lift(10_000, 70.0)
        val later = lift(20_000, 65.0)
        env.repo.refreshRecords(listOf(ex))
        assertEquals("65 kg after 70 kg is no record", 0, db.workouts().sets(later).single().prMask)
        // The cloud deletes the 70 kg workout: the later 65 kg set is now a record.
        val applied = applyCloudChanges(db, changes("""{"workouts": [{"id": $heavier, "t": ${System.currentTimeMillis() + 60_000}, "deleted": true, "row": null}]}"""))
        env.repo.afterCloudChanges(applied)
        assertTrue(db.workouts().sets(later).single().prMask != 0)
    }

    /** A server with one batch of cloud changes waiting; it remembers the ids it holds, to answer verify counts. */
    private class Server : CloudTransport {
        var rev = 0L
        var changes = "{}"
        val pushed = mutableListOf<JsonObject>()
        val throughRevs = mutableListOf<Long>()
        private val held = mutableMapOf<String, MutableSet<Long>>()

        override fun send(base: String, token: String, method: String, path: String, body: String?): String {
            if (path.startsWith("/api/changes")) {
                val since = path.substringAfter("since=").toLong()
                return """{"rev": $rev, "changes": ${if (since < rev) changes else "{}"}}"""
            }
            val json = Json.parseToJsonElement(body!!).jsonObject
            throughRevs += json["through_rev"]!!.jsonPrimitive.long
            pushed += json
            if (json["reset"]!!.jsonPrimitive.content == "true") held.clear()
            json["upserts"]?.jsonObject?.forEach { (t, list) -> (list as JsonArray).forEach { held.getOrPut(t) { mutableSetOf() } += it.jsonObject["id"]!!.jsonPrimitive.long } }
            json["deletes"]?.jsonObject?.forEach { (t, ids) -> (ids as JsonArray).forEach { held[t]?.remove(((it as? JsonObject)?.get("id") ?: it).jsonPrimitive.long) } }
            if (json["verify"]!!.jsonPrimitive.content != "true") return "{}"
            return "{\"counts\":{" + CloudTables.joinToString(",") { "\"$it\":${held[it]?.size ?: 0}" } + "}}"
        }
    }

    @Test fun aSyncPullsFirstThenSendsThePulledRowsBackWithTheCloudsTime() = runBlocking {
        val (_, w) = workoutWithSets()
        val server = Server()
        val sync = CloudSync(env.context, db, env.settings, server)
        val config = CloudConfig("https://example.test", "token")
        sync.syncLocked(config, verify = false, gen = 0)
        assertEquals(0, sync.lastReceived)

        val set = db.workouts().sets(w).first()
        val t = System.currentTimeMillis() + 60_000
        server.rev = 3
        server.changes = """{"sets": [{"id": ${set.id}, "t": $t, "deleted": false, "row": ${set.copy(weightKg = 62.5).cloudRow()}}]}"""
        server.pushed.clear()
        sync.syncLocked(config, verify = false, gen = 0)
        assertEquals(1, sync.lastReceived)
        assertEquals(62.5, db.workouts().sets(w).first().weightKg)
        val sent = server.pushed.single()["upserts"]!!.jsonObject["sets"] as JsonArray
        assertEquals(t, sent.single().jsonObject["_t"]!!.jsonPrimitive.long)
        assertEquals(3L, server.throughRevs.last())

        // Nothing new: nothing pulled or sent.
        server.pushed.clear()
        sync.syncLocked(config, verify = false, gen = 0)
        assertEquals(0, sync.lastReceived)
        assertTrue(server.pushed.isEmpty())
    }

    @Test fun recordsAreWorkedOutAgainEvenWhenThePushAfterThePullFails() = runBlocking {
        val (ex, _) = workoutWithSets(1)
        val later = db.workouts().insertWithSets(
            WorkoutEntity(name = "Push", startedAt = 10_000, endedAt = 11_000),
            listOf(SetEntity(workoutId = 0, exerciseId = ex, exerciseIndex = 0, setIndex = 0, weightKg = 70.0, reps = 5)),
        )
        env.repo.refreshRecords(listOf(ex))
        val set = db.workouts().sets(later).single()
        assertTrue("70 kg after 60 kg is a record", set.prMask != 0)

        val server = Server()
        var down = false
        val flaky = CloudTransport { base, token, method, path, body ->
            if (down && path == "/api/sync") throw CloudException("no signal", retry = true, code = 503)
            server.send(base, token, method, path, body)
        }
        val sync = CloudSync(env.context, db, env.settings, flaky, onPulled = { env.repo.afterCloudChanges(it) })
        val config = CloudConfig("https://example.test", "token")
        sync.syncLocked(config, verify = false, gen = 0)

        server.rev = 1
        server.changes = """{"sets": [{"id": ${set.id}, "t": ${System.currentTimeMillis()}, "deleted": false, "row": ${set.copy(weightKg = 50.0).cloudRow()}}]}"""
        down = true
        assertTrue(runCatching { sync.syncLocked(config, verify = false, gen = 0) }.isFailure)
        assertEquals(50.0, db.workouts().sets(later).single().weightKg)
        assertEquals("50 kg after 60 kg is no record", 0, db.workouts().sets(later).single().prMask)

        // Back online: the corrected trophy reaches the server.
        down = false
        server.pushed.clear()
        sync.syncLocked(config, verify = false, gen = 0)
        val sent = server.pushed.single()["upserts"]!!.jsonObject["sets"] as JsonArray
        assertEquals(0L, sent.single { it.jsonObject["id"]!!.jsonPrimitive.long == set.id }.jsonObject["pr_mask"]!!.jsonPrimitive.long)
    }

    @Test fun aFollowUpThatWasCutShortIsMadeUpForByTheNextSync() = runBlocking {
        val (_, w) = workoutWithSets()
        val set = db.workouts().sets(w).first()
        val server = Server()
        val seen = mutableListOf<CloudApplied>()
        val sync = CloudSync(env.context, db, env.settings, server, onPulled = { seen += it; if (seen.size == 1) error("killed") })
        val config = CloudConfig("https://example.test", "token")
        server.rev = 1
        server.changes = """{"sets": [{"id": ${set.id}, "t": ${System.currentTimeMillis() + 60_000}, "deleted": false, "row": ${set.copy(reps = 9).cloudRow()}}]}"""
        repeat(3) { sync.syncLocked(config, verify = false, gen = 0) }
        assertEquals("once, again for everything, then not any more", listOf(false, true), seen.map { it.unfinished })
    }

    @Test fun aServerWithoutTwoWaySyncStillTakesPushes() = runBlocking {
        workoutWithSets()
        val pushed = mutableListOf<String>()
        val old = CloudTransport { _, _, _, path, body ->
            if (path.startsWith("/api/changes")) throw CloudException("No Stronger server at that address", retry = false, code = 404)
            pushed += path
            "{}"
        }
        val sync = CloudSync(env.context, db, env.settings, old)
        val sent = sync.syncLocked(CloudConfig("https://example.test", "token"), verify = false, gen = 0)
        assertTrue(sent > 0)
        assertEquals(listOf("/api/sync"), pushed)
    }
}
