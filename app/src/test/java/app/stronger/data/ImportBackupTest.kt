package app.stronger.data

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportBackupTest {
    private lateinit var env: DbTestEnv

    @Before fun setUp() { env = DbTestEnv() }
    @After fun tearDown() = env.close()

    private val csv = """
        Date,Workout Name,Duration,Exercise Name,Set Order,Weight,Reps,Distance,Seconds,Notes,Workout Notes,RPE
        2024-03-01 10:00:00,Push Day,1h 5m,Bench Press (Barbell),1,100,5,0,0,,Felt strong,8
        2024-03-01 10:00:00,Push Day,1h 5m,Bench Press (Barbell),2,100,4,0,0,Grindy,Felt strong,9.5
        2024-03-01 10:00:00,Push Day,1h 5m,Bench Press (Barbell),Rest Timer,0,0,0,90,,,
        2024-03-01 10:00:00,Push Day,1h 5m,Plank,1,0,0,0,60,,Felt strong,
        2024-03-03 18:30:00,Pull Day,45m,Pull Up,W,0,8,0,0,,,
    """.trimIndent()

    @Test fun importsWorkoutsSetsAndExercises() = runBlocking {
        val result = StrongCsvImporter(env.repo).import(csv, WeightUnit.KG)
        assertEquals(ImportResult(workouts = 2, sets = 4, newExercises = 3, skipped = 0), result)

        val workouts = env.db.workouts().all().sortedBy { it.startedAt }
        assertEquals(listOf("Push Day", "Pull Day"), workouts.map { it.name })
        assertEquals("Felt strong", workouts[0].notes)
        assertEquals(65 * 60 * 1000L, workouts[0].endedAt - workouts[0].startedAt)
        assertEquals(45 * 60 * 1000L, workouts[1].endedAt - workouts[1].startedAt)

        val names = env.repo.allExercises().associateBy { it.id }
        val sets = env.db.workouts().sets(workouts[0].id)
        val bench = sets.filter { names[it.exerciseId]!!.name == "Bench Press (Barbell)" }.sortedBy { it.setIndex }
        assertEquals(listOf(100.0, 100.0), bench.map { it.weightKg })
        assertEquals(listOf(5, 4), bench.map { it.reps })
        assertEquals(listOf(2, 1), bench.map { it.rir }) // RPE 8 leaves 2, RPE 9.5 rounds to 1
        assertEquals("Grindy", bench[0].exerciseNote)
        val plank = sets.single { names[it.exerciseId]!!.name == "Plank" }
        assertEquals(60, plank.seconds)
        val pull = env.db.workouts().sets(workouts[1].id).single()
        assertEquals(SetType.WARMUP, pull.type)
        assertTrue(names.values.all { it.isCustom })
    }

    @Test fun importingTheSameFileAgainSkipsEverything() = runBlocking {
        val importer = StrongCsvImporter(env.repo)
        importer.import(csv, WeightUnit.KG)
        val again = importer.import(csv, WeightUnit.KG)
        assertEquals(ImportResult(workouts = 0, sets = 0, newExercises = 0, skipped = 2), again)
        assertEquals(2, env.db.workouts().all().size)
        assertEquals(4, env.db.workouts().allSets().size)
    }

    @Test fun poundsAreConvertedToKilograms() = runBlocking {
        StrongCsvImporter(env.repo).import(
            "Date;Workout Name;Duration;Exercise Name;Set Order;Weight (lb);Reps\n2024-05-01 09:00:00;Legs;30m;Squat;1;225,5;3\n",
            WeightUnit.KG,
        )
        val set = env.db.workouts().allSets().single()
        assertEquals(225.5 / WeightUnit.LB.perKg, set.weightKg!!, 1e-6)
    }

    @Test fun backupRoundTripsEverything() = runBlocking {
        StrongCsvImporter(env.repo).import(csv, WeightUnit.KG)
        env.db.templates().insert(TemplateEntity(name = "Upper", exercisesJson = "[]", position = 2))
        env.db.measurements().insert(MeasurementEntity(kind = MeasureKind.entries.first(), takenAt = 123, value = 80.5))
        env.repo.settings.update { it.copy(unit = WeightUnit.LB, defaultRestSeconds = 77) }
        val before = BackupManager(env.repo).let { it.export() }

        // Wipe through a restore of an empty-ish backup, then restore the real one.
        val m = env.db.maintenance()
        m.clearSets(); m.clearWorkouts(); m.clearTemplates(); m.clearExercises(); m.clearMeasurements()
        env.repo.settings.update { AppSettings() }
        assertEquals(0, env.db.workouts().all().size)

        val restored = BackupManager(env.repo).restore(before)
        assertEquals(2, restored.workouts.size)
        assertEquals(2, env.db.workouts().all().size)
        assertEquals(4, env.db.workouts().allSets().size)
        assertEquals(3, env.db.exercises().all().size)
        assertEquals("Upper", env.db.templates().all().single().name)
        assertEquals(80.5, env.db.measurements().all().single().value, 0.0)
        val s = env.repo.settings.current()
        assertEquals(WeightUnit.LB, s.unit)
        assertEquals(77, s.defaultRestSeconds)
        // Exporting again gives the same data (ignoring the timestamp).
        val after = BackupManager(env.repo).export()
        fun strip(j: String) = AppJson.decodeFromString<Backup>(j).copy(exportedAt = 0)
        assertEquals(strip(before), strip(after))
        assertNotNull(env.db.workouts().all().firstOrNull())
    }
}
