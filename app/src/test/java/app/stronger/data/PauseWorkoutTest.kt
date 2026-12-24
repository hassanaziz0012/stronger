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
class PauseWorkoutTest {
    private val min = 60_000L
    private val t0 = 1_700_000_000_000L
    private lateinit var env: DbTestEnv
    private var exId = 0L

    @Before fun setUp() = runBlocking {
        env = DbTestEnv()
        exId = env.repo.insertExercise(ExerciseEntity(name = "Bench Press", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL))
    }

    @After fun tearDown() = env.close()

    /** One set per entry: the minute it was ticked at, or null for one still to do. */
    private fun session(vararg doneAt: Long?, startedAt: Long = t0) = Session(name = "Push", startedAt = startedAt, exercises = listOf(
        SessionExercise(key = 1, exerciseId = exId, sets = doneAt.mapIndexed { i, at ->
            SessionSet(key = 10L + i, weightKg = 60.0, reps = 8, done = at != null, doneAt = at?.let { startedAt + it * min })
        }),
    ))

    private fun end(s: Session, atMinute: Long) = (s.realEnd(t0 + atMinute * min) { 120 } - t0) / min
    private fun duration(s: Session, atMinute: Long) = s.realEnd(t0 + atMinute * min) { 120 }.let { (it - t0 - s.pausedMillis(it)) / min }

    @Test fun theClockStandsStillWhilePaused() {
        val paused = session(5).paused(t0 + 10 * min)
        assertEquals(10 * min, paused.elapsedMillis(t0 + 10 * min))
        assertEquals(10 * min, paused.elapsedMillis(t0 + 100 * min))
        val resumed = paused.resumed(t0 + 100 * min)
        assertEquals(15 * min, resumed.elapsedMillis(t0 + 105 * min))
        val again = resumed.paused(t0 + 110 * min).resumed(t0 + 130 * min)
        assertEquals(25 * min, again.elapsedMillis(t0 + 135 * min))
        assertEquals("pausing twice changes nothing", paused, paused.paused(t0 + 50 * min))
        assertEquals("nor does resuming twice", resumed, resumed.resumed(t0 + 200 * min))
    }

    @Test fun pausingEndsTheRestAndHoldsTheSetTimer() {
        val s = session(5, null).copy(restEndsAt = t0 + 11 * min, setTimer = SetTimer(1, 11, startedAt = t0 + 9 * min))
        val paused = s.paused(t0 + 10 * min)
        assertNull(paused.restEndsAt)
        assertEquals(1 * min, paused.setTimer!!.elapsedMillis(t0 + 60 * min))
        assertTrue(paused.resumed(t0 + 60 * min).setTimer!!.paused)
        assertNull("no finish time while paused", paused.estimatedEnd(3 * min, t0 + 60 * min))
    }

    @Test fun anErrandInTheMiddleDoesNotCount() {
        // Sets at 5 and 20, paused 21 to 111, last set at 120.
        val s = session(5, 20, 120).copy(pauses = listOf(WorkoutPause(t0 + 21 * min, t0 + 111 * min)))
        assertEquals(120, end(s, 121))
        assertEquals(30, duration(s, 121))
    }

    @Test fun aPauseIsNotTimeSinceTheLastSet() {
        val s = session(20, null).copy(pauses = listOf(WorkoutPause(t0 + 21 * min, t0 + 111 * min)))
        assertEquals("5 active minutes after the last set: still going", 115, end(s, 115))
        assertEquals(25, duration(s, 115))
        assertEquals("left open after the pause: ends after the last set", 22, end(s, 150))
        assertEquals("only the paused minute before that end is taken off", 21, duration(s, 150))
    }

    @Test fun finishingWhilePausedEndsAtThePause() {
        val s = session(20, null).paused(t0 + 25 * min)
        assertEquals(25, end(s, 300))
        assertEquals(25, duration(s, 300))
        assertEquals("nothing ticked", 25, end(session(null).paused(t0 + 25 * min), 300))
    }

    @Test fun stillTrainingCountsFromTheResume() {
        val s = session(20, null).paused(t0 + 21 * min)
        assertEquals(t0 + 20 * min, s.lastActivityAt())
        assertEquals(t0 + 111 * min, s.resumed(t0 + 111 * min).lastActivityAt())
    }

    @Test fun savedDurationLeavesPausesOutAndSurvivesAnEdit() = runBlocking {
        val s = session(5, 20, 120).copy(pauses = listOf(WorkoutPause(t0 + 21 * min, t0 + 111 * min)))
        val id = env.repo.finishWorkout(s, endedAt = t0 + 120 * min)
        val w = env.db.workouts().get(id)!!
        assertEquals(t0 + 120 * min, w.endedAt)
        assertEquals(30 * min, w.durationMillis)
        env.repo.updateWorkout(id, env.repo.sessionFromWorkout(id)!!, w.endedAt)
        assertEquals(30 * min, env.db.workouts().get(id)!!.durationMillis)
        assertEquals("round-trips through the cloud", w, workoutFromCloud(w.cloudRow()))
    }

    @Test fun tickingASetResumes() {
        val now = System.currentTimeMillis()
        val active = ActiveWorkout(env.context, env.repo, env.scope)
        active.start(session(null, null, startedAt = now - 60 * min).copy(pauses = listOf(WorkoutPause(now - 50 * min))))
        assertTrue(active.session.value!!.isPaused)
        active.toggleSet(1, 10)
        val s = active.session.value!!
        assertFalse(s.isPaused)
        assertNotNull(s.exercises[0].sets[0].doneAt)
        assertEquals(10.0, s.elapsedMillis(System.currentTimeMillis()) / min.toDouble(), 0.5)
        active.pause()
        assertTrue(active.session.value!!.isPaused)
        active.resume()
        assertFalse(active.session.value!!.isPaused)
    }
}
