package app.stronger.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.stronger.AppUi
import app.stronger.MainActivity
import app.stronger.StrongerApp
import app.stronger.data.Session
import app.stronger.data.isPaused
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Pausing and resuming a workout from the workout screen and from the home screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class PauseUiTest : AppUi() {
    private fun shown(text: String) = compose.onAllNodes(hasText(text) or hasContentDescription(text)).fetchSemanticsNodes().size

    @Test fun pauseAndResume() {
        offline()
        compose.mainClock.autoAdvance = false
        val c = ApplicationProvider.getApplicationContext<StrongerApp>().container
        settle()
        c.active.start(Session(name = "Errands", startedAt = System.currentTimeMillis() - 20 * 60_000L))
        ActivityScenario.launch(MainActivity::class.java)
        load()
        val paused = { c.active.session.value!!.isPaused }
        assertEquals(1, shown("In progress"))
        tap("Errands")
        tap("Pause workout")
        assertEquals(true, paused())
        assertEquals(1, shown("Workout paused"))
        tap("Resume workout")
        assertEquals(false, paused())
        assertEquals(0, shown("Workout paused"))

        tap("Pause workout")
        tap("Minimize workout")
        assertEquals(1, shown("Paused"))
        tap("Errands")
        assertEquals("opening it leaves it paused", true, paused())
        tap("Minimize workout")
        tap("Resume")
        assertEquals("the button resumes it", false, paused())
    }
}
