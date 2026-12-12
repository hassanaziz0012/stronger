package app.stronger.data

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FinishWorkoutTest {
    private lateinit var env: DbTestEnv
    private var exId = 0L

    @Before fun setUp() = runBlocking {
        env = DbTestEnv()
        exId = env.repo.insertExercise(ExerciseEntity(name = "Bench Press", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL))
    }

    @After fun tearDown() = env.close()

    private fun session(startedAt: Long) = Session(
        name = "Push", startedAt = startedAt,
        exercises = listOf(
            SessionExercise(
                key = 1, exerciseId = exId,
                sets = listOf(
                    SessionSet(key = 2, weightKg = 60.0, reps = 8, done = true),
                    SessionSet(key = 3, weightKg = 62.5, reps = 6, done = true),
                    SessionSet(key = 4, weightKg = 65.0, reps = 5, done = false), // not ticked: dropped
                ),
            ),
            SessionExercise(key = 5, exerciseId = exId, sets = listOf(SessionSet(key = 6))), // empty: dropped
        ),
    )

    @Test fun finishSavesDoneSetsClearsTheSessionAndReturnsTheId() = runBlocking {
        val active = ActiveWorkout(env.context, env.repo, env.scope)
        active.start(session(startedAt = 1_000_000))
        val id = active.finish()?.id
        assertNotNull(id)
        assertNull(active.session.value)
        assertFalse(active.finishing.value)
        val w = env.db.workouts().get(id!!)!!
        assertEquals("Push", w.name)
        assertEquals(1_000_000L, w.startedAt)
        assertTrue(w.endedAt >= w.startedAt)
        val sets = env.db.workouts().sets(id)
        assertEquals(listOf(60.0, 62.5), sets.map { it.weightKg })
        assertEquals(listOf(0, 1), sets.map { it.setIndex })
        assertTrue("no history to beat, so no records", sets.all { it.prMask == 0 })

        // A later, heavier workout beats it and is marked as a record.
        val later = session(startedAt = 3_000_000).let { s ->
            s.copy(exercises = s.exercises.take(1).map { ex -> ex.copy(sets = listOf(SessionSet(key = 9, weightKg = 80.0, reps = 5, done = true))) })
        }
        active.start(later)
        val id2 = active.finish()!!.id
        assertTrue(env.db.workouts().sets(id2).single().prMask != 0)
    }

    @Test fun aDefaultNamedWorkoutIsSavedByWhatWasTrained() = runBlocking {
        val id = env.repo.finishWorkout(session(startedAt = 4_000_000).copy(name = "Evening Workout"))
        assertEquals("Chest", env.db.workouts().get(id)!!.name)
        val kept = env.repo.finishWorkout(session(startedAt = 5_000_000))
        assertEquals("Push", env.db.workouts().get(kept)!!.name)
    }

    @Test fun finishWithNoWorkoutDoesNothing() = runBlocking {
        val active = ActiveWorkout(env.context, env.repo, env.scope)
        assertNull(active.finish())
        assertEquals(0, env.repo.workoutCount())
    }

    @Test fun finishingTheSameWorkoutTwiceSavesItOnce() = runBlocking {
        val s = session(startedAt = 2_000_000)
        val first = env.repo.finishWorkout(s)
        val second = env.repo.finishWorkout(s)
        assertEquals(first, second)
        assertEquals(1, env.repo.workoutCount())
        assertEquals(2, env.db.workouts().allSets().size)
    }

    @Test fun insertFinishedReportsWhetherItWasNew() = runBlocking {
        val dao = env.db.workouts()
        val w = WorkoutEntity(name = "A", startedAt = 5_000, endedAt = 6_000)
        val set = SetEntity(workoutId = 0, exerciseId = exId, exerciseIndex = 0, setIndex = 0, weightKg = 50.0, reps = 5)
        val (id, isNew) = dao.insertFinished(w, listOf(set))
        assertTrue(isNew)
        val (id2, isNew2) = dao.insertFinished(w.copy(name = "B"), listOf(set, set))
        assertFalse(isNew2)
        assertEquals(id, id2)
        assertEquals("A", dao.get(id)!!.name)
        assertEquals(1, dao.sets(id).size)
        // A different start time is a different workout.
        assertTrue(dao.insertFinished(w.copy(startedAt = 7_000), listOf(set)).second)
        assertEquals(2, dao.all().size)
    }
}
