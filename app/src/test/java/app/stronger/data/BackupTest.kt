package app.stronger.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.descriptors.elementNames
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupTest {
    private lateinit var env: DbTestEnv

    @Before fun setUp() { env = DbTestEnv() }
    @After fun tearDown() = env.close()

    private suspend fun seed() {
        val bench = env.repo.insertExercise(ExerciseEntity(name = "Bench Press", bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL, isCustom = true))
        val plank = env.repo.insertExercise(ExerciseEntity(name = "Plank", bodyPart = BodyPart.CORE, equipment = Equipment.DURATION, isCustom = true))
        val step = env.repo.addProgression(plank, "Knee plank")
        fun set(ex: Long, i: Int, kg: Double?, reps: Int?, seconds: Int? = null) =
            SetEntity(workoutId = 0, exerciseId = ex, exerciseIndex = 0, setIndex = i, weightKg = kg, reps = reps, seconds = seconds)
        env.db.workouts().insertWithSets(
            WorkoutEntity(name = "Push Day", startedAt = 1_000_000, endedAt = 4_000_000),
            listOf(set(bench, 0, 100.0, 5), set(bench, 1, 100.0, 4), set(plank, 0, null, null, 60).copy(progressionId = step)),
        )
        env.db.workouts().insertWithSets(WorkoutEntity(name = "Pull Day", startedAt = 9_000_000, endedAt = 9_500_000), listOf(set(bench, 0, 90.0, 8)))
        env.db.templates().insert(TemplateEntity(name = "Upper", exercisesJson = "[]", position = 2))
        env.db.measurements().insert(MeasurementEntity(kind = MeasureKind.entries.first(), takenAt = 123, value = 80.5))
        env.db.health().upsertDays(listOf(HealthDayEntity(id = 20_000, date = "2024-10-04", steps = 1234)))
        env.db.health().insertSessions(listOf(HealthSessionEntity(hcId = "a", title = "Run", exerciseType = 56, typeLabel = "Run", startedAt = 5, endedAt = 9, source = "x")))
        env.repo.settings.update { it.copy(unit = WeightUnit.LB, defaultRestSeconds = 77) }
    }

    @Test fun backupRoundTripsEverything() = runBlocking {
        seed()
        val before = BackupManager(env.repo).export()

        val m = env.db.maintenance()
        m.clearSets(); m.clearWorkouts(); m.clearTemplates(); m.clearProgressions(); m.clearExercises(); m.clearMeasurements(); m.clearHealthDays(); m.clearHealthSessions()
        env.repo.settings.update { AppSettings() }
        assertEquals(0, env.db.workouts().all().size)

        val restored = BackupManager(env.repo).restore(before)
        assertEquals(2, restored.workouts.size)
        assertEquals(2, env.db.workouts().all().size)
        assertEquals(4, env.db.workouts().allSets().size)
        assertEquals(2, env.db.exercises().all().size)
        assertEquals("Upper", env.db.templates().all().single().name)
        assertEquals(1234L, env.db.health().allDays().single().steps)
        assertEquals("a", env.db.health().allSessions().single().hcId)
        assertEquals(80.5, env.db.measurements().all().single().value, 0.0)
        val step = env.db.progressions().all().single()
        assertEquals("Knee plank", step.name)
        assertEquals(step.id, env.db.exercises().all().first { it.name == "Plank" }.currentProgressionId)
        assertEquals(step.id, env.db.workouts().allSets().single { it.seconds == 60 }.progressionId)
        val s = env.repo.settings.current()
        assertEquals(WeightUnit.LB, s.unit)
        assertEquals(77, s.defaultRestSeconds)
        // Exporting again gives the same data (ignoring the timestamp).
        val after = BackupManager(env.repo).export()
        fun strip(j: String) = AppJson.decodeFromString<Backup>(j).copy(exportedAt = 0)
        assertEquals(strip(before), strip(after))
    }

    @Test fun aBackupFromANewerVersionIsRefusedAndNothingIsTouched() = runBlocking {
        seed()
        val manager = BackupManager(env.repo)
        val newer = AppJson.encodeToString(AppJson.decodeFromString<Backup>(manager.export()).copy(version = BACKUP_VERSION + 1))
        try {
            manager.restore(newer)
            fail("restore should have refused a newer backup")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!, "newer" in e.message!!)
        }
        assertEquals(2, env.db.workouts().all().size)
        assertEquals(4, env.db.workouts().allSets().size)
    }

    @Test fun aBackupWithOrphanSetsIsRefusedBeforeAnythingIsCleared() = runBlocking {
        seed()
        val manager = BackupManager(env.repo)
        val good = AppJson.decodeFromString<Backup>(manager.export())
        val orphaned = AppJson.encodeToString(good.copy(workouts = good.workouts.drop(1)))
        try {
            manager.restore(orphaned)
            fail("restore should have refused sets without a workout")
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertEquals(2, env.db.workouts().all().size)
        assertEquals(4, env.db.workouts().allSets().size)
    }

    @Test fun anUnreadableBackupLeavesTheDataAlone() = runBlocking {
        seed()
        try {
            BackupManager(env.repo).restore("{\"version\":2,")
            fail("restore should have failed")
        } catch (e: Exception) {
            // expected
        }
        assertEquals(2, env.db.workouts().all().size)
    }

    @Test fun aBackupFromBeforeHealthHistoryLeavesWhatIsHere() = runBlocking {
        seed()
        val manager = BackupManager(env.repo)
        val old = AppJson.decodeFromString<Backup>(manager.export()).copy(version = 4, healthDays = null, healthSessions = null)
        manager.restore(AppJson.encodeToString(old))
        assertEquals(1, env.db.health().allDays().size)
        assertEquals(1, env.db.health().allSessions().size)
    }

    @Test fun backupAndCloudTableListsAgree() {
        val backupTables = Backup.serializer().descriptor.elementNames.toSet() - setOf("version", "exportedAt", "settings")
        assertEquals(
            "Backup fields vs CloudTables; a new table must go in both",
            CloudTables.toSet(), backupTables.map { it.replace(Regex("[A-Z]")) { c -> "_" + c.value.lowercase() } }.toSet(),
        )
    }
}
