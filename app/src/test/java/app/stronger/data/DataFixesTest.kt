package app.stronger.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Pure-logic fixes from the audit: no database. */
class DataLogicFixesTest {
    private val min = 60_000L

    @Test fun realEndSurvivesAClockThatJumpedBack() {
        val ticked = SessionSet(key = 1, weightKg = 50.0, reps = 5, done = true, doneAt = 5_000)
        val allDone = Session(name = "w", startedAt = 10_000, exercises = listOf(SessionExercise(key = 1, exerciseId = 1, sets = listOf(ticked))))
        // now < startedAt used to throw from coerceIn.
        assertEquals(10_000L, allDone.realEnd(now = 8_000) { 60 })
        val partly = allDone.copy(exercises = listOf(SessionExercise(key = 1, exerciseId = 1, sets = listOf(ticked, SessionSet(key = 2)))))
        assertEquals(65_000L, partly.realEnd(now = 8_000 + FORGOTTEN_AFTER_MS * 2) { 60 })
        assertEquals(10_000_000L, partly.copy(startedAt = 10_000_000).realEnd(now = 10_000_000 - 1) { 60 })
    }

    @Test fun smoothedTrendHasTheDocumentedHalfLife() {
        // A step from 80 to 90 at day 0, then daily weigh-ins of 90: half the gap closes in ~10 days.
        val points = listOf(0L to 80.0) + (1..10).map { it * DAY to 90.0 }
        val trend = smoothedTrend(points)
        assertEquals(85.0, trend.last().second, 0.2)
    }

    @Test fun usualStartAroundMidnightIsNotTheMiddleOfTheDay() {
        val now = 100 * DAY
        val base = now - 5 * DAY
        val starts = listOf(base + 23 * 60 * min + 50 * min, base + DAY + 10 * min, base + 2 * DAY + 23 * 60 * min + 55 * min)
        val minute = usualStartMinute(starts, ZoneOffset.UTC, now)!!
        assertTrue("$minute should be within 20 minutes of midnight", minute >= 23 * 60 + 40 || minute <= 20)
    }

    @Test fun circularMedianPicksTheMiddleOfAnOrdinaryCluster() {
        assertEquals(18 * 60 + 30, circularMedianMinute(listOf(18 * 60, 18 * 60 + 30, 19 * 60)))
        assertNull(circularMedianMinute(emptyList()))
    }

    @Test fun sessionVolumeFollowsTheSharedRule() {
        val bench = ExerciseEntity(id = 1, name = "Bench", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL)
        val plank = ExerciseEntity(id = 2, name = "Plank", bodyPart = BodyPart.CORE, equipment = Equipment.DURATION)
        val s = Session(name = "w", exercises = listOf(
            SessionExercise(key = 1, exerciseId = 1, sets = listOf(
                SessionSet(key = 1, weightKg = 100.0, reps = 5, done = true),
                SessionSet(key = 2, weightKg = 60.0, reps = 10, done = true, type = SetType.WARMUP),
                SessionSet(key = 3, weightKg = 100.0, reps = 5, done = false),
            )),
            SessionExercise(key = 2, exerciseId = 2, sets = listOf(SessionSet(key = 4, seconds = 60, done = true))),
        ))
        assertEquals(500.0, s.volumeKg { if (it == 1L) bench else plank }, 1e-9)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DataDbFixesTest {
    private lateinit var env: DbTestEnv
    private var bench = 0L
    private var squat = 0L

    @Before fun setUp() = runBlocking {
        env = DbTestEnv()
        bench = env.repo.insertExercise(ExerciseEntity(name = "Bench Press", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL))
        squat = env.repo.insertExercise(ExerciseEntity(name = "Squat", bodyPart = BodyPart.LEGS, equipment = Equipment.BARBELL))
    }

    @After fun tearDown() = env.close()

    private fun set(ex: Long, i: Int = 0, kg: Double? = 100.0, reps: Int? = 5, prMask: Int = 0) =
        SetEntity(workoutId = 0, exerciseId = ex, exerciseIndex = 0, setIndex = i, weightKg = kg, reps = reps, prMask = prMask)

    private suspend fun workout(start: Long, templateId: Long? = null, vararg sets: SetEntity) =
        env.db.workouts().insertWithSets(WorkoutEntity(name = "w", startedAt = start, endedAt = start + 1000, templateId = templateId), sets.toList())

    @Test fun changingEquipmentRefreshesTrophies() = runBlocking {
        val id = workout(1_000, null, set(bench, prMask = Pr.WEIGHT))
        env.repo.updateExercise(env.repo.getExercise(bench)!!.copy(equipment = Equipment.DURATION))
        assertEquals(0, env.db.workouts().sets(id).single().prMask)
    }

    @Test fun lastDoneFromReportsTheLatestPerExerciseOfThatTemplateOnly() = runBlocking {
        workout(1_000, 7, set(bench), set(squat, 1))
        workout(5_000, 7, set(bench))
        workout(9_000, 8, set(squat))
        assertEquals(mapOf(bench to 5_000L, squat to 1_000L), env.repo.lastDoneFrom(7))
        assertTrue(env.repo.lastDoneFrom(99).isEmpty())
    }

    @Test fun historyGivesPreviousAndBestsFromOneLoad() = runBlocking {
        workout(1_000, null, set(bench, 0, 100.0, 5))
        workout(2_000, null, set(bench, 0, 80.0, 8))
        val h = env.repo.history(listOf(bench, squat), before = 3_000)
        assertEquals(listOf(80.0), h.previous.getValue(bench).map { it.weightKg })
        assertEquals(100.0, h.bests.getValue(bench).weight, 0.0)
        assertFalse(squat in h.previous)
        assertEquals(h.previous, env.repo.previousSets(listOf(bench), before = 3_000).filterKeys { it == bench })
        assertTrue(env.repo.history(listOf(bench), before = 1_000).bests.isEmpty())
    }

    @Test fun mergeIntoPoolLeavesAnUnreadablePoolAlone() = runBlocking {
        val id = env.db.templates().insert(TemplateEntity(name = "Pool", exercisesJson = "not json", isPool = true))
        val done = Session(name = "w", exercises = listOf(SessionExercise(key = 1, exerciseId = bench, sets = listOf(SessionSet(key = 2, weightKg = 60.0, reps = 5, done = true)))))
        env.repo.mergeIntoPool(id, done)
        assertEquals("not json", env.db.templates().get(id)!!.exercisesJson)
    }

    @Test fun mergeIntoPoolStillMergesAReadablePool() = runBlocking {
        val id = env.repo.saveTemplate(null, Session(name = "Pool", exercises = listOf(SessionExercise(key = 1, exerciseId = squat, sets = listOf(SessionSet(key = 2, weightKg = 100.0, reps = 5))))), pool = true to 3)
        val done = Session(name = "w", exercises = listOf(SessionExercise(key = 1, exerciseId = bench, sets = listOf(SessionSet(key = 2, weightKg = 60.0, reps = 5, done = true)))))
        env.repo.mergeIntoPool(id, done)
        assertEquals(setOf(squat, bench), env.repo.templateExercises(env.db.templates().get(id)!!).map { it.exerciseId }.toSet())
    }

    @Test fun editingTimesClearsStaleHeartRateAndKeepsTheSets() = runBlocking {
        val id = workout(1_000_000, null, set(bench))
        env.db.workouts().setHeartRate(id, 60, 120, 170)
        val session = env.repo.sessionFromWorkout(id)!!
        env.repo.updateWorkout(id, session, endedAt = 1_000_000 + 1000) // unchanged times keep the figures
        assertEquals(120L, env.db.workouts().get(id)!!.heartRateAvg)
        env.repo.updateWorkout(id, session.copy(startedAt = 900_000), endedAt = 1_001_000)
        val w = env.db.workouts().get(id)!!
        assertEquals(900_000L, w.startedAt)
        assertNull(w.heartRateAvg)
        assertEquals(1, env.db.workouts().sets(id).size)
    }

    @Test fun editingAWorkoutKeepsItsSetIds() = runBlocking {
        val id = workout(1_000, null, set(bench, 0), set(bench, 1, 90.0), set(bench, 2, 80.0))
        val (a, b, c) = env.db.workouts().sets(id)
        env.db.sync().setStamps(listOf(SyncStampEntity("sets", a.id, 1)))
        val session = env.repo.sessionFromWorkout(id)!!
        val ex = session.exercises.single()
        // The second set goes, the third gets heavier and a new one follows.
        val edited = session.copy(name = "Renamed", exercises = listOf(ex.copy(sets = listOf(ex.sets[0], ex.sets[2].copy(weightKg = 85.0), SessionSet(reps = 3, weightKg = 70.0, done = true)))))
        env.repo.updateWorkout(id, edited, 2_000)
        val after = env.db.workouts().sets(id)
        assertEquals(listOf(a.id, c.id), after.take(2).map { it.id })
        assertEquals(listOf(100.0, 85.0, 70.0), after.map { it.weightKg })
        assertTrue(after[2].id !in listOf(a.id, b.id, c.id))
        assertEquals("an untouched set isn't written", 1L, env.db.sync().stamps("sets", listOf(a.id)).single().changedAt)
    }

    @Test fun oldStampsOfDeletedRowsAreForgotten() = runBlocking {
        val id = workout(1_000, null, set(bench))
        val kept = env.db.workouts().sets(id).single().id
        env.db.sync().setStamps(listOf(SyncStampEntity("sets", kept, 5), SyncStampEntity("sets", 998, 5), SyncStampEntity("sets", 999, 50), SyncStampEntity("workouts", kept + 500, 5)))
        StampTriggers.prune(env.db, before = 10)
        assertEquals(setOf(kept, 999L), env.db.sync().stamps("sets", listOf(kept, 998, 999)).map { it.rowId }.toSet())
        assertTrue(env.db.sync().stamps("workouts", listOf(kept + 500)).isEmpty())
    }

    @Test fun anAddedExerciseGetsAsManySetsAsLastTime() = runBlocking {
        workout(1_000, null, set(bench, 0), set(bench, 1), set(bench, 2))
        val active = ActiveWorkout(env.context, env.repo, env.scope)
        active.start(Session(name = "a", startedAt = 50_000))
        active.addExercises(listOf(bench, squat))
        repeat(50) { if (active.session.value!!.exercises.isEmpty()) delay(50) }
        assertEquals(listOf(3, 1), active.session.value!!.exercises.map { it.sets.size })
    }

    @Test fun anExerciseDrawnFromThePoolGetsGoals() = runBlocking {
        fun pooled(id: Long) = SessionExercise(exerciseId = id, sets = listOf(SessionSet(weightKg = 60.0, reps = 8)))
        val active = ActiveWorkout(env.context, env.repo, env.scope)
        val pool = PoolState(listOf(pooled(bench), pooled(squat)), emptyMap(), emptyMap(), 1)
        active.start(Session(name = "a", startedAt = 50_000, exercises = listOf(pooled(bench)), pool = pool))
        active.update { it.drawAnother() }
        fun goal() = active.session.value!!.exercises.last().sets.single().goal
        repeat(50) { if (goal() == null) delay(50) }
        assertEquals(8, goal())
    }

    @Test fun replaceFromToleratesDuplicateHealthConnectIds() = runBlocking {
        fun s(title: String) = HealthSessionEntity(hcId = "a", title = title, exerciseType = 1, typeLabel = "Run", startedAt = 5_000, endedAt = 6_000, source = "x")
        val day = HealthDayEntity(id = 100, date = "2026-01-01", steps = 5)
        val changed = env.db.health().replaceFrom(100, 100, listOf(day, day), 0, listOf(s("one"), s("two")))
        assertEquals(2, changed)
        assertEquals(1, env.db.health().allSessions().size)
        assertEquals(1, env.db.health().allDays().size)
        // Same data again: nothing to do.
        assertEquals(0, env.db.health().replaceFrom(100, 100, listOf(day), 0, listOf(s("one"))))
    }

    @Test fun anAbandonedWorkoutsHistoryNeverReachesTheNextOne() = runBlocking {
        workout(1_000, null, set(bench))
        val active = ActiveWorkout(env.context, env.repo, env.scope)
        val exercise = SessionExercise(key = 1, exerciseId = bench, sets = listOf(SessionSet(key = 2)))
        active.start(Session(name = "a", startedAt = 50_000, exercises = listOf(exercise)))
        active.discard()
        delay(500)
        assertTrue(active.previous.value.isEmpty())
        assertTrue(active.bests.value.isEmpty())
        active.start(Session(name = "b", startedAt = 60_000, exercises = listOf(exercise)))
        repeat(50) { if (active.previous.value.isEmpty()) delay(50) }
        assertNotNull(active.previous.value[bench])
        assertEquals(100.0, active.bests.value.getValue(bench).weight, 0.0)
    }

    @Test fun tickingAndUntickingASet() = runBlocking {
        val active = ActiveWorkout(env.context, env.repo, env.scope)
        val ex = SessionExercise(key = 1, exerciseId = bench, sets = listOf(SessionSet(key = 2, weightKg = 60.0, reps = 5)))
        active.start(Session(name = "a", exercises = listOf(ex)))
        active.toggleSet(1, 2)
        val ticked = active.session.value!!.exercises.single().sets.single()
        assertTrue(ticked.done)
        assertNotNull(ticked.doneAt)
        active.toggleSet(1, 2)
        val unticked = active.session.value!!.exercises.single().sets.single()
        assertFalse(unticked.done)
        assertNull(unticked.doneAt)
        // Nothing typed and no history: ticking does nothing.
        active.update { it.copy(exercises = listOf(SessionExercise(key = 3, exerciseId = squat, sets = listOf(SessionSet(key = 4))))) }
        active.toggleSet(3, 4)
        assertFalse(active.session.value!!.exercises.single().sets.single().done)
    }
}
