package app.stronger.ui

import app.stronger.data.Session
import app.stronger.data.SessionExercise
import app.stronger.data.addSection
import app.stronger.ui.workout.DropSpot
import app.stronger.ui.workout.ReorderState
import app.stronger.ui.workout.dropSpot
import app.stronger.ui.workout.nearestSlot
import app.stronger.ui.workout.sectionRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a dragged exercise lands, from the height of the finger over the names-only list. */
class DropSpotTest {
    private fun ex(id: Long, section: Long? = null, superset: Int? = null) =
        SessionExercise(key = id, exerciseId = id, sectionKey = section, supersetId = superset)

    // Rows: 1 | Header Back, 2, 3 | Header Biceps, 4 | Header Empty
    private val session = Session(name = "T").addSection("Back", 100).addSection("Biceps", 200).addSection("Empty", 300)
        .let { it.copy(exercises = listOf(ex(1), ex(2, 100), ex(3, 100), ex(4, 200))) }

    private fun drag(key: Long, s: Session = session, at: Float = 0f) =
        ReorderState(s.exercises.first { it.key == key }, sectionRows(s, showEmpty = true), at, slop = 5f)

    @Test fun startsWhereItIs() {
        val r = drag(3)
        assertEquals(3, r.startSlot)
        assertEquals(DropSpot(100, 1), dropSpot(r.rows, r.startSlot))
    }

    @Test fun slotsBelongToTheHeaderAbove() {
        // Without 2: 1 | Back, 3 | Biceps, 4 | Empty
        val rows = drag(2).rows
        val spots = (0..rows.size).map { dropSpot(rows, it) }
        assertEquals(
            listOf(DropSpot(null, 0), DropSpot(null, 1), DropSpot(100, 0), DropSpot(100, 1), DropSpot(200, 0), DropSpot(200, 1), DropSpot(300, 0)),
            spots,
        )
    }

    @Test fun neverLandsInsideAnotherSupersetButBesideIt() {
        val s = Session(name = "T", exercises = listOf(ex(1), ex(2, superset = 1), ex(3, superset = 1), ex(4, superset = 1), ex(5)))
        val out = drag(1, s)
        assertEquals(listOf(0, 0, 3, 3, 4), listOf(0f, 1.2f, 1.8f, 3f, 9f).map { nearestSlot(out.rows, out.dragged, it) })
        val own = drag(2, s)
        assertEquals("its own superset can be reordered", 2, nearestSlot(own.rows, own.dragged, 2f))
    }

    @Test fun aListThatFitsShowsWholeAndFollowsTheFinger() {
        val s = Session(name = "T", exercises = (1L..8L).map { ex(it) })
        // The last exercise, held near the top of the screen.
        val r = drag(8, s, at = 60f)
        r.fit(800f, minPitch = 40f, maxPitch = 50f)
        assertEquals("all eight on screen", 0f, r.top)
        assertFalse("a trembling finger moves nothing", r.drag(3f))
        assertEquals(r.startSlot, r.slot)
        assertTrue(r.drag(-20f))
        assertEquals(0, r.slot)
        r.drag(760f)
        assertEquals(7, r.slot)
    }

    @Test fun aLongListScrollsAtTheEdges() {
        val s = Session(name = "T", exercises = (1L..30L).map { ex(it) })
        val r = drag(15, s, at = 400f)
        r.fit(800f, minPitch = 40f, maxPitch = 50f)
        assertEquals("the held row starts under the finger", 400f, r.top + (r.startSlot + 0.5f) * r.pitch)
        assertFalse(r.scrollAtEdge(70f, 10f))
        r.drag(-390f)
        repeat(200) { r.scrollAtEdge(70f, 10f) }
        assertEquals(0f, r.top)
        assertEquals(0, r.slot)
        r.drag(780f)
        repeat(200) { r.scrollAtEdge(70f, 10f) }
        assertEquals(29, r.slot)
    }
}
