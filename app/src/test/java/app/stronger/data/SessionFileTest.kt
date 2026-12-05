package app.stronger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private val session = Session(name = "Push", startedAt = 123, exercises = listOf(SessionExercise(key = 1, exerciseId = 7, sets = listOf(SessionSet(key = 2, weightKg = 60.0, reps = 8)))))

    @Test fun savesAndLoadsWithoutLeavingTheTempFile() {
        val file = File(tmp.root, "active_session.json")
        SessionFile(file).save(session)
        assertEquals(session, SessionFile(file).load())
        assertFalse(File(tmp.root, "active_session.json.tmp").exists())
    }

    @Test fun nullDeletesTheFile() {
        val file = File(tmp.root, "active_session.json")
        SessionFile(file).save(session)
        SessionFile(file).save(null)
        assertFalse(file.exists())
        assertNull(SessionFile(file).load())
    }

    @Test fun aBrokenFileIsKeptAsideNotDropped() {
        val file = File(tmp.root, "active_session.json").apply { writeText("{\"name\":\"Pu") }
        assertNull(SessionFile(file).load())
        assertFalse(file.exists())
        assertTrue(bad().single().readText().startsWith("{\"name\""))
    }

    private fun bad() = tmp.root.listFiles { f -> f.name.startsWith("active_session.bad") }!!.toList()

    @Test fun eachBrokenFileIsKeptAndOnlyTheNewestFewSurvive() {
        val file = File(tmp.root, "active_session.json")
        repeat(8) { i ->
            file.writeText("{\"broken\":$i")
            assertNull(SessionFile(file).load())
            Thread.sleep(2)
        }
        assertEquals(5, bad().size)
        assertTrue(bad().any { it.readText().endsWith("7") })
    }

    @Test fun saveReportsFailure() {
        assertTrue(SessionFile(File(tmp.root, "active_session.json")).save(session))
        assertFalse(SessionFile(File(tmp.root, "missing/dir/active_session.json")).save(session))
    }

    @Test fun aLeftoverTempFileDoesNotReplaceTheLastGoodCopy() {
        val file = File(tmp.root, "active_session.json")
        SessionFile(file).save(session)
        File(tmp.root, "active_session.json.tmp").writeText("{\"name\":\"half")
        assertEquals(session, SessionFile(file).load())
    }
}
