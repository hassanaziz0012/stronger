package app.stronger.data

import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The targeted queries behind the Workout, History and Profile screens agree with computing over every set. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryQueriesTest {
    private lateinit var env: DbTestEnv
    private val day = 86_400_000L
    private val now = System.currentTimeMillis()
    private var bench = 0L
    private var assisted = 0L
    private var run = 0L

    @Before fun seed() = runBlocking {
        env = DbTestEnv()
        bench = env.repo.insertExercise(ExerciseEntity(name = "Bench", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL))
        assisted = env.repo.insertExercise(ExerciseEntity(name = "Assisted Pull Up", bodyPart = BodyPart.BACK, equipment = Equipment.ASSISTED_BODYWEIGHT))
        run = env.repo.insertExercise(ExerciseEntity(name = "Run", bodyPart = BodyPart.CARDIO, equipment = Equipment.CARDIO))
        // 40 workouts, 5 days apart, spanning ~200 days; some sets are warm-ups, blank, or records.
        for (i in 0 until 40) {
            val start = now - i * 5 * day - 3_600_000
            val w = env.db.workouts().insert(WorkoutEntity(name = "W$i", startedAt = start, endedAt = start + 3_000_000))
            val sets = mutableListOf<SetEntity>()
            sets += SetEntity(workoutId = w, exerciseId = bench, exerciseIndex = 0, setIndex = 0, type = SetType.WARMUP, weightKg = 20.0, reps = 10)
            sets += SetEntity(workoutId = w, exerciseId = bench, exerciseIndex = 0, setIndex = 1, weightKg = 60.0 + i % 7, reps = 5, prMask = if (i % 6 == 0) 1 else 0)
            sets += SetEntity(workoutId = w, exerciseId = bench, exerciseIndex = 0, setIndex = 2, weightKg = null, reps = 8)
            sets += SetEntity(workoutId = w, exerciseId = assisted, exerciseIndex = 1, setIndex = 0, weightKg = 30.0, reps = 6, prMask = if (i % 4 == 0) 2 else 0)
            if (i % 3 == 0) sets += SetEntity(workoutId = w, exerciseId = run, exerciseIndex = 2, setIndex = 0, seconds = 600 + i, distanceKm = 2.0)
            env.db.workouts().insertSets(sets)
        }
    }

    @After fun close() = env.close()

    private suspend fun everySet() = env.db.workouts().allSets()

    @Test fun allTimeVolumeFromSqlMatchesSummingEverySet() = runBlocking {
        val exercises = env.repo.exerciseIndex.first()
        val counts = { id: Long -> countsVolume(exercises[id]) }
        val old = volumeLiftedKg(everySet(), counts)
        val new = totalVolumeKg(env.repo.volumeByExercise.first(), counts)
        assertTrue(old > 0)
        assertEquals(old, new, 1e-6)
    }

    @Test fun recentRecordsMatchSortingEveryRecordSet() = runBlocking {
        val starts = env.db.workouts().all().associateBy { it.id }
        val old = everySet().sortedWith(compareBy({ it.workoutId }, { it.exerciseIndex }, { it.setIndex }))
            .filter { it.prMask != 0 }.sortedByDescending { starts[it.workoutId]?.startedAt ?: 0 }.take(8)
        assertEquals(8, old.size)
        assertEquals(old.map { it.id }, env.repo.recentRecords(8).first().map { it.id })
    }

    @Test fun setsSinceHoldsExactlyTheSetsOfRecentWorkouts() = runBlocking {
        val from = now - 70 * day
        val starts = env.db.workouts().all().associate { it.id to it.startedAt }
        val old = everySet().filter { starts[it.workoutId]!! >= from }
        val new = env.repo.setsSince(from).first()
        assertTrue(new.size < everySet().size)
        assertEquals(old.map { it.id }.sorted(), new.map { it.id }.sorted())
    }

    @Test fun boundedSetsGiveTheSamePlateausAsAllSets() = runBlocking {
        val workouts = env.db.workouts().all()
        val startedAt = workouts.associate { it.id to it.startedAt }
        val tracking = env.repo.exerciseIndex.first().mapValues { it.value.tracking }
        val assistedIds = setOf(assisted)
        val old = progressByExercise(everySet(), startedAt, tracking, now, assistedIds, 80.0)
        val windowStart = LocalDate.now().minusDays(71).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val new = progressByExercise(env.repo.setsSince(windowStart).first(), startedAt, tracking, now, assistedIds, 80.0)
        assertTrue(old.isNotEmpty())
        assertEquals(old, new)
    }

    @Test fun boundedSetsGiveTheSameMonthRecapAsAllSets() = runBlocking {
        val zone = ZoneId.systemDefault()
        val month = java.time.YearMonth.from(LocalDate.now()).minusMonths(1)
        val workouts = env.db.workouts().all()
        val tracking = env.repo.exerciseIndex.first().mapValues { it.value.tracking }
        val weights = listOf(now - 40 * day to 80.0, now - 10 * day to 79.0)
        val old = monthRecap(month, workouts, everySet(), tracking, weights, zone, setOf(assisted))
        val from = java.time.YearMonth.from(LocalDate.now()).minusMonths(4).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val new = monthRecap(month, workouts, env.repo.setsSince(from).first(), tracking, weights, zone, setOf(assisted))
        assertTrue(old != null)
        assertEquals(old, new)
    }

    @Test fun historyCardsBuiltPerWorkoutMatchTheWholeHistoryBuild() = runBlocking {
        val exercises = env.repo.exerciseIndex.first()
        val workouts = env.db.workouts().all()
        val whole = app.stronger.ui.history.buildCards(workouts, everySet(), exercises)
        val perWorkout = workouts.map { w -> app.stronger.ui.history.buildCards(listOf(w), env.db.workouts().sets(w.id), exercises).first() }
        assertEquals(whole, perWorkout)
    }

    @Test fun cardioFromRecentSetsMatches() = runBlocking {
        val exercises = env.repo.exerciseIndex.first()
        val workouts = env.db.workouts().all()
        val old = app.stronger.ui.profile.strongerCardio(everySet(), workouts, exercises, now)
        val from = LocalDate.now().minusDays(8).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val new = app.stronger.ui.profile.strongerCardio(env.repo.setsSince(from).first(), workouts, exercises, now)
        assertTrue(old.isNotEmpty())
        assertEquals(old, new)
    }
}
