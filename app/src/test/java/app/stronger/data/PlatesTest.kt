package app.stronger.data

import app.stronger.ui.formatSet
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Counting plates on a machine: the arithmetic, without a database. */
class PlatesLogicTest {
    private val press = ExerciseEntity(id = 1, name = "Chest Press", bodyPart = BodyPart.CHEST, equipment = Equipment.MACHINE, repMin = 8, repMax = 12, incrementKg = 2.5)
    private val blue = 7L

    private fun onBlue(plates: Double, reps: Int, workoutId: Long = 1, index: Int = 0, goal: Int? = null, goalPlates: Double? = null) =
        SetEntity(workoutId = workoutId, exerciseId = 1, exerciseIndex = 0, setIndex = index, plates = plates, machineId = blue, reps = reps, goal = goal, goalPlates = goalPlates)

    private fun block(n: Int, machine: Long? = blue) = SessionExercise(key = 1, exerciseId = 1, machineId = machine, sets = List(n) { SessionSet(key = it + 10L) })

    @Test fun oneRmAndRecordsAreInPlates() {
        assertEquals(7 * (1 + 10 / 30.0), onBlue(7.0, 10).oneRm, 1e-9)
        val bests = bestsOf(listOf(onBlue(6.0, 10)))
        assertEquals(6.0, bests.weight, 0.0)
        assertEquals(60.0, bests.volume, 0.0)
        val today = listOf(SessionSet(key = 1, plates = 7.0, reps = 10, done = true))
        assertEquals(Pr.WEIGHT or Pr.ONE_RM or Pr.VOLUME, computePrMasks(today, TrackingType.WEIGHT_REPS, bests).single().prMask)
        assertEquals("a first session on a machine has nothing to beat", 0, computePrMasks(today, TrackingType.WEIGHT_REPS, null).single().prMask)
    }

    @Test fun targetsGoUpAPlateAtATimeWhateverTheKgIncrement() {
        val top = listOf(onBlue(6.0, 12), onBlue(6.0, 12, index = 1))
        val next = targetFor(block(2), 0, top, press, WeightUnit.PLATES)!!
        assertEquals(7.0, next.plates!!, 0.0)
        assertNull(next.weightKg)
        assertEquals(8, next.reps)
        val climbing = targetFor(block(1), 0, listOf(onBlue(6.0, 9)), press, WeightUnit.PLATES)!!
        assertEquals(6.0, climbing.plates!!, 0.0)
        assertEquals(10, climbing.reps)
        val assisted = press.copy(equipment = Equipment.ASSISTED_BODYWEIGHT)
        assertEquals("less help, by a plate", 5.0, targetFor(block(1), 0, listOf(onBlue(6.0, 12)), assisted, WeightUnit.PLATES)!!.plates!!, 0.0)
    }

    @Test fun lastTimesPlatesFillABlankSet() {
        val hint = hintFor(block(1), 0, listOf(onBlue(6.0, 10)))!!
        val filled = SessionSet(key = 1).applyHint(hint)
        assertEquals(6.0, filled.plates!!, 0.0)
        assertNull(filled.weightKg)
        assertFalse(filled.isBlank)
    }

    @Test fun goalsCompareTheirPlates() {
        val plain = press.copy(repMin = null, repMax = null)
        assertTrue(readyToProgress(listOf(onBlue(7.0, 10, goal = 10, goalPlates = 7.0)), plain, WeightUnit.PLATES))
        assertFalse("the reps, but with a plate less", readyToProgress(listOf(onBlue(6.0, 10, goal = 10, goalPlates = 7.0)), plain, WeightUnit.PLATES))
        val started = Session(name = "w", exercises = listOf(block(1).copy(sets = listOf(SessionSet(key = 1, plates = 7.0, reps = 10)))))
        val set = started.withGoals { TrackingType.WEIGHT_REPS }.exercises.single().sets.single()
        assertEquals(7.0, set.goalPlates!!, 0.0)
        assertNull(set.goalKg)
    }

    @Test fun switchingMachinesIsNeitherGainNorPlateau() {
        val day = 86_400_000L
        val now = 100 * day
        val started = (1L..10L).associateWith { now - (11 - it) * 2 * day }
        // Four sessions going up in kg, then six on a machine with far smaller numbers, also going up.
        val sets = (1L..4L).map { SetEntity(workoutId = it, exerciseId = 1, exerciseIndex = 0, setIndex = 0, weightKg = 50.0 + it, reps = 10) } +
            (5L..10L).map { onBlue(it.toDouble(), 10, workoutId = it) }
        val tracking = mapOf(1L to TrackingType.WEIGHT_REPS)
        val onMachine = progressByExercise(sets, started, tracking, now, currentMachine = mapOf(1L to blue)).getValue(1)
        assertEquals(Trend.PROGRESSING, onMachine.trend)
        assertEquals(10 * (1 + 10 / 30.0), onMachine.best, 1e-9)
        assertEquals("back in kg, only the kg sets count", 54 * (1 + 10 / 30.0), progressByExercise(sets, started, tracking, now).getValue(1).best, 1e-9)
    }

    @Test fun theMonthsGainsAndVolumeOnlyCountPlatesWithAWeight() {
        val zone = ZoneId.of("UTC")
        fun at(month: Int, d: Int) = java.time.LocalDate.of(2026, month, d).atStartOfDay(zone).toInstant().toEpochMilli()
        val workouts = listOf(at(9, 10), at(10, 10)).mapIndexed { i, t -> WorkoutEntity(id = i + 1L, name = "w", startedAt = t, endedAt = t + 3_600_000) }
        val unknown = listOf(onBlue(6.0, 1, workoutId = 1), onBlue(8.0, 1, workoutId = 2))
        val tracking = mapOf(1L to TrackingType.WEIGHT_REPS)
        fun recap(sets: List<SetEntity>) = monthRecap(YearMonth.of(2026, 10), workouts, sets, tracking, emptyList(), zone)!!
        assertEquals(0.0, recap(unknown).volumeKg, 0.0)
        assertTrue(recap(unknown).gains.isEmpty())
        val known = unknown.map { it.copy(weightKg = it.plates!! * 5) }
        assertEquals(40.0, recap(known).volumeKg, 0.0)
        assertEquals(listOf(1L to 10.0), recap(known).gains)
    }

    @Test fun anAssistedSetInUnknownPlatesIsntJudged() {
        val s = onBlue(3.0, 8)
        assertEquals(0.0, sessionScore(listOf(s), TrackingType.WEIGHT_REPS, assisted = true, bodyKg = 80.0), 0.0)
        assertEquals(65 * (1 + 8 / 30.0), sessionScore(listOf(s.copy(weightKg = 15.0)), TrackingType.WEIGHT_REPS, assisted = true, bodyKg = 80.0), 1e-9)
    }

    @Test fun changingMachineMidWorkoutKeepsWhatWasDone() {
        val ex = SessionExercise(key = 1, exerciseId = 1, machineId = blue, sets = listOf(
            SessionSet(key = 2, plates = 6.0, reps = 10, done = true), SessionSet(key = 3, plates = 6.0, reps = 10),
        ))
        val s = Session(name = "w", exercises = listOf(ex, SessionExercise(key = 9, exerciseId = 2)))
        val (done, rest, other) = s.switchMachine(1, 8).exercises
        assertEquals(blue, done.machineId)
        assertEquals(listOf(6.0), done.sets.map { it.plates })
        assertEquals(8L, rest.machineId)
        assertEquals("the number belongs to the other machine; the reps stay", listOf<Pair<Double?, Int?>>(null to 10), rest.sets.map { it.plates to it.reps })
        assertEquals(9L, other.key)
        // Nothing ticked: the exercise itself moves.
        val fresh = s.copy(exercises = listOf(ex.copy(sets = ex.sets.drop(1)))).switchMachine(1, null).exercises.single()
        assertNull(fresh.machineId)
        assertNull(fresh.sets.single().load)
    }

    @Test fun relabellingAPastWorkoutKeepsTheNumbers() {
        val kg = SessionExercise(key = 1, exerciseId = 1, sets = listOf(SessionSet(key = 2, weightKg = 7.0, reps = 10, done = true)))
        val plates = kg.relabelledTo(blue, WeightUnit.KG)
        assertEquals(7.0, plates.sets.single().plates!!, 0.0)
        assertNull(plates.sets.single().weightKg)
        assertEquals(kg, plates.relabelledTo(null, WeightUnit.KG))
        val lbs = kg.copy(sets = listOf(kg.sets.single().copy(weightKg = 7 / WeightUnit.LB.perKg)))
        assertEquals("7 lbs on screen is 7 plates", 7.0, lbs.relabelledTo(blue, WeightUnit.LB).sets.single().plates!!, 0.0)
    }

    @Test fun typosAreCheckedInPlates() {
        val s = Session(name = "w", exercises = listOf(block(1).copy(sets = listOf(SessionSet(key = 1, plates = 70.0, reps = 10, done = true)))))
        val bests = HistoryMap(mapOf(1L to Bests(weight = 100.0)), mapOf((1L to blue) to Bests(weight = 7.0)))
        assertEquals(7.0, suspiciousSets(s, bests) { press }.single().best, 0.0)
        assertTrue("nothing to compare with in kg", suspiciousSets(s, mapOf(1L to Bests(weight = 100.0))) { press }.single().best == 0.0)
    }

    @Test fun setsReadInPlatesAndInKgOnceKnown() {
        val t = TrackingType.WEIGHT_REPS
        assertEquals("7 plates × 10", formatSet(onBlue(7.0, 10), t, WeightUnit.KG))
        assertEquals("1 plate × 10", formatSet(onBlue(1.0, 10), t, WeightUnit.KG))
        assertEquals("7.5 plates (37.5 kg) × 10", formatSet(onBlue(7.5, 10).copy(weightKg = 37.5), t, WeightUnit.KG))
        assertEquals("60 kg × 5", formatSet(SetEntity(workoutId = 1, exerciseId = 1, exerciseIndex = 0, setIndex = 0, weightKg = 60.0, reps = 5), t, WeightUnit.KG))
        assertEquals(listOf(WeightUnit.KG, WeightUnit.LB), WeightUnit.settable)
    }

    @Test fun rowsWithoutPlatesAreSentAsBefore() {
        val keys = SetEntity(workoutId = 1, exerciseId = 1, exerciseIndex = 0, setIndex = 0, weightKg = 60.0, reps = 5).cloudRow().keys
        assertFalse(keys.any { it in setOf("machine_id", "plates", "goal_plates") })
        assertFalse("current_machine_id" in press.cloudRow().keys)
        val row = onBlue(7.0, 10, goal = 10, goalPlates = 6.0).copy(id = 3).cloudRow()
        assertEquals(onBlue(7.0, 10, goal = 10, goalPlates = 6.0).copy(id = 3), setFromCloud(row))
        // The server hands every column back, empty ones included.
        val plain = SetEntity(id = 4, workoutId = 1, exerciseId = 1, exerciseIndex = 0, setIndex = 0, weightKg = 60.0)
        assertEquals(plain, setFromCloud(JsonObject(plain.cloudRow() + mapOf("machine_id" to JsonNull, "plates" to JsonNull, "goal_plates" to JsonNull))))
    }
}

/** Plates against a real database: history and records per machine, and what a plate's weight changes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlatesDbTest {
    private lateinit var env: DbTestEnv
    private var press = 0L
    private var blue = 0L
    private var red = 0L

    @Before fun setUp() = runBlocking {
        env = DbTestEnv()
        press = env.repo.insertExercise(ExerciseEntity(name = "Chest Press", bodyPart = BodyPart.CHEST, equipment = Equipment.MACHINE))
        blue = env.repo.addMachine("Blue machine")
        red = env.repo.addMachine("Red machine")
    }

    @After fun tearDown() = env.close()

    private suspend fun lift(day: Int, load: Double, reps: Int, machine: Long?, exercise: Long = press): List<SetEntity> {
        val at = TimeUnit.DAYS.toMillis(day.toLong())
        val set = SessionSet(key = 2, reps = reps, done = true).let { if (machine == null) it.copy(weightKg = load) else it.copy(plates = load) }
        val session = Session(name = "Push", startedAt = at, exercises = listOf(SessionExercise(key = 1, exerciseId = exercise, machineId = machine, sets = listOf(set))))
        return env.db.workouts().sets(env.repo.finishWorkout(session, endedAt = at + 3_600_000))
    }

    private suspend fun volume() = totalVolumeKg(env.repo.volumeByExercise.first()) { true }

    /** The example this design was picked from. */
    @Test fun theWorkedExample() = runBlocking {
        lift(1, 35.0, 10, null)
        val bestKg = lift(2, 40.0, 10, null).single()
        assertTrue(bestKg.prMask != 0)
        val volumeInKg = volume()

        assertEquals("the first time on a machine sets no record", 0, lift(3, 6.0, 10, blue).single().prMask)
        val seven = lift(4, 7.0, 10, blue).single()
        assertEquals(Pr.WEIGHT or Pr.ONE_RM or Pr.VOLUME, seven.prMask)
        assertNull(seven.weightKg)
        assertEquals("plates of unknown weight stay out of volume", volumeInKg, volume(), 0.0)

        env.repo.saveMachine(env.db.machines().get(blue)!!.copy(plateKg = 5.0))
        assertEquals(listOf(30.0, 35.0), env.db.workouts().allSets().filter { it.machineId == blue }.map { it.weightKg })
        assertEquals("both sets join in", volumeInKg + 650, volume(), 1e-9)
        assertEquals("records don't move", seven.prMask, env.db.workouts().allSets().single { it.id == seven.id }.prMask)
        env.repo.refreshRecords(listOf(press))
        assertEquals("worked out again, still the same", seven.prMask, env.db.workouts().allSets().single { it.id == seven.id }.prMask)
        assertEquals(bestKg, env.db.workouts().allSets().single { it.id == bestKg.id })

        val h = env.repo.history(listOf(press))
        assertEquals(40.0, h.bests.getValue(press).weight, 0.0)
        assertEquals(7.0, h.bests.on(press, blue)!!.weight, 0.0)
        assertNull(h.bests.on(press, red))

        env.repo.saveMachine(env.db.machines().get(blue)!!.copy(plateKg = null))
        assertEquals("and out again when it turns out wrong", volumeInKg, volume(), 0.0)
        assertEquals(40.0, env.db.workouts().allSets().single { it.id == bestKg.id }.weightKg!!, 0.0)
    }

    @Test fun twoMachinesNeverCompete() = runBlocking {
        lift(1, 10.0, 10, blue)
        lift(2, 3.0, 10, red)
        assertTrue("4 beats 3 on red, though blue did 10", lift(3, 4.0, 10, red).single().prMask != 0)
        assertEquals(listOf(4.0), env.repo.previousSets(listOf(press)).on(press, red)!!.map { it.plates })
        assertEquals(listOf(10.0), env.repo.previousSets(listOf(press)).on(press, blue)!!.map { it.plates })
    }

    @Test fun oneExerciseOnTwoMachinesInOneWorkout() = runBlocking {
        lift(1, 10.0, 10, blue)
        lift(2, 3.0, 10, red)
        fun on(key: Long, machine: Long, plates: Double) =
            SessionExercise(key = key, exerciseId = press, machineId = machine, sets = listOf(SessionSet(key = key + 1, plates = plates, reps = 10, done = true)))
        val at = TimeUnit.DAYS.toMillis(3)
        val id = env.repo.finishWorkout(Session(name = "Push", startedAt = at, exercises = listOf(on(1, blue, 9.0), on(5, red, 4.0))), at + 3_600_000)
        val (a, b) = env.db.workouts().sets(id)
        assertEquals("9 doesn't beat blue's 10", 0, a.prMask)
        assertTrue("4 beats red's 3", b.prMask != 0)
        env.repo.refreshRecords(listOf(press))
        assertEquals(listOf(a, b), env.db.workouts().sets(id))
    }

    @Test fun aMachineServesSeveralExercises() = runBlocking {
        val row = env.repo.insertExercise(ExerciseEntity(name = "Row", bodyPart = BodyPart.BACK, equipment = Equipment.CABLE))
        lift(1, 10.0, 10, blue)
        assertEquals("another exercise on it starts fresh", 0, lift(2, 12.0, 10, blue, exercise = row).single().prMask)
        env.repo.saveMachine(env.db.machines().get(blue)!!.copy(plateKg = 4.0))
        assertEquals(listOf(40.0, 48.0), env.db.workouts().allSets().map { it.weightKg })
    }

    @Test fun aRemovedMachineKeepsItsNameWhenItHasSets() = runBlocking {
        lift(1, 10.0, 10, blue)
        env.repo.setCurrentMachine(press, blue)
        env.repo.removeMachine(blue)
        env.repo.removeMachine(red)
        assertTrue(env.db.machines().get(blue)!!.isArchived)
        assertNull(env.db.machines().get(red))
        assertNull(env.repo.getExercise(press)!!.currentMachineId)
        assertEquals(listOf(10.0), env.db.workouts().allSets().map { it.plates })
    }

    @Test fun aRemovedMachineInUseIsKeptToo() = runBlocking {
        val live = Session(name = "Push", exercises = listOf(SessionExercise(exerciseId = press, machineId = blue)))
        env.repo.saveTemplate(null, Session(name = "Red day", exercises = listOf(SessionExercise(exerciseId = press, machineId = red, sets = listOf(SessionSet(plates = 3.0))))))
        env.repo.removeMachine(blue, live)
        env.repo.removeMachine(red, live)
        assertTrue(env.db.machines().get(blue)!!.isArchived)
        assertTrue(env.db.machines().get(red)!!.isArchived)
    }

    @Test fun aWorkoutStartsOnTheExercisesMachineAndSwitchesHistoryWithIt() = runBlocking {
        lift(1, 40.0, 10, null)
        lift(2, 6.0, 10, blue)
        env.repo.setCurrentMachine(press, blue)
        val active = ActiveWorkout(env.context, env.repo, env.scope)
        active.discard()
        val template = Session(name = "Push", startedAt = TimeUnit.DAYS.toMillis(5), exercises = listOf(SessionExercise(key = 1, exerciseId = press, sets = listOf(SessionSet(key = 2, weightKg = 40.0, reps = 10)))))
        active.start(template)
        suspend fun until(what: String, ok: () -> Boolean) { repeat(100) { if (ok()) return; delay(50) }; error("never: $what, was ${active.session.value}") }
        until("on blue") { active.session.value!!.exercises.single().machineId == blue }
        val ex = active.session.value!!.exercises.single()
        assertNull("the template's 40 kg aren't 40 plates", ex.sets.single().load)
        assertEquals(10, ex.sets.single().reps)
        assertEquals(listOf(6.0), active.previous.value.of(ex)!!.map { it.plates })

        active.toggleSet(1, 2)
        until("ticked") { active.session.value!!.exercises.single().sets.single().done }
        assertEquals("filled with last time's plates", 6.0, active.session.value!!.exercises.single().sets.single().plates!!, 0.0)

        active.setMachine(1, null)
        until("split") { active.session.value!!.exercises.size == 2 }
        val (done, inKg) = active.session.value!!.exercises
        assertEquals(blue, done.machineId)
        assertNull(inKg.machineId)
        assertEquals(listOf(40.0), active.previous.value.of(inKg)!!.map { it.weightKg })
        assertNull("and next time starts in kg", env.repo.getExercise(press)!!.currentMachineId)
        active.discard()
    }

    @Test fun templatesAndBackupsKeepPlates() = runBlocking {
        lift(1, 6.0, 10, blue)
        env.repo.setCurrentMachine(press, blue)
        env.repo.saveMachine(env.db.machines().get(blue)!!.copy(plateKg = 5.0))
        val w = env.db.workouts().all().single()
        val t = env.repo.template(env.repo.saveTemplate(null, env.repo.sessionFromWorkout(w.id)!!))!!
        val ex = env.repo.sessionFromTemplate(t).exercises.single()
        assertEquals(blue to 6.0, ex.machineId to ex.sets.single().plates)
        assertNull(ex.sets.single().weightKg)

        val before = env.db.workouts().allSets()
        val manager = BackupManager(env.repo)
        val json = manager.export()
        assertTrue("an older app has to see it can't hold this", "\"version\":$BACKUP_VERSION" in json)
        env.db.maintenance().run { clearSets(); clearWorkouts(); clearMachines() }
        manager.restore(json)
        assertEquals(before, env.db.workouts().allSets())
        assertEquals(5.0, env.db.machines().get(blue)!!.plateKg!!, 0.0)
        assertEquals(blue, env.repo.getExercise(press)!!.currentMachineId)
    }

    @Test fun editingAPastWorkoutKeepsItsPlates() = runBlocking {
        lift(1, 6.0, 10, blue)
        val second = lift(2, 7.0, 10, blue).single()
        val s = env.repo.sessionFromWorkout(second.workoutId)!!
        env.repo.updateWorkout(second.workoutId, s, s.startedAt + 3_600_000)
        assertEquals(second.copy(id = 0), env.db.workouts().sets(second.workoutId).single().copy(id = 0))
    }

    @Test fun aPlateWeightSetInTheCloudReachesThePhonesSets() = runBlocking {
        val set = lift(1, 6.0, 10, blue).single()
        val row = JsonObject(env.db.machines().get(blue)!!.cloudRow() + ("plate_kg" to JsonPrimitive(5)))
        val t = System.currentTimeMillis() + 60_000
        val changes = kotlinx.serialization.json.Json.parseToJsonElement("""{"machines": [{"id": $blue, "t": $t, "deleted": false, "row": $row}]}""") as JsonObject
        env.repo.afterCloudChanges(applyCloudChanges(env.db, changes))
        assertEquals(30.0, env.db.workouts().allSets().single { it.id == set.id }.weightKg!!, 0.0)
    }
}
