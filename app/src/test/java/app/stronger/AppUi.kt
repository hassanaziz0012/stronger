package app.stronger

import android.os.Looper
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.stronger.data.ReleaseSource
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.robolectric.Shadows.shadowOf

/** Drives the real app under Robolectric, with no phone: for [Screenshot] and tests that touch the screen. */
abstract class AppUi {
    @get:Rule val compose = createEmptyComposeRule()

    /** Lets coroutines, the database and animations finish: some real time, and as much on Android's and the test's clocks. */
    protected fun settle(rounds: Int = 25) = repeat(rounds) {
        Thread.sleep(20)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        compose.mainClock.advanceTimeBy(100)
    }

    /**
     * Ends the app's own work with the test, letting a setting that is being saved finish. There is one DataStore for all
     * the tests in a JVM, and it makes each change on the thread that asked for it. Robolectric empties the main thread's
     * queue between tests: with a change of the app's startup still in there, every later change would wait for ever.
     */
    @After fun letSettingsBeSaved() {
        val c = ApplicationProvider.getApplicationContext<StrongerApp>().container
        c.scope.cancel()
        await { c.settings.update { it } }
    }

    /** Runs [block] on the main thread and waits for it, with that thread still doing its other work (runBlocking would stop that, see above). */
    protected fun <T> await(block: suspend () -> T): T {
        val result = CoroutineScope(Dispatchers.Main).async { block() }
        val giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (!result.isCompleted) {
            check(System.nanoTime() < giveUp) { "still not done after a minute" }
            settle(1)
        }
        @OptIn(ExperimentalCoroutinesApi::class)
        return result.getCompleted()
    }

    /** Settles, then waits for loading spinners to go, for up to about 10 seconds. */
    protected fun load() {
        settle()
        val spinner = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
        var tries = 0
        while (tries++ < 20 && compose.onAllNodes(spinner).fetchSemanticsNodes().isNotEmpty()) settle()
    }

    protected fun tap(label: String) {
        val clickable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
        val named = hasText(label) or hasContentDescription(label)
        val exact = compose.onAllNodes(clickable and named)
        val nodes = if (exact.fetchSemanticsNodes().isNotEmpty()) exact
            else compose.onAllNodes(clickable and (hasText(label, substring = true) or hasContentDescription(label, substring = true)))
        if (nodes.fetchSemanticsNodes().isEmpty()) error("nothing to tap named \"$label\". On screen: ${labels()}")
        nodes[0].performSemanticsAction(SemanticsActions.OnClick)
        load()
    }

    /** Presses and holds the text [label], then moves the finger [dragDp] down (or up, if negative) and leaves it there. */
    protected fun hold(label: String, dragDp: Float) {
        val node = compose.onAllNodes(hasText(label))[0]
        node.performTouchInput { down(center) }
        settle(10)
        if (dragDp != 0f) repeat(10) { node.performTouchInput { moveBy(Offset(0f, dragDp / 10 * density)) }; settle(1) }
        settle(10)
    }

    private fun labels(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick) and !isRoot())
        .fetchSemanticsNodes().mapNotNull { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
                ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
        }

    protected fun release(label: String) {
        compose.onAllNodes(hasText(label))[0].performTouchInput { up() }
        settle()
    }

    /** Nothing here may reach the network. */
    protected fun offline() {
        for (p in listOf("http", "https")) { System.setProperty("$p.proxyHost", "127.0.0.1"); System.setProperty("$p.proxyPort", "9") }
    }

    /** As if the last check had found a newer version, so opening the app offers it. */
    protected fun saveNewerRelease(c: AppContainer) {
        val apk = "${ReleaseSource.DOWNLOAD_PREFIX}v99.0.0/stronger-99.0.0.apk"
        File(ApplicationProvider.getApplicationContext<StrongerApp>().filesDir, "releases.json").writeText(
            """[{"tag_name":"v99.0.0","published_at":"2026-12-24T09:00:00Z","body":"- Only names show while you reorder exercises\n- The app looks for updates once a day",
            "assets":[{"name":"stronger-99.0.0.apk","browser_download_url":"$apk"}]},{"tag_name":"v${c.updater.currentVersion}","body":"- Old news"}]""",
        )
    }
}
