package app.stronger.ui

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.stronger.AppContainer
import app.stronger.AppUi
import app.stronger.MainActivity
import app.stronger.StrongerApp
import app.stronger.data.Session
import app.stronger.data.SessionExercise
import app.stronger.data.SessionSet
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Counting plates in the real app: from the exercise's menu, to a ticked set, to its page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class PlatesUiTest : AppUi() {
    private val lift = "Leg Extension (Machine)"

    private fun shown(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun type(label: String, text: String) {
        compose.onAllNodes(hasSetTextAction() and hasText(label))[0].performTextInput(text)
        settle()
    }

    private fun start(): Pair<AppContainer, Long> {
        offline()
        compose.mainClock.autoAdvance = false
        val c = ApplicationProvider.getApplicationContext<StrongerApp>().container.also { settle() }
        val id = runBlocking {
            if (c.db.exercises().all().isEmpty()) { c.settings.setSeedVersion(0); c.repo.seedIfNeeded() }
            c.db.exercises().all().first { it.name == lift }.id
        }
        return c to id
    }

    @Test fun anExerciseMovesFromKgToPlatesOnANewMachine() {
        val (c, id) = start()
        fun session(day: Long, vararg sets: SessionSet) = Session(
            name = "Legs", startedAt = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(day), exercises = listOf(SessionExercise(key = 1, exerciseId = id, sets = sets.toList())),
        )
        runBlocking { session(3, SessionSet(key = 2, weightKg = 40.0, reps = 10, done = true)).let { c.repo.finishWorkout(it, it.startedAt + 3_600_000) } }
        c.active.start(session(0, SessionSet(key = 2)))
        ActivityScenario.launch(MainActivity::class.java)
        load()
        tap("Legs")
        assertEquals(1, shown("40 × 10"))

        tap("$lift options")
        tap("Count plates")
        tap("Add a machine")
        type("Name", "Black machine")
        tap("Save")
        val ex = c.active.session.value!!.exercises.single()
        val machine = runBlocking { c.db.machines().all().single() }
        assertEquals("Black machine", machine.name)
        assertNull(machine.plateKg)
        assertEquals(machine.id, ex.machineId)
        assertEquals(1, shown("On Black machine"))
        assertEquals(1, shown("PLATES"))
        assertEquals("the kg from last time don't show against plates", 0, shown("40 × 10"))

        c.active.update { s -> s.copy(exercises = s.exercises.map { e -> e.copy(sets = listOf(e.sets.single().copy(plates = 7.0, reps = 10))) }) }
        tap("Complete $lift set 1")
        runBlocking { c.active.finish() }
        val saved = runBlocking { c.db.workouts().allSets().single { it.plates != null } }
        assertEquals(7.0, saved.plates!!, 0.0)
        assertEquals(machine.id, saved.machineId)
        assertNull(saved.weightKg)
        assertEquals("the next workout starts there", machine.id, runBlocking { c.repo.getExercise(id)!!.currentMachineId })
    }

    @Test fun anExerciseThatNeverCountedPlatesShowsNoneOfIt() {
        val (c, id) = start()
        c.active.start(Session(name = "Legs", startedAt = System.currentTimeMillis(), exercises = listOf(SessionExercise(key = 1, exerciseId = id, sets = listOf(SessionSet(key = 2))))))
        ActivityScenario.launch(MainActivity::class.java)
        load()
        tap("Legs")
        assertEquals(0, shown("PLATES"))
        assertEquals(1, shown("KG"))
    }
}
