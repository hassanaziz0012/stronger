package app.stronger.data

import app.stronger.health.HealthSync
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusPoolTest {
    private fun set(w: Double?, r: Int?, type: SetType = SetType.NORMAL, sec: Int? = null) = MetricSet(type, w, r, sec, null)

    @Test fun volumeLeavesOutWarmups() {
        val sets = listOf(set(40.0, 10, SetType.WARMUP), set(100.0, 5), set(100.0, 4), set(80.0, 8, SetType.DROP))
        assertEquals(1540.0, FocusMetric.VOLUME_TOTAL.value(sets)!!, 1e-9)
        assertEquals(640.0, FocusMetric.VOLUME_MAX.value(sets)!!, 1e-9)
        assertEquals(17.0, FocusMetric.REPS_TOTAL.value(sets)!!, 1e-9)
        assertEquals(100.0, FocusMetric.WEIGHT_MAX.value(sets)!!, 1e-9)
    }

    @Test fun strengthMetricsGoByStraightRepsButVolumeAndTotalRepsCountEverything() {
        // 5 straight reps, then 3 more after a rest-pause.
        val paused = SessionSet(key = 1, weightKg = 100.0, reps = 8, pauseReps = listOf(3), done = true).metricSet()
        val plain = set(100.0, 6)
        assertEquals(5, paused.straightReps)
        assertEquals(5.0, FocusMetric.REPS_MAX.value(listOf(paused))!!, 1e-9)
        assertEquals(estimatedOneRepMax(100.0, 5), FocusMetric.ONE_RM_MAX.value(listOf(paused))!!, 1e-9)
        assertEquals(800.0, FocusMetric.VOLUME_TOTAL.value(listOf(paused))!!, 1e-9)
        assertEquals(8.0, FocusMetric.REPS_TOTAL.value(listOf(paused))!!, 1e-9)
        assertEquals(6.0, FocusMetric.REPS_MAX.value(listOf(paused, plain))!!, 1e-9)
        // A set that was all rest-pause reps has no straight reps, so it can't set a top weight.
        assertNull(FocusMetric.WEIGHT_MAX.value(listOf(SessionSet(key = 2, weightKg = 120.0, reps = 3, pauseReps = listOf(3)).metricSet())))
    }

    @Test fun changeIsAgainstLastSession() {
        val r = focusReadings(listOf(FocusMetric.VOLUME_TOTAL), listOf(set(100.0, 11)), listOf(set(100.0, 10))).single()
        assertEquals(10.0, r.changePct!!, 1e-9)
        val none = focusReadings(listOf(FocusMetric.DURATION_MAX), emptyList(), listOf(set(null, null, sec = 60))).single()
        assertNull(none.value)
        assertEquals(60.0, none.last!!, 1e-9)
        assertNull(none.changePct)
    }

    @Test fun defaultsAndParsing() {
        val bench = ExerciseEntity(name = "Bench", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL)
        assertEquals(listOf(FocusMetric.VOLUME_TOTAL), bench.focus)
        assertEquals(emptyList<FocusMetric>(), bench.copy(focusMetrics = "").focus)
        // Metrics that don't fit the exercise are dropped.
        assertEquals(listOf(FocusMetric.REPS_MAX), bench.copy(focusMetrics = "REPS_MAX,DURATION_MAX,BOGUS").focus)
        val pullUp = ExerciseEntity(name = "Pull Up (Assisted)", bodyPart = BodyPart.BACK, equipment = Equipment.ASSISTED_BODYWEIGHT)
        assertEquals(listOf(FocusMetric.REPS_TOTAL), pullUp.focus)
        assertEquals(emptyList<FocusMetric>(), pullUp.copy(focusMetrics = "VOLUME_TOTAL").focus)
    }

    private fun ex(id: Long) = SessionExercise(key = id, exerciseId = id, sets = listOf(SessionSet(key = id * 100)))

    @Test fun drawPicksDistinctExercisesUpToCount() {
        val pool = (1L..10L).map(::ex)
        val picked = drawFromPool(pool, 6, emptyMap(), emptyMap(), random = Random(1))
        assertEquals(6, picked.size)
        assertEquals(6, picked.map { it.exerciseId }.distinct().size)
        assertEquals(3, drawFromPool(pool.take(3), 6, emptyMap(), emptyMap(), random = Random(1)).size)
    }

    @Test fun drawFavoursExercisesNotDoneLately() {
        val now = 1_000L * 86_400_000L
        val pool = listOf(ex(1), ex(2))
        val lastDone = mapOf(1L to now) // 1 was done today; 2 never
        val counts = (0 until 2000).map { drawFromPool(pool, 1, lastDone, emptyMap(), now, Random(it)).single().exerciseId }.groupingBy { it }.eachCount()
        assertTrue("never-done one should win most draws: $counts", (counts[2L] ?: 0) > 1800)
    }

    @Test fun drawSpreadsOverBodyParts() {
        val parts = mapOf(1L to BodyPart.CHEST, 2L to BodyPart.CHEST, 3L to BodyPart.CHEST, 4L to BodyPart.CHEST, 5L to BodyPart.BACK, 6L to BodyPart.LEGS)
        val pool = (1L..6L).map(::ex)
        var balanced = 0
        repeat(500) { seed ->
            val picked = drawFromPool(pool, 3, emptyMap(), parts, random = Random(seed)).map { parts[it.exerciseId] }
            if (picked.toSet().size == 3) balanced++
        }
        // Pure random would give all three body parts only 8 of 20 times; round-robin over body parts always does.
        assertEquals(500, balanced)
    }

    @Test fun swapAndDrawAnotherUseWhatsLeft() {
        val t = TemplateEntity(id = 7, name = "Pool", exercisesJson = "[]", isPool = true)
        val s = poolSession(t, (1L..4L).map(::ex), 2, emptyMap(), emptyMap(), random = Random(3))
        assertEquals(2, s.exercises.size)
        assertEquals(2, s.poolLeft.size)
        val key = s.exercises.first().key
        val swapped = s.swapFromPool(key, random = Random(4))
        assertTrue(swapped.exercises.first().exerciseId !in s.exercises.map { it.exerciseId })
        val more = swapped.drawAnother(random = Random(5)).drawAnother(random = Random(6))
        assertEquals(4, more.exercises.size)
        assertEquals(4, more.exercises.map { it.exerciseId }.distinct().size)
        assertEquals(more, more.drawAnother()) // nothing left to draw
    }

    @Test fun wearableNightBeatsThePhoneGuessSameMorning() {
        val zone = ZoneId.of("Asia/Karachi")
        fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 11, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()
        val nights = listOf(
            HealthSync.Companion.Night(at(9, 23), at(10, 7), 480, origin = "com.google.android.apps.fitness"),
            HealthSync.Companion.Night(at(9, 23), at(10, 6), 400, origin = "nodomain.freeyourgadget.gadgetbridge", deep = 80, light = 240, rem = 80, awake = 20),
            HealthSync.Companion.Night(at(11, 0), at(11, 7), 420, origin = "com.google.android.apps.fitness"),
        )
        val kept = HealthSync.preferNights(nights, setOf("nodomain.freeyourgadget.gadgetbridge"), zone)
        assertEquals(listOf(400, 420), kept.map { it.asleepMinutes })
        val day = HealthSync.dailySummaries(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 10), zone, emptyMap(), emptyMap(), kept, emptyList()).single()
        assertEquals(80, day.sleepDeepMinutes)
        assertEquals(240, day.sleepLightMinutes)
        assertEquals(20, day.sleepAwakeMinutes)
        assertEquals("nodomain.freeyourgadget.gadgetbridge", day.source)
    }
}
