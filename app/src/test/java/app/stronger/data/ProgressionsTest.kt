package app.stronger.data

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The pure rules: picking steps, when you've earned the next one, and what a workout starts with. */
class ProgressionLogicTest {
    private fun step(id: Long, position: Int, advance: Int? = null, start: Int? = null, archived: Boolean = false) =
        ProgressionEntity(id = id, exerciseId = 1, position = position, name = "S$id", startGoal = start, advanceGoal = advance, isArchived = archived)

    private val steps = listOf(step(3, 2), step(1, 0, advance = 10), step(2, 1, archived = true), step(4, 3))

    @Test fun activeStepsLeaveOutArchivedOnesAndKeepTheirOrder() {
        assertEquals(listOf(1L, 3L, 4L), steps.active().map { it.id })
    }

    @Test fun nextStepSkipsArchivedStepsAndEndsAtTheLast() {
        assertEquals(3L, nextStep(steps, 1)?.id)
        assertEquals(4L, nextStep(steps, 3)?.id)
        assertNull(nextStep(steps, 4))
        assertNull(nextStep(steps, null))
    }

    private fun set(seconds: Int?, step: Long?, type: SetType = SetType.NORMAL) =
        SetEntity(workoutId = 1, exerciseId = 1, exerciseIndex = 0, setIndex = 0, type = type, seconds = seconds, progressionId = step)

    @Test fun readyForNextStepNeedsEveryWorkingSetAtTheGoal() {
        val s = step(1, 0, advance = 10)
        assertTrue(readyForNextStep(listOf(set(10, 1), set(12, 1), set(2, 1, SetType.WARMUP)), s, TrackingType.DURATION))
        assertFalse(readyForNextStep(listOf(set(10, 1), set(9, 1)), s, TrackingType.DURATION))
        assertFalse("sets at another step don't count", readyForNextStep(listOf(set(30, 2)), s, TrackingType.DURATION))
        assertFalse("no goal, no suggestion", readyForNextStep(listOf(set(30, 1)), step(1, 0), TrackingType.DURATION))
        assertFalse(readyForNextStep(null, s, TrackingType.DURATION))
    }

    @Test fun readyNowOnlyOnceEveryWorkingSetIsTicked() {
        val s = step(1, 0, advance = 8)
        val ex = SessionExercise(
            key = 1, exerciseId = 1, progressionId = 1,
            sets = listOf(SessionSet(key = 2, reps = 8, done = true), SessionSet(key = 3, reps = 9, done = false)),
        )
        assertFalse(readyForNextStepNow(ex, s, TrackingType.REPS))
        val done = ex.copy(sets = ex.sets.map { it.copy(done = true) })
        assertTrue(readyForNextStepNow(done, s, TrackingType.REPS))
        assertFalse("done at a different step", readyForNextStepNow(done.copy(progressionId = 2), s, TrackingType.REPS))
    }

    @Test fun aWorkoutTakesEachExercisesCurrentStepButKeepsOnesAlreadyChosen() {
        val session = Session(
            name = "W",
            exercises = listOf(
                SessionExercise(key = 1, exerciseId = 10),
                SessionExercise(key = 2, exerciseId = 20, progressionId = 7),
                SessionExercise(key = 3, exerciseId = 30),
            ),
        )
        val current = mapOf(10L to 5L, 20L to 6L)
        val stepped = session.withSteps { current[it] }
        assertEquals(listOf(5L, 7L, null), stepped.exercises.map { it.progressionId })
        assertEquals(mapOf(10L to 5L, 20L to 7L, 30L to null), stepped.stepsByExercise())
    }

    @Test fun aNewStepStartsBlankWorkingSetsAtItsStartGoal() {
        val session = Session(
            name = "W",
            exercises = listOf(
                SessionExercise(
                    key = 1, exerciseId = 10, progressionId = 5,
                    sets = listOf(
                        SessionSet(key = 2, type = SetType.WARMUP),
                        SessionSet(key = 3),
                        SessionSet(key = 4, seconds = 20),
                        SessionSet(key = 5, seconds = 3, done = true),
                    ),
                ),
            ),
        )
        val steps = mapOf(5L to step(5, 0, start = 1))
        val started = session.withStartGoals(steps::get, { TrackingType.DURATION }) { false }
        assertEquals(listOf(null, 1, 20, 3), started.exercises.single().sets.map { it.seconds })
        val withHistory = session.withStartGoals(steps::get, { TrackingType.DURATION }) { true }
        assertEquals("history at the step wins", session, withHistory)
    }

    @Test fun templatesNeverKeepAStep() {
        val session = Session(name = "W", exercises = listOf(SessionExercise(key = 1, exerciseId = 10, progressionId = 5, sets = listOf(SessionSet(key = 2, reps = 5, done = true)))))
        assertTrue(session.asTemplateExercises().all { it.progressionId == null })
        assertTrue(session.exercises.freshCopy().all { it.progressionId == null })
    }

    @Test fun labelsNameTheStep() {
        assertEquals("Hang · One hand", withStep("Hang", step(1, 0).copy(name = "One hand")))
        assertEquals("Hang", withStep("Hang", null))
    }
}

/** Progressions against a real database: records per step, removing steps and labelling old workouts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProgressionsDbTest {
    private lateinit var env: DbTestEnv
    private var hang = 0L

    @Before fun setUp() = runBlocking {
        env = DbTestEnv()
        hang = env.repo.insertExercise(ExerciseEntity(name = "Inverted Knee Hang", bodyPart = BodyPart.LEGS, equipment = Equipment.DURATION, isCustom = true))
    }

    @After fun tearDown() = env.close()

    private suspend fun hold(startedAt: Long, seconds: Int, step: Long?): List<SetEntity> {
        val session = Session(
            name = "Legs", startedAt = startedAt,
            exercises = listOf(SessionExercise(key = 1, exerciseId = hang, progressionId = step, sets = listOf(SessionSet(key = 2, seconds = seconds, done = true)))),
        )
        val id = env.repo.finishWorkout(session, endedAt = startedAt + 60_000)
        return env.db.workouts().sets(id)
    }

    @Test fun theFirstStepAddedBecomesCurrentAndLaterOnesDont() = runBlocking {
        val two = env.repo.addProgression(hang, "Two hands", startGoal = 1, advanceGoal = 10)
        val one = env.repo.addProgression(hang, "One hand")
        assertEquals(two, env.repo.getExercise(hang)!!.currentProgressionId)
        assertEquals(listOf(0, 1), env.repo.progressionsFor(hang).sortedBy { it.position }.map { it.position })
        env.repo.setCurrentProgression(hang, one)
        assertEquals(one, env.repo.getExercise(hang)!!.currentProgressionId)
    }

    @Test fun recordsAndHistoryAreKeptPerStep() = runBlocking {
        val two = env.repo.addProgression(hang, "Two hands")
        val one = env.repo.addProgression(hang, "One hand")
        hold(1_000_000, 30, two)
        val firstAtOne = hold(2_000_000, 3, one).single()
        assertEquals("a new step starts its own records, not a drop from 30 s", 0, firstAtOne.prMask)
        assertEquals(one, firstAtOne.progressionId)
        val better = hold(3_000_000, 5, one).single()
        assertTrue("5 s beats 3 s at the same step, though not 30 s at the easier one", better.prMask != 0)

        val atOne = env.repo.history(listOf(hang), steps = mapOf(hang to one))
        assertEquals(listOf(5), atOne.previous[hang]!!.map { it.seconds })
        val atTwo = env.repo.history(listOf(hang), steps = mapOf(hang to two))
        assertEquals(listOf(30), atTwo.previous[hang]!!.map { it.seconds })
        assertEquals("no step given: everything, as before", listOf(5), env.repo.history(listOf(hang)).previous[hang]!!.map { it.seconds })
    }

    @Test fun removingAStepArchivesItWhenItHasSetsAndMovesYouOn() = runBlocking {
        val a = env.repo.addProgression(hang, "A")
        val b = env.repo.addProgression(hang, "B")
        val c = env.repo.addProgression(hang, "C")
        hold(1_000_000, 10, a)
        env.repo.removeProgression(a)
        assertTrue(env.db.progressions().get(a)!!.isArchived)
        assertEquals(b, env.repo.getExercise(hang)!!.currentProgressionId)
        env.repo.setCurrentProgression(hang, c)
        env.repo.removeProgression(c)
        assertNull("no sets: deleted", env.db.progressions().get(c))
        assertEquals("the last step removed: back to the one before", b, env.repo.getExercise(hang)!!.currentProgressionId)
    }

    @Test fun aStepTheWorkoutInProgressUsesIsArchived() = runBlocking {
        val a = env.repo.addProgression(hang, "A")
        env.repo.removeProgression(a, Session(name = "w", exercises = listOf(SessionExercise(exerciseId = hang, progressionId = a))))
        assertTrue(env.db.progressions().get(a)!!.isArchived)
    }

    @Test fun reorderingSavesPositions() = runBlocking {
        val a = env.repo.addProgression(hang, "A")
        val b = env.repo.addProgression(hang, "B")
        val steps = env.repo.progressionsFor(hang).sortedBy { it.position }
        env.repo.saveProgressions(steps.reversed())
        assertEquals(listOf(b, a), env.repo.progressionsFor(hang).sortedBy { it.position }.map { it.id })
    }

    @Test fun pastWorkoutsCanBeLabelledWithAStep() = runBlocking {
        hold(1_000_000, 4, null)
        hold(2_000_000, 6, null)
        val two = env.repo.addProgression(hang, "Two hands")
        env.repo.assignHistory(hang, two)
        assertTrue(env.db.workouts().allSets().all { it.progressionId == two })
    }

    @Test fun aWorkoutFromHistoryKeepsItsStep() = runBlocking {
        val two = env.repo.addProgression(hang, "Two hands")
        hold(1_000_000, 4, two)
        val id = env.db.workouts().all().single().id
        assertEquals(two, env.repo.sessionFromWorkout(id)!!.exercises.single().progressionId)
    }
}
