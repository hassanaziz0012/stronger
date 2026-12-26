package app.stronger.data

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Template sections: the pure edits, and that sections survive saving, workouts, backups and cloud sync. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SectionsTest {
    private lateinit var env: DbTestEnv

    @Before fun setUp() { env = DbTestEnv(); File(env.context.filesDir, "cloud_manifest.json").delete() }
    @After fun tearDown() = env.close()

    private fun ex(id: Long, section: Long? = null, superset: Int? = null) =
        SessionExercise(key = Keys.next(), exerciseId = id, sectionKey = section, supersetId = superset, sets = listOf(SessionSet(Keys.next(), reps = 8)))

    /** Pull: Lat pulldown (1) and Row (2) in Back, Curl (3) in Biceps. */
    private fun pull(): Session {
        val s = Session(name = "Pull").addSection("Back", key = 100).addSection("Biceps", key = 200)
        return s.copy(exercises = listOf(ex(1, 100), ex(2, 100), ex(3, 200)))
    }

    private val Session.ids get() = exercises.map { it.exerciseId }
    private fun Session.sectionOf(id: Long) = exercises.first { it.exerciseId == id }.sectionKey

    @Test fun exercisesKeepSectionOrderWithUngroupedFirst() {
        val s = pull().copy(exercises = listOf(ex(3, 200), ex(9), ex(1, 100), ex(2, 100))).withSectionOrder()
        assertEquals(listOf(9L, 1L, 2L, 3L), s.ids)
    }

    @Test fun newExercisesJoinTheLastSectionOrTheOneChosen() {
        val s = pull().addExercises(listOf(4))
        assertEquals(200L, s.sectionOf(4))
        assertEquals(listOf(1L, 2L, 3L, 4L), s.ids)
        val t = pull().addExercises(listOf(5), sectionKey = 100)
        assertEquals(listOf(1L, 2L, 5L, 3L), t.ids)
        val none = Session(name = "Push").addExercises(listOf(1, 2))
        assertTrue(none.exercises.all { it.sectionKey == null })
    }

    @Test fun sectionsRenameReorderAndDelete() {
        val renamed = pull().renameSection(100, "  Lats ")
        assertEquals("Lats", renamed.sections.first().name)
        assertEquals("a blank name keeps the old one", "Back", pull().renameSection(100, " ").sections.first().name)

        val moved = pull().moveSection(200, -1)
        assertEquals(listOf(200L, 100L), moved.sections.map { it.key })
        assertEquals("the exercises move with their section", listOf(3L, 1L, 2L), moved.ids)

        val kept = pull().removeSection(100, withExercises = false)
        assertEquals(listOf(200L), kept.sections.map { it.key })
        assertEquals(listOf(1L, 2L, 3L), kept.ids)
        assertNull(kept.sectionOf(1))

        val gone = pull().removeSection(100, withExercises = true)
        assertEquals(listOf(3L), gone.ids)
    }

    @Test fun movingAnExerciseBetweenSections() {
        val s = pull()
        val curlKey = s.exercises.last().key
        val toBack = s.moveToSection(curlKey, 100)
        assertEquals(listOf(1L, 2L, 3L), toBack.ids)
        assertEquals(100L, toBack.sectionOf(3))
        val row = s.exercises[1].key
        val toBiceps = s.moveToSection(row, 200)
        assertEquals("it goes to the end of the section", listOf(1L, 3L, 2L), toBiceps.ids)
        val loose = s.moveToSection(curlKey, null)
        assertEquals("exercises without a section come first", listOf(3L, 1L, 2L), loose.ids)
        assertEquals("a missing section changes nothing", s, s.moveToSection(curlKey, 999))
    }

    @Test fun moveUpAndDownCrossSectionEdgesInPlace() {
        val s = pull()
        val curl = s.exercises.last().key
        val up = s.moveExercise(curl, -1)
        assertEquals("the first of Biceps moving up becomes the last of Back", listOf(1L, 2L, 3L), up.ids)
        assertEquals(100L, up.sectionOf(3))
        val down = s.moveExercise(s.exercises[1].key, 1)
        assertEquals(200L, down.sectionOf(2))
        assertEquals(listOf(1L, 2L, 3L), down.ids)
        val within = s.moveExercise(s.exercises[1].key, -1)
        assertEquals(listOf(2L, 1L, 3L), within.ids)
    }

    @Test fun draggingAnExerciseToAnyPlaceInAnySection() {
        val s = pull()
        val (a, b, c) = s.exercises.map { it.key }
        val first = s.moveExerciseTo(c, 100, 0)
        assertEquals(listOf(3L, 1L, 2L), first.ids)
        assertEquals(100L, first.sectionOf(3))
        val middle = s.moveExerciseTo(c, 100, 1)
        assertEquals(listOf(1L, 3L, 2L), middle.ids)
        val across = s.moveExerciseTo(a, 200, 1)
        assertEquals("Lat pulldown goes below the curl", listOf(2L, 3L, 1L), across.ids)
        assertEquals(200L, across.sectionOf(1))
        val out = s.moveExerciseTo(b, null, 0)
        assertEquals("out of every section it comes first", listOf(2L, 1L, 3L), out.ids)
        assertNull(out.sectionOf(2))
        assertEquals("same place, same session", s, s.moveExerciseTo(a, 100, 0))
    }

    @Test fun draggingOutOfASupersetLeavesIt() {
        val p = pull()
        val s = p.superset(p.exercises[0].key, p.exercises[1].key)
        val (a, b) = s.exercises.map { it.key }
        val within = s.moveExerciseTo(a, 100, 1)
        assertEquals(listOf(2L, 1L, 3L), within.ids)
        assertNotNull(within.exercises[0].supersetId)
        assertEquals("still together", within.exercises[0].supersetId, within.exercises[1].supersetId)
        assertTrue(s.moveExerciseTo(b, 200, 0).exercises.all { it.supersetId == null })
        val three = Session(name = "T").copy(exercises = listOf(ex(1, null, 1), ex(2, null, 1), ex(3, null, 1), ex(4)))
        val apart = three.moveExerciseTo(three.exercises[0].key, null, 3)
        assertEquals(listOf(2L, 3L, 4L, 1L), apart.ids)
        assertNull("the one left outside the others is let go", apart.exercises[3].supersetId)
        assertEquals(apart.exercises[0].supersetId, apart.exercises[1].supersetId)
    }

    @Test fun movingByMenuNeverLeavesASupersetWithAGap() {
        val s = Session(name = "T").copy(exercises = listOf(ex(1, null, 1), ex(2, null, 1), ex(3)))
        val (a, _, c) = s.exercises.map { it.key }
        val swapped = s.moveExercise(a, 1)
        assertEquals(listOf(2L, 1L, 3L), swapped.ids)
        assertNotNull("still next to each other", swapped.exercises[0].supersetId)
        val apart = swapped.moveExercise(a, 1)
        assertEquals(listOf(2L, 3L, 1L), apart.ids)
        assertTrue(apart.exercises.all { it.supersetId == null })
        assertEquals("over the whole superset, not into it", listOf(3L, 1L, 2L), s.moveExercise(c, -1).ids)
    }

    @Test fun supersetsStayWithinOneSection() {
        val s = pull()
        val (pulldown, row, curl) = s.exercises.map { it.key }
        val linked = s.superset(pulldown, curl)
        assertEquals("the curl joins Back to superset there", 100L, linked.sectionOf(3))
        assertEquals(listOf(1L, 3L, 2L), linked.ids)
        assertEquals(linked.exercises[0].supersetId, linked.exercises[1].supersetId)

        // Moving one member to another section takes the superset apart.
        val split = linked.moveToSection(curl, 200)
        assertTrue(split.exercises.all { it.supersetId == null })
        val alsoSplit = s.superset(pulldown, row).moveExercise(row, 1)
        assertTrue(alsoSplit.exercises.all { it.supersetId == null })
    }

    @Test fun templatesKeepSectionNamesAndEmptyOnesAreDropped() = runBlocking {
        val session = pull().addSection("Forearms", key = 300)
        val id = env.repo.saveTemplate(null, session)
        val t = env.db.templates().get(id)!!
        val saved = env.repo.templateExercises(t)
        assertEquals(listOf("Back", "Back", "Biceps"), saved.map { it.sectionName })

        val started = env.repo.sessionFromTemplate(t)
        assertEquals(listOf("Back", "Biceps"), started.sections.map { it.name })
        assertEquals(listOf(100L, 100L, 200L), started.exercises.map { it.sectionKey })
        assertTrue("a workout gets fresh exercise keys", started.exercises.none { e -> session.exercises.any { it.key == e.key } })

        // A rename shows in every exercise's saved name.
        env.repo.saveTemplate(id, started.renameSection(100, "Lats"))
        assertEquals(listOf("Lats", "Lats", "Biceps"), env.repo.templateExercises(env.db.templates().get(id)!!).map { it.sectionName })
    }

    @Test fun templatesWithoutSectionsAreUnchanged() = runBlocking {
        val json = """[{"key":1,"exerciseId":7,"sets":[{"key":2,"reps":5}]}]"""
        val id = env.db.templates().insert(TemplateEntity(name = "Old", exercisesJson = json))
        val s = env.repo.sessionFromTemplate(env.db.templates().get(id)!!)
        assertTrue(s.sections.isEmpty())
        assertEquals(listOf(7L), s.ids)
        env.repo.saveTemplate(id, s)
        assertTrue("no section fields get written", "section" !in env.db.templates().get(id)!!.exercisesJson)
    }

    @Test fun updatingATemplateFromAWorkoutKeepsItsSections() = runBlocking {
        val id = env.repo.saveTemplate(null, pull())
        // The workout as rebuilt from its sets: no sections, an extra exercise (4) after the curl, row dropped.
        val workout = Session(name = "Pull", exercises = listOf(ex(1), ex(3), ex(4)))
        env.repo.updateTemplateFromWorkout(id, workout)
        val saved = env.repo.templateExercises(env.db.templates().get(id)!!)
        assertEquals(listOf(1L, 3L, 4L), saved.map { it.exerciseId })
        assertEquals(listOf("Back", "Biceps", "Biceps"), saved.map { it.sectionName })

        val first = Session(name = "Pull", exercises = listOf(ex(5), ex(1)))
        val s = first.withSectionsFrom(env.repo.templateExercises(env.db.templates().get(id)!!))
        assertEquals("one the template lacks takes the next exercise's section at the start", listOf(5L, 1L), s.ids)
        assertTrue(s.exercises.all { it.sectionKey == s.sections.first().key })
    }

    @Test fun sectionsSurviveABackup() = runBlocking {
        val id = env.repo.saveTemplate(null, pull())
        val backup = BackupManager(env.repo).export()
        env.db.maintenance().clearTemplates()
        BackupManager(env.repo).restore(backup)
        val t = env.db.templates().all().single()
        assertEquals(id, t.id)
        assertEquals(listOf("Back", "Biceps"), env.repo.sessionFromTemplate(t).sections.map { it.name })
    }

    @Test fun sectionsRoundTripThroughTheCloud() = runBlocking {
        val id = env.repo.saveTemplate(null, pull())
        val row = env.db.templates().get(id)!!.cloudRow()
        assertEquals(env.db.templates().get(id)!!.exercisesJson, templateFromCloud(row).exercisesJson)

        // A cloud edit (say, Claude's) that adds a section arrives as template JSON.
        val edited = """[{"key":1,"exerciseId":1,"sectionKey":-5,"sectionName":"Shoulders","sets":[{"key":2,"reps":10}]}]"""
        val change = """{"templates": [{"id": -1, "t": 5000, "deleted": false, "row": {"id": -1, "name": "Delts", "notes": "",
            "exercises": ${Json.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(edited))},
            "created_at": 1, "last_used_at": null, "position": 0, "is_pool": 0, "pool_draw": null}}]}"""
        applyCloudChanges(env.db, Json.parseToJsonElement(change).jsonObject)
        val s = env.repo.sessionFromTemplate(env.db.templates().get(-1)!!)
        assertEquals(listOf(SessionSection(-5, "Shoulders")), s.sections)
    }

    @Test fun poolsIgnoreSections() {
        val pool = pull().copy(isPool = true)
        assertNull(pool.lastSectionKey)
        assertEquals(false, pool.canHaveSections)
    }
}
