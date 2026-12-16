package app.stronger.ui

import app.stronger.data.Session
import app.stronger.data.SessionExercise
import app.stronger.data.addSection
import app.stronger.ui.workout.DropSpot
import app.stronger.ui.workout.dropSpot
import app.stronger.ui.workout.sectionRows
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a dragged exercise lands, from the row under the finger. */
class DropSpotTest {
    private fun ex(id: Long, section: Long? = null, superset: Int? = null) =
        SessionExercise(key = id, exerciseId = id, sectionKey = section, supersetId = superset)

    // Rows: 1 | Header Back, 2, 3 | Header Biceps, 4 | Header Empty (hint)
    private val session = Session(name = "T").addSection("Back", 100).addSection("Biceps", 200).addSection("Empty", 300)
        .let { it.copy(exercises = listOf(ex(1), ex(2, 100), ex(3, 100), ex(4, 200))) }
    private val rows = sectionRows(session, showEmpty = true)
    private fun at(key: Any) = rows.indexOfFirst { it.key == key }

    @Test fun movingDownLandsAfterTheTarget() {
        assertEquals(DropSpot(100, 1), dropSpot(rows, 2, at(3L), below = true))
    }

    @Test fun movingUpLandsBeforeTheTarget() {
        assertEquals(DropSpot(100, 0), dropSpot(rows, 3, at(2L), below = false))
    }

    @Test fun passingAHeaderDownJoinsTheNextSectionAtItsStart() {
        assertEquals(DropSpot(200, 0), dropSpot(rows, 3, at("section-200"), below = true))
    }

    @Test fun passingAHeaderUpJoinsTheEndOfTheSectionAbove() {
        assertEquals(DropSpot(100, 2), dropSpot(rows, 4, at("section-200"), below = false))
        assertEquals("above the first header: no section", DropSpot(null, 1), dropSpot(rows, 2, at("section-100"), below = false))
    }

    @Test fun anEmptySectionTakesIt() {
        assertEquals(DropSpot(300, 0), dropSpot(rows, 4, at("empty-300"), below = true))
    }

    @Test fun neverLandsInsideAnotherSupersetButBesideIt() {
        val s = session.copy(exercises = listOf(ex(1), ex(2, 100, 1), ex(3, 100, 1), ex(4, 200)))
        val r = sectionRows(s, showEmpty = true)
        assertEquals(DropSpot(100, 2), dropSpot(r, 1, r.indexOfFirst { it.key == 2L }, below = true))
        assertEquals(DropSpot(100, 0), dropSpot(r, 4, r.indexOfFirst { it.key == 3L }, below = false))
    }
}
