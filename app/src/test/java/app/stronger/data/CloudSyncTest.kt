package app.stronger.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSyncTest {
    private fun manifestOf(s: Snapshot): Manifest = s.mapValues { (_, rows) -> rows.mapValues { rowHash(it.value) } }

    @Test fun firstSyncSendsEverything() {
        val snap: Snapshot = mapOf("workouts" to mapOf(1L to "{\"id\":1}", 2L to "{\"id\":2}"), "sets" to mapOf(5L to "{\"id\":5}"))
        val plan = planSync(snap, emptyMap())
        assertEquals(3, plan.rows)
        assertTrue(plan.deletes.isEmpty())
    }

    @Test fun unchangedRowsAreNotResent() {
        val snap: Snapshot = mapOf("workouts" to mapOf(1L to "{\"id\":1}"))
        assertTrue(planSync(snap, manifestOf(snap)).isEmpty)
    }

    @Test fun editsAndDeletesAreFound() {
        val before: Snapshot = mapOf("sets" to mapOf(1L to "{\"id\":1,\"reps\":5}", 2L to "{\"id\":2}", 3L to "{\"id\":3}"))
        // A history edit re-inserts a workout's sets with new ids: 2 and 3 go, 4 arrives, 1 changes.
        val after: Snapshot = mapOf("sets" to mapOf(1L to "{\"id\":1,\"reps\":6}", 4L to "{\"id\":4}"))
        val plan = planSync(after, manifestOf(before))
        assertEquals(listOf(1L, 4L), plan.upserts["sets"]!!.map { it.first }.sorted())
        assertEquals(listOf(2L, 3L), plan.deletes["sets"])
    }

    @Test fun batchesRespectRowAndByteLimits() {
        val rows = (1L..25L).associateWith { "{\"id\":$it,\"pad\":\"${"x".repeat(80)}\"}" }
        val plan = planSync(mapOf("sets" to rows), mapOf("workouts" to mapOf(99L to "gone")))
        val byRows = plan.batches(maxRows = 10)
        assertEquals(3, byRows.size)
        assertEquals(26, byRows.sumOf { b -> b.upserts.values.sumOf { it.size } + b.deletes.values.sumOf { it.size } })
        val byBytes = plan.batches(maxRows = 1000, maxBytes = 500)
        assertTrue(byBytes.size > 1)
        assertEquals(25, byBytes.sumOf { b -> b.upserts.values.sumOf { it.size } })
    }

    @Test fun bodyIsValidJson() {
        val set = SetEntity(id = 7, workoutId = 2, exerciseId = 3, exerciseIndex = 0, setIndex = 1, weightKg = 60.0, reps = 8, pauseReps = listOf(2, 1))
        val plan = planSync(mapOf("sets" to mapOf(7L to set.cloudRow().toString())), mapOf("sets" to mapOf(9L to "x")))
        val stamps = mapOf("sets" to mapOf(7L to 1_000L, 9L to 2_000L))
        val body = Json.parseToJsonElement(
            syncBody(plan.batches().single(), mapOf("unit" to "KG"), reset = true, verify = false, stamps = stamps, throughRev = 4, now = 5_000),
        ).jsonObject
        assertEquals("true", body["reset"]!!.jsonPrimitive.content)
        assertEquals("4", body["through_rev"]!!.jsonPrimitive.content)
        assertEquals("KG", body["meta"]!!.jsonObject["unit"]!!.jsonPrimitive.content)
        val row = body["upserts"]!!.jsonObject["sets"]!!.jsonArray.single().jsonObject
        assertEquals("NORMAL", row["type"]!!.jsonPrimitive.content)
        assertEquals(2, row["pause_reps"]!!.jsonArray.size)
        // Each row and delete carries when it changed here, so the server keeps the newer change.
        assertEquals("1000", row["_t"]!!.jsonPrimitive.content)
        val deleted = body["deletes"]!!.jsonObject["sets"]!!.jsonArray.single().jsonObject
        assertEquals("9", deleted["id"]!!.jsonPrimitive.content)
        assertEquals("2000", deleted["_t"]!!.jsonPrimitive.content)
        // A row with no stamp counts as changed now; health tables carry no times.
        val more = planSync(
            mapOf("workouts" to mapOf(3L to "{\"id\":3}"), "health_days" to mapOf(20_000L to "{\"id\":20000}")),
            mapOf("health_days" to mapOf(1L to "x")),
        )
        val body2 = Json.parseToJsonElement(syncBody(more.batches().single(), emptyMap(), reset = false, verify = false, now = 5_000)).jsonObject
        assertEquals("5000", body2["upserts"]!!.jsonObject["workouts"]!!.jsonArray.single().jsonObject["_t"]!!.jsonPrimitive.content)
        assertEquals(null, body2["upserts"]!!.jsonObject["health_days"]!!.jsonArray.single().jsonObject["_t"])
        assertEquals("1", body2["deletes"]!!.jsonObject["health_days"]!!.jsonArray.single().jsonPrimitive.content)
        // Nothing to send but a verify: still a well-formed body.
        Json.parseToJsonElement(syncBody(null, emptyMap(), reset = false, verify = true))
    }
}
