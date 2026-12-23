package app.stronger.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.stronger.AppContainer
import app.stronger.AppUi
import app.stronger.MainActivity
import app.stronger.StrongerApp
import app.stronger.data.Session
import app.stronger.data.SessionExercise
import app.stronger.data.SessionSet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real app, touched: dragging an exercise by its name, and the prompt for a new version. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class ReorderAndUpdateUiTest : AppUi() {
    private val names = listOf(
        "Bench Press (Barbell)", "Squat (Barbell)", "Deadlift (Barbell)", "Pull Up",
        "Leg Press", "Bicep Curl (Dumbbell)", "Leg Extension (Machine)", "Push Up",
    )

    private fun start(): AppContainer {
        offline()
        compose.mainClock.autoAdvance = false
        return ApplicationProvider.getApplicationContext<StrongerApp>().container.also { settle() }
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size
    private fun reordering() = compose.onAllNodes(hasContentDescription("Reordering exercises")).fetchSemanticsNodes().isNotEmpty()

    /** A live workout with [names], keyed 1.., three sets each. */
    private fun workout(c: AppContainer) {
        // Tests in one JVM share the settings, "already seeded" included, but each has a new database.
        val ids = runBlocking {
            if (c.db.exercises().all().isEmpty()) { c.settings.setSeedVersion(0); c.repo.seedIfNeeded() }
            c.db.exercises().all()
        }.associate { it.name to it.id }
        c.active.start(Session(name = "Long", startedAt = System.currentTimeMillis(), exercises = names.mapIndexed { i, n ->
            SessionExercise(key = i + 1L, exerciseId = ids.getValue(n), sets = List(3) { SessionSet(key = 100L * (i + 1) + it, reps = 8) })
        }))
        ActivityScenario.launch(MainActivity::class.java)
        load()
        tap("Long")
    }

    @Test fun draggingShowsOnlyNamesAndDropsWhereReleased() {
        val c = start()
        workout(c)
        // Two of the eight exercises fill the screen; held, all of them are on it.
        assertEquals(0, shown("Push Up"))
        hold(names[0], 0f)
        assertEquals(true, reordering())
        for (n in names) assertEquals(n, true, shown(n) > 0)
        release(names[0])
        assertEquals("letting go without moving changes nothing", (1L..8L).toList(), c.active.session.value!!.exercises.map { it.key })
        assertEquals(false, reordering())

        hold(names[0], 700f)
        release(names[0])
        assertEquals("first to last in one drag", listOf(2L, 3L, 4L, 5L, 6L, 7L, 8L, 1L), c.active.session.value!!.exercises.map { it.key })
        assertEquals(false, reordering())
        assertEquals("the dropped exercise is on screen, in full", 1, shown(names[0]))

        hold(names[0], -700f)
        release(names[0])
        assertEquals("and back up", (1L..8L).toList(), c.active.session.value!!.exercises.map { it.key })
    }

    @Test fun aNewVersionIsOfferedOnceADay() {
        val c = start()
        saveNewerRelease(c)
        ActivityScenario.launch(MainActivity::class.java)
        load()
        assertEquals(1, shown("Stronger 99.0.0 is out"))
        assertEquals("the changelog, without the installed version's", 0, shown("Old news"))
        tap("Later")
        assertEquals(0, shown("Stronger 99.0.0 is out"))
        c.updater.checkDaily()
        load()
        assertEquals("not again today", 0, shown("Stronger 99.0.0 is out"))
    }

    @Test fun anUpdateWaitsForTheWorkoutToEnd() {
        val c = start()
        saveNewerRelease(c)
        workout(c)
        tap("Minimize workout")
        assertEquals("not on the home screen either, mid-workout", 0, shown("Stronger 99.0.0 is out"))
        c.active.discard()
        load()
        assertEquals(1, shown("Stronger 99.0.0 is out"))
    }
}
