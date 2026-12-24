package app.stronger.ui

import android.content.Intent
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.lifecycle.SavedStateHandle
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
import app.stronger.ui.workout.EditorMode
import app.stronger.ui.workout.LocalEditor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the workout editors do when Android closes the app, or when they're opened twice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class EditorSurvivalTest : AppUi() {
    private val c by lazy { ApplicationProvider.getApplicationContext<StrongerApp>().container }

    @Test fun anUnsavedTemplateEditComesBackAfterTheAppWasClosed() {
        val before = SavedStateHandle()
        val editor = LocalEditor(c.repo, EditorMode.Template(-1), before)
        settle()
        editor.update { it.copy(name = "Pull", exercises = listOf(SessionExercise(exerciseId = 7, sets = listOf(SessionSet(reps = 8))))) }
        editor.setEndedAt(1234)
        // What Android keeps is the bundle; the editor itself is gone.
        val restored = LocalEditor(c.repo, EditorMode.Template(-1), SavedStateHandle.createHandle(before.savedStateProvider().saveState(), null))
        settle()
        assertEquals(editor.session.value, restored.session.value)
        assertEquals(1234L, restored.endedAt.value)
    }

    @Test fun openingTheWorkoutFromItsNotificationLeavesNoBlankScreenBehind() {
        offline()
        compose.mainClock.autoAdvance = false
        settle()
        val id = runBlocking { c.repo.insertExercise(ExerciseEntity(name = "Side Plank", bodyPart = BodyPart.CORE, equipment = Equipment.DURATION)) }
        c.active.start(Session(name = "Core", exercises = listOf(SessionExercise(key = 1, exerciseId = id, sets = listOf(SessionSet(key = 2, seconds = 60))))))
        ActivityScenario.launch(MainActivity::class.java).let { app ->
            load()
            tap("Core")
            tap("Side Plank options")
            tap("Exercise details")
            app.onActivity { a -> MainActivity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }.invoke(a, Intent().putExtra(MainActivity.EXTRA_OPEN_WORKOUT, true)) }
            load()
            assertEquals("the workout is on screen", 1, shown("Finish"))
            app.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            load()
            assertEquals("back goes home, not to the exercise or a second copy", 1, shown("In progress"))
            tap("Core")
            c.active.discard()
            load()
            assertNull(c.active.session.value)
            assertEquals("a workout that's gone doesn't leave an empty screen", 1, shown("Exercises"))
        }
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text) or hasContentDescription(text)).fetchSemanticsNodes().size
}
