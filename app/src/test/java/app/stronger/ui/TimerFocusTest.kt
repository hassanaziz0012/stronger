package app.stronger.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.stronger.AppUi
import app.stronger.MainActivity
import app.stronger.StrongerApp
import app.stronger.data.BodyPart
import app.stronger.data.Equipment
import app.stronger.data.ExerciseEntity
import app.stronger.data.Session
import app.stronger.data.SessionExercise
import app.stronger.data.SessionSet
import app.stronger.data.SetTimer
import app.stronger.ui.workout.timerFace
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the full-screen set timer shows, without a screen. */
class TimerFaceTest {
    private val t = SetTimer(exKey = 1, setKey = 2, startedAt = 10_000, targetSeconds = 60, milestoneSeconds = 45, graceSeconds = 3)

    @Test fun countsDownThenFillsTheRingToTheGoal() {
        val ready = timerFace(t, 8_000, countdownSeconds = 4)
        assertEquals("2", ready.clock)
        assertEquals("Get ready", ready.status)
        assertEquals(0.5f, ready.progress, 1e-3f)
        val half = timerFace(t, 40_000, 4)
        assertEquals("0:30", half.clock)
        assertEquals(0.5f, half.progress, 1e-3f)
        assertEquals("Past last time", timerFace(t, 56_000, 4).status)
    }

    @Test fun pastTheGoalTheClockShowsWhatDoneWouldLog() {
        val grace = timerFace(t, 72_000, 4)
        assertTrue(grace.goalHit)
        assertEquals("1:00", grace.clock)
        assertEquals("Goal hit · +0:02", grace.status)
        assertEquals(1f, grace.progress, 0f)
        assertEquals("1:10", timerFace(t, 80_000, 4).clock)
        assertEquals("Paused", timerFace(t.copy(pausedAt = 30_000), 80_000, 4).status)
    }

    @Test fun withNoGoalTheRingLapsEachMinute() {
        val free = timerFace(t.copy(targetSeconds = null, milestoneSeconds = null), 100_000, 4)
        assertEquals("1:30", free.clock)
        assertEquals(0.5f, free.progress, 1e-3f)
        assertFalse(free.goalHit)
    }
}

/** Opening the set timer full screen, using it there, and closing it. With SHOT_DIR set, saves a picture of each state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class TimerFocusTest : AppUi() {
    private fun shown(text: String) = compose.onAllNodes(hasText(text) or hasContentDescription(text)).fetchSemanticsNodes().size
    private val c by lazy { ApplicationProvider.getApplicationContext<StrongerApp>().container }

    private fun shot(name: String) = System.getenv("SHOT_DIR")?.let {
        captureScreenRoboImage(File(it, "$name.png"), RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    /** Side plank, set 2 of 3, with [elapsed] seconds on the clock. */
    private fun plank(elapsed: Int) {
        offline()
        compose.mainClock.autoAdvance = false
        settle()
        val id = runBlocking { c.repo.insertExercise(ExerciseEntity(name = "Side Plank", bodyPart = BodyPart.CORE, equipment = Equipment.DURATION)) }
        c.active.start(
            Session(name = "Core", exercises = listOf(SessionExercise(key = 1, exerciseId = id, sets = listOf(
                SessionSet(key = 2, seconds = 60, done = true), SessionSet(key = 3, seconds = 60), SessionSet(key = 4, seconds = 60),
            )))),
        )
        ActivityScenario.launch(MainActivity::class.java)
        load()
        tap("Core")
        at(elapsed)
    }

    private fun at(elapsed: Int) {
        c.active.update { it.copy(setTimer = SetTimer(1, 3, System.currentTimeMillis() - elapsed * 1000L, targetSeconds = 60, milestoneSeconds = 45, graceSeconds = 3)) }
        settle()
    }

    @Test fun opensPausesAndLogsTheSet() {
        plank(20)
        shot("card")
        tap("Full screen timer")
        assertEquals(1, shown("Set 2 of 3"))
        assertEquals(1, shown("Goal 1:00"))
        assertEquals("the workout behind it is hidden from screen readers", 0, shown("Finish"))
        shot("running")
        tap("Pause")
        assertTrue(c.active.session.value!!.setTimer!!.paused)
        assertEquals(1, shown("Paused"))
        shot("paused")
        tap("Exit full screen")
        assertEquals(0, shown("Set 2 of 3"))
        assertNotNull("still timing", c.active.session.value!!.setTimer)
        tap("Full screen timer")
        at(62)
        shot("goal")
        tap("Done")
        assertEquals("the view closes with the timer", 0, shown("Set 2 of 3"))
        assertNull(c.active.session.value!!.setTimer)
        val set = c.active.session.value!!.exercises.single().sets[1]
        assertTrue(set.done)
        assertEquals(60, set.seconds)
    }

    @Test @Config(qualifiers = "w914dp-h411dp-420dpi")
    fun fitsOnItsSideAndInTheDark() {
        RuntimeEnvironment.setQualifiers("+night")
        plank(-2)
        tap("Full screen timer")
        assertEquals(1, shown("Get ready"))
        shot("ready-wide")
        tap("Go")
        at(50)
        assertEquals(1, shown("Past last time"))
        shot("running-wide")
        tap("Cancel timer")
        assertNull(c.active.session.value!!.setTimer)
        assertFalse(c.active.session.value!!.exercises.single().sets[1].done)
    }
}
