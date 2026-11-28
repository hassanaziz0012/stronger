package app.stronger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

/** Assisted lifts (less weight is better) and the single volume rule. */
class AssistedAndVolumeTest {
    private fun set(w: Double?, r: Int?, done: Boolean = true, type: SetType = SetType.NORMAL) =
        SessionSet(key = Keys.next(), weightKg = w, reps = r, done = done, type = type)

    private fun entity(workout: Long, kg: Double?, reps: Int, exercise: Long = 1, type: SetType = SetType.NORMAL) =
        SetEntity(workoutId = workout, exerciseId = exercise, exerciseIndex = 0, setIndex = 0, type = type, weightKg = kg, reps = reps)

    private val assisted = ExerciseEntity(id = 1, name = "Pull Up (Assisted)", bodyPart = BodyPart.BACK, equipment = Equipment.ASSISTED_BODYWEIGHT)
    private val bench = ExerciseEntity(id = 2, name = "Bench Press (Barbell)", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL)
    private val pushUp = ExerciseEntity(id = 3, name = "Push Up", bodyPart = BodyPart.CHEST, equipment = Equipment.REPS_ONLY)

    // ---- Records ----

    @Test fun lessAssistanceIsTheRecordNotMore() {
        val previous = bestsOf(listOf(entity(1, 30.0, 8)))
        assertEquals(30.0, previous.assist!!, 0.0)
        val out = computePrMasks(listOf(set(40.0, 6), set(25.0, 5)), TrackingType.WEIGHT_REPS, previous, hasHistory = true, assisted = true)
        assertEquals(0, out[0].prMask) // more help: no trophy of any kind
        assertEquals(Pr.ASSIST, out[1].prMask)
    }

    @Test fun assistedRepsRecordAndNoLoadRecords() {
        val previous = bestsOf(listOf(entity(1, 30.0, 8)))
        val out = computePrMasks(listOf(set(30.0, 10)), TrackingType.WEIGHT_REPS, previous, hasHistory = true, assisted = true)
        assertEquals(Pr.REPS, out[0].prMask)
        val heavier = computePrMasks(listOf(set(60.0, 8)), TrackingType.WEIGHT_REPS, previous, hasHistory = true, assisted = true)
        assertEquals(0, heavier[0].prMask)
    }

    @Test fun assistedRecordChanceGoesByLessHelp() {
        val bests = bestsOf(listOf(entity(1, 30.0, 8)))
        val ex = SessionExercise(key = Keys.next(), exerciseId = 1, sets = listOf(set(40.0, 5, done = false)))
        assertNull(recordChance(ex, 0, null, TrackingType.WEIGHT_REPS, bests, assisted = true))
        val lighter = ex.copy(sets = listOf(set(25.0, 5, done = false)))
        assertEquals(RecordChance.NOW, recordChance(lighter, 0, null, TrackingType.WEIGHT_REPS, bests, assisted = true))
        val reps = ex.copy(sets = listOf(set(40.0, 8, done = false)))
        assertEquals(RecordChance.ONE_MORE_REP, recordChance(reps, 0, null, TrackingType.WEIGHT_REPS, bests, assisted = true))
    }

    @Test fun recomputeFixesTrophiesOnAssistedHistory() {
        val rows = listOf(
            SetWithWorkout(entity(1, 30.0, 8).copy(id = 1), startedAt = 1, workoutName = "A"),
            // Saved under the old rules: more help counted as a weight record.
            SetWithWorkout(entity(2, 40.0, 8).copy(id = 2, prMask = Pr.WEIGHT), startedAt = 2, workoutName = "B"),
            SetWithWorkout(entity(3, 20.0, 8).copy(id = 3), startedAt = 3, workoutName = "C"),
        )
        val changed = recomputePrMasks(rows, TrackingType.WEIGHT_REPS, assisted = true).associateBy { it.id }
        assertEquals(0, changed.getValue(2).prMask)
        assertEquals(Pr.ASSIST, changed.getValue(3).prMask)
    }

    // ---- Strength trend ----

    @Test fun assistedScoreUsesBodyWeightLessAssistance() {
        val more = listOf(entity(1, 40.0, 8))
        val less = listOf(entity(2, 20.0, 8))
        assertEquals(0.0, sessionScore(less, TrackingType.WEIGHT_REPS, assisted = true, bodyKg = null), 0.0)
        val lessScore = sessionScore(less, TrackingType.WEIGHT_REPS, assisted = true, bodyKg = 80.0)
        assertEquals(estimatedOneRepMax(60.0, 8), lessScore, 1e-9)
        assertTrue(lessScore > sessionScore(more, TrackingType.WEIGHT_REPS, assisted = true, bodyKg = 80.0))
    }

    @Test fun recapGainsForAssistedComeFromLessHelp() {
        val zone = ZoneOffset.UTC
        fun at(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val ws = listOf(
            WorkoutEntity(id = 1, name = "W", startedAt = at(LocalDate.of(2026, 9, 10)), endedAt = at(LocalDate.of(2026, 9, 10)) + 1),
            WorkoutEntity(id = 2, name = "W", startedAt = at(LocalDate.of(2026, 10, 10)), endedAt = at(LocalDate.of(2026, 10, 10)) + 1),
        )
        val sets = listOf(entity(1, 30.0, 5), entity(2, 20.0, 5))
        val weights = listOf(at(LocalDate.of(2026, 10, 1)) to 80.0)
        val r = monthRecap(YearMonth.of(2026, 10), ws, sets, mapOf(1L to TrackingType.WEIGHT_REPS), weights, zone, assisted = setOf(1L))!!
        assertEquals(estimatedOneRepMax(60.0, 5) - estimatedOneRepMax(50.0, 5), r.gains.single().second, 1e-9)
        assertEquals(0.0, r.volumeKg, 0.0) // assistance isn't volume
    }

    // ---- Volume ----

    @Test fun volumeCountsWorkingSetsOfLoadedLiftsOnly() {
        val info = mapOf(1L to assisted, 2L to bench, 3L to pushUp)
        val sets = listOf(
            entity(1, 100.0, 5, exercise = 2),
            entity(1, 50.0, 10, exercise = 2, type = SetType.WARMUP),
            entity(1, 30.0, 8, exercise = 1),
            entity(1, null, 20, exercise = 3),
        )
        assertEquals(500.0, volumeLiftedKg(sets) { countsVolume(info[it]) }, 1e-9)
        assertEquals(0.0, volumeLiftedKg(sets) { countsVolume(null) }, 0.0)
    }
}
