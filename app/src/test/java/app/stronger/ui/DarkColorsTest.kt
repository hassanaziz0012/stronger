package app.stronger.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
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
import app.stronger.phonePalettes
import app.stronger.ui.theme.phoneDarkScheme
import app.stronger.ui.theme.properlyDark
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Dark mode stays dark on phones whose dark palette has light containers (see [phonePalettes]).
 * With SHOT_DIR set, saves a picture of each state of the full-screen timer in each palette.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-night-420dpi")
class DarkColorsTest : AppUi() {
    private val c by lazy { ApplicationProvider.getApplicationContext<StrongerApp>().container }
    private val androids = phoneDarkScheme

    @After fun androidsColors() { phoneDarkScheme = androids }

    private fun ColorScheme.containers() = mapOf(
        "primary" to (primaryContainer to onPrimaryContainer), "secondary" to (secondaryContainer to onSecondaryContainer),
        "tertiary" to (tertiaryContainer to onTertiaryContainer), "error" to (errorContainer to onErrorContainer),
    )

    @Test fun coloursAreDarkAndReadableInAnyPalette() {
        phonePalettes.forEach { (name, palette) ->
            assertTrue("$name is one of the palettes this is about", palette.tertiaryContainer.luminance() > 0.3f)
            val fixed = palette.properlyDark()
            listOf(fixed.primary to fixed.onPrimary, fixed.secondary to fixed.onSecondary, fixed.tertiary to fixed.onTertiary).forEach { (accent, on) ->
                assertTrue("$name: an accent is nearly white", accent.luminance() < 0.7f)
                assertTrue("$name: text on an accent is hard to read", ColorUtils.calculateContrast(on.toArgb(), accent.toArgb()) >= 4.5)
            }
            fixed.containers().forEach { (role, pair) ->
                val (container, on) = pair
                assertTrue("$name: ${role}Container is too light", container.luminance() < 0.15f)
                val contrast = ColorUtils.calculateContrast(on.toArgb(), container.toArgb())
                assertTrue("$name: text on ${role}Container has a contrast of $contrast", contrast >= 4.5)
            }
        }
    }

    @Test fun coloursThatAreRightAlreadyStayAsTheyAre() {
        val purple = phonePalettes.getValue("purple")
        val fixed = purple.properlyDark()
        assertEquals(purple.primaryContainer, fixed.primaryContainer)
        assertEquals(purple.onPrimaryContainer, fixed.onPrimaryContainer)
        assertEquals(purple.secondaryContainer, fixed.secondaryContainer)
        assertEquals(purple.primary, fixed.primary)
        assertEquals(purple.onPrimary, fixed.onPrimary)
    }

    @Test fun timerIsDarkInTheDefaultStyle() = timerIsDark("purple")
    @Test fun timerIsDarkInTheVibrantStyle() = timerIsDark("vibrantCyan")
    @Test fun timerIsDarkInTheExpressiveStyle() = timerIsDark("expressiveGreen")

    @Test @Config(qualifiers = "w914dp-h411dp-night-420dpi")
    fun timerIsDarkOnItsSide() = timerIsDark("purple", "wide-")

    private fun timerIsDark(palette: String, prefix: String = "") {
        phoneDarkScheme = { phonePalettes.getValue(palette) }
        offline()
        compose.mainClock.autoAdvance = false
        settle()
        val id = runBlocking { c.repo.insertExercise(ExerciseEntity(name = "Front Lever", bodyPart = BodyPart.CORE, equipment = Equipment.DURATION)) }
        c.active.start(
            Session(name = "Core", exercises = listOf(SessionExercise(key = 1, exerciseId = id, sets = List(3) { SessionSet(key = it + 2L, seconds = 30, done = it == 0) }))),
        )
        val app = ActivityScenario.launch(MainActivity::class.java)
        load()
        tap("Core")
        timer(10)
        shot("$prefix$palette-card")
        tap("Full screen timer")
        val screens = listOf(
            "ready" to { timer(-3) },
            "running" to { timer(10) },
            "past-last-time" to { timer(20) },
            "paused" to { timer(28, paused = true) },
            "goal" to { timer(34) },
            "no-goal" to { timer(20, goal = null) },
        ).map { (state, set) ->
            set()
            shot("$prefix$palette-$state")
            lateinit var pixels: Bitmap
            app.onActivity { activity ->
                val view = activity.window.decorView
                pixels = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
            }
            state to pixels
        }
        screens.forEach { (state, pixels) -> assertDark("$palette, $state", pixels) }
    }

    /** The corners are background, and only the ring, the button and the text may be light. */
    private fun assertDark(what: String, b: Bitmap) {
        val light = { x: Int, y: Int -> Color(b.getPixel(x, y)).luminance() }
        for (x in listOf(4, b.width - 5)) for (y in listOf(4, b.height - 5)) {
            assertEquals("$what: drawn", 255, b.getPixel(x, y) ushr 24)
            assertTrue("$what: the background is ${light(x, y)} light", light(x, y) < 0.05f)
        }
        val samples = (0 until b.width step 7).flatMap { x -> (0 until b.height step 7).map { y -> light(x, y) } }
        val share = samples.count { it > 0.2f } / samples.size.toFloat()
        assertTrue("$what: ${(share * 100).toInt()}% of the screen is light", share < 0.25f)
    }

    private fun timer(elapsed: Int, goal: Int? = 30, paused: Boolean = false) {
        val now = System.currentTimeMillis()
        c.active.update {
            it.copy(setTimer = SetTimer(1, 3, now - elapsed * 1000L, targetSeconds = goal, milestoneSeconds = 15, graceSeconds = 3, pausedAt = now.takeIf { paused }))
        }
        settle()
    }

    private fun shot(name: String) = System.getenv("SHOT_DIR")?.let {
        captureScreenRoboImage(File(it, "$name.png"), RoborazziOptions(taskType = RoborazziTaskType.Record))
    }
}
