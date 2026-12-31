package app.stronger.ui

import android.content.Context
import android.health.connect.HealthConnectManager
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.stronger.AppUi
import app.stronger.MainActivity
import app.stronger.StrongerApp
import app.stronger.data.HealthDayEntity
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

/** The order of the first cards on Profile, with and without figures from Health Connect. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class ProfileOrderTest : AppUi() {
    private val cards = listOf("All time", "Today and last night", "Body weight")

    /** The [cards] on screen, top to bottom. */
    private fun shown() = cards
        .mapNotNull { title -> compose.onAllNodes(hasText(title), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.let { title to it.boundsInRoot.top } }
        .sortedBy { it.second }.map { it.first }

    private fun openProfile(healthConnect: Boolean, vararg days: HealthDayEntity) {
        offline()
        compose.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<StrongerApp>()
        // Robolectric has no Health Connect: one that answers nothing makes the app see it as there. The days come from the database.
        shadowOf(app).setSystemService(Context.HEALTHCONNECT_SERVICE, Shadow.newInstanceOf(HealthConnectManager::class.java))
        val c = app.container.also { settle() }
        await {
            c.settings.update { it.copy(healthConnect = healthConnect) }
            c.db.health().upsertDays(days.toList())
        }
        ActivityScenario.launch(MainActivity::class.java)
        load()
        tap("Profile")
    }

    @Test fun todayAndLastNightComesSecond() {
        val today = LocalDate.now()
        openProfile(true, HealthDayEntity(id = today.toEpochDay(), date = today.toString(), steps = 6200, sleepMinutes = 430))
        assertEquals(cards, shown())
    }

    @Test fun bodyWeightComesSecondWithoutHealthData() {
        openProfile(true)
        assertEquals(cards - "Today and last night", shown())
    }
}
