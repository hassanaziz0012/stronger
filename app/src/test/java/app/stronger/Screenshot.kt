package app.stronger

import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.stronger.data.MeasureKind
import app.stronger.data.MeasurementEntity
import app.stronger.data.Session
import app.stronger.data.SessionExercise
import app.stronger.data.SessionSet
import app.stronger.ui.theme.phoneDarkScheme
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Opens the real app on made-up workouts, taps through it and saves a PNG, with no phone or emulator.
 * Not a real test: skipped unless SHOT_OUT is set. Use scripts/screenshot.sh.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class Screenshot : AppUi() {
    @Test fun save() {
        val out = System.getenv("SHOT_OUT")
        assumeTrue("only for scripts/screenshot.sh", !out.isNullOrEmpty())
        offline()
        if (System.getenv("SHOT_DARK") == "1") {
            RuntimeEnvironment.setQualifiers("+night")
            val palette = System.getenv("SHOT_PALETTE").orEmpty().ifEmpty { "purple" }
            phoneDarkScheme = { phonePalettes[palette] ?: error("no palette \"$palette\", only ${phonePalettes.keys}") }
        }
        compose.mainClock.autoAdvance = false

        val container = ApplicationProvider.getApplicationContext<StrongerApp>().container
        settle()
        var seeded = false
        CoroutineScope(Dispatchers.Main).launch { sampleWorkouts(container); seeded = true }
        while (!seeded) settle(1)
        if (System.getenv("SHOT_UPDATE") == "1") saveNewerRelease(container)

        ActivityScenario.launch(MainActivity::class.java)
        load()
        System.getenv("SHOT_TAPS").orEmpty().split('\n').filter { it.isNotBlank() }.forEach(::tap)
        System.getenv("SHOT_HOLD")?.takeIf { it.isNotEmpty() }?.let { hold(it, System.getenv("SHOT_DRAG")?.toFloatOrNull() ?: 0f) }
        captureScreenRoboImage(File(out!!), RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    private suspend fun sampleWorkouts(c: AppContainer) {
        val byName = c.db.exercises().all().associateBy { it.name }
        val plans = listOf(
            "Push" to listOf("Bench Press (Barbell)" to 60.0, "Incline Bench Press (Dumbbell)" to 22.5, "Push Up" to null),
            "Pull" to listOf("Deadlift (Barbell)" to 100.0, "Pull Up" to null, "Bicep Curl (Dumbbell)" to 12.5),
            "Legs" to listOf("Squat (Barbell)" to 80.0, "Leg Press" to 140.0, "Leg Extension (Machine)" to 45.0),
        )
        // One machine with nothing written on its plates: the first time in kg, then counted in plates.
        val unmarked = byName.getValue("Leg Extension (Machine)").id
        val machine = c.repo.addMachine("Black machine")
        val day = 24 * 60 * 60_000L
        val now = System.currentTimeMillis()
        for (n in 11 downTo 0) {
            val (name, lifts) = plans[n % plans.size]
            val start = now - n * 2 * day - 3 * 60 * 60_000L
            var key = 1L
            val session = Session(name = name, startedAt = start, exercises = lifts.mapNotNull { (lift, kg) ->
                val e = byName[lift] ?: return@mapNotNull null
                val onMachine = e.id == unmarked && n < 9
                SessionExercise(key = key++, exerciseId = e.id, machineId = machine.takeIf { onMachine }, sets = List(3) { i ->
                    if (onMachine) SessionSet(key = key++, plates = 8.0 - n / 3, reps = 10 - i, done = true)
                    else SessionSet(key = key++, weightKg = kg?.plus((11 - n) * 1.25), reps = 10 - i, done = true)
                })
            })
            c.repo.finishWorkout(session, endedAt = start + (48 + n) * 60_000L)
        }
        c.repo.setCurrentMachine(unmarked, machine)
        val long = listOf(
            "Bench Press (Barbell)", "Squat (Barbell)", "Deadlift (Barbell)", "Pull Up", "Incline Bench Press (Dumbbell)",
            "Leg Press", "Bicep Curl (Dumbbell)", "Leg Extension (Machine)", "Push Up",
        )
        var key = 1L
        c.repo.saveTemplate(null, Session(name = "Full Body", exercises = long.mapNotNull { byName[it] }.map { e ->
            SessionExercise(key = key++, exerciseId = e.id, sets = List(3) { SessionSet(key = key++, reps = 8) })
        }))
        for (n in 6 downTo 0) c.repo.saveMeasurement(MeasurementEntity(kind = MeasureKind.WEIGHT, takenAt = now - n * 7 * day, value = 78.0 - (6 - n) * 0.4))
    }
}
