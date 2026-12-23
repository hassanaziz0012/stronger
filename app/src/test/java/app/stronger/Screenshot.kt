package app.stronger

import android.os.Looper
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.stronger.data.MeasureKind
import app.stronger.data.MeasurementEntity
import app.stronger.data.Session
import app.stronger.data.SessionExercise
import app.stronger.data.SessionSet
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Opens the real app on made-up workouts, taps through it and saves a PNG, with no phone or emulator.
 * Not a real test: skipped unless SHOT_OUT is set. Use scripts/screenshot.sh.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class Screenshot {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun save() {
        val out = System.getenv("SHOT_OUT")
        assumeTrue("only for scripts/screenshot.sh", !out.isNullOrEmpty())
        // Nothing here may reach the network.
        for (p in listOf("http", "https")) { System.setProperty("$p.proxyHost", "127.0.0.1"); System.setProperty("$p.proxyPort", "9") }
        if (System.getenv("SHOT_DARK") == "1") RuntimeEnvironment.setQualifiers("+night")
        compose.mainClock.autoAdvance = false

        val container = ApplicationProvider.getApplicationContext<StrongerApp>().container
        settle()
        var seeded = false
        CoroutineScope(Dispatchers.Main).launch { sampleWorkouts(container); seeded = true }
        while (!seeded) settle(1)

        ActivityScenario.launch(MainActivity::class.java)
        load()
        System.getenv("SHOT_TAPS").orEmpty().split('\n').filter { it.isNotBlank() }.forEach(::tap)
        captureScreenRoboImage(File(out!!), RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    /** Lets coroutines, the database and animations finish: some real time, and as much on Android's and the test's clocks. */
    private fun settle(rounds: Int = 25) = repeat(rounds) {
        Thread.sleep(20)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        compose.mainClock.advanceTimeBy(100)
    }

    /** Settles, then waits for loading spinners to go, for up to about 10 seconds. */
    private fun load() {
        settle()
        val spinner = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        var tries = 0
        while (tries++ < 20 && compose.onAllNodes(spinner).fetchSemanticsNodes().isNotEmpty()) settle()
    }

    private fun tap(label: String) {
        val clickable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
        val named = hasText(label) or hasContentDescription(label)
        val exact = compose.onAllNodes(clickable and named)
        val nodes = if (exact.fetchSemanticsNodes().isNotEmpty()) exact
            else compose.onAllNodes(clickable and (hasText(label, substring = true) or hasContentDescription(label, substring = true)))
        if (nodes.fetchSemanticsNodes().isEmpty()) error("nothing to tap named \"$label\". On screen: ${labels()}")
        nodes[0].performSemanticsAction(SemanticsActions.OnClick)
        load()
    }

    private fun labels(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick) and !isRoot())
        .fetchSemanticsNodes().mapNotNull { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
                ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
        }

    private suspend fun sampleWorkouts(c: AppContainer) {
        val byName = c.db.exercises().all().associateBy { it.name }
        val plans = listOf(
            "Push" to listOf("Bench Press (Barbell)" to 60.0, "Incline Bench Press (Dumbbell)" to 22.5, "Push Up" to null),
            "Pull" to listOf("Deadlift (Barbell)" to 100.0, "Pull Up" to null, "Bicep Curl (Dumbbell)" to 12.5),
            "Legs" to listOf("Squat (Barbell)" to 80.0, "Leg Press" to 140.0, "Leg Extension (Machine)" to 45.0),
        )
        val day = 24 * 60 * 60_000L
        val now = System.currentTimeMillis()
        for (n in 11 downTo 0) {
            val (name, lifts) = plans[n % plans.size]
            val start = now - n * 2 * day - 3 * 60 * 60_000L
            var key = 1L
            val session = Session(name = name, startedAt = start, exercises = lifts.mapNotNull { (lift, kg) ->
                val e = byName[lift] ?: return@mapNotNull null
                SessionExercise(key = key++, exerciseId = e.id, sets = List(3) { i ->
                    SessionSet(key = key++, weightKg = kg?.plus((11 - n) * 1.25), reps = 10 - i, done = true)
                })
            })
            c.repo.finishWorkout(session, endedAt = start + (48 + n) * 60_000L)
        }
        for (n in 6 downTo 0) c.repo.saveMeasurement(MeasurementEntity(kind = MeasureKind.WEIGHT, takenAt = now - n * 7 * day, value = 78.0 - (6 - n) * 0.4))
    }
}
