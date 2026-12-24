package app.stronger.data

import app.stronger.health.HealthSync
import app.stronger.ui.exercises.byLetter
import app.stronger.ui.workout.minutesToSeconds
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IssuesFixTest {
    @Test fun aNightTwoAppsRecordedCountsOnce() {
        val z = ZoneId.of("UTC")
        val h = 3_600_000L
        val day = 20_000L * 24 * h
        fun night(from: Long, to: Long, app: String) = HealthSync.Companion.Night(day + from * h, day + to * h, ((to - from) * 60).toInt(), origin = app)
        val fit = night(-1, 7, "fit")
        val band = night(0, 7, "band")
        val nap = night(13, 14, "band")
        assertEquals("both preferred: the longest", listOf(fit, nap), HealthSync.preferNights(listOf(band, fit, nap), setOf("fit", "band"), z))
        assertEquals("no preference: the longest", listOf(fit, nap), HealthSync.preferNights(listOf(nap, band, fit), emptySet(), z))
        assertEquals("the preferred app's, though shorter", listOf(band, nap), HealthSync.preferNights(listOf(fit, band, nap), setOf("band"), z))
    }

    @Test fun onlyRecentReadingsHealthConnectLostAreDropped() {
        val day = 86_400_000L
        val now = 1_000 * day
        fun m(id: String?, daysAgo: Int, kind: MeasureKind = MeasureKind.WEIGHT) = MeasurementEntity(kind = kind, takenAt = now - daysAgo * day, value = 80.0, hcId = id)
        val stored = listOf(m("kept", 3), m("gone", 4), m("old", 200), m(null, 2), m("fat", 5, MeasureKind.BODY_FAT))
        assertEquals(listOf("gone"), HealthSync.staleReadings(stored, setOf("kept"), setOf(MeasureKind.WEIGHT), now))
    }

    @Test fun aTemplateWrittenWithoutKeysStillLoads() {
        val list = AppJson.decodeFromString<List<SessionExercise>>("""[{"exerciseId":1,"note":"","restSeconds":90,"sets":[{"reps":8,"weightKg":60},{"reps":8}]},{"exerciseId":2,"sets":[]}]""")
        assertEquals(listOf(1L, 2L), list.map { it.exerciseId })
        assertEquals("every key is its own", 4, (list.map { it.key } + list.flatMap { it.sets }.map { it.key }).toSet().size)
    }

    @Test fun aReplacedExerciseAimsForItsOwnLastTime() {
        val old = SessionExercise(key = 1, exerciseId = 1, sets = listOf(SessionSet(key = 2, weightKg = 100.0, reps = 10, goal = 10, goalKg = 100.0), SessionSet(key = 3, weightKg = 100.0, reps = 10, goal = 10, goalKg = 100.0)))
        val swapped = Session(name = "Push", exercises = listOf(old)).replaceExercise(1, 2)
        val kept = swapped.exercises.single().sets
        assertEquals("what you typed stays", listOf(100.0, 100.0), kept.map { it.weightKg })
        assertEquals(listOf(null, null), kept.map { it.goal })
        val last = listOf(SetEntity(workoutId = 1, exerciseId = 2, exerciseIndex = 0, setIndex = 0, weightKg = 40.0, reps = 12))
        val sets = swapped.withGoalsFromLastTime(setOf(1L), { TrackingType.WEIGHT_REPS }) { last }.exercises.single().sets
        assertEquals(12, sets[0].goal)
        assertEquals(40.0, sets[0].goalKg!!, 0.0)
        assertNull("no such set last time", sets[1].goal)
    }

    @Test fun oddFirstLettersShareOneHeader() {
        fun e(name: String) = ExerciseEntity(name = name, bodyPart = BodyPart.CHEST, equipment = Equipment.BARBELL)
        val groups = listOf(e("21s"), e("Bench"), e("Zercher"), e("\uD83D\uDCAA Flex"), e("bird dog")).byLetter()
        assertEquals(listOf('#', 'B', 'Z'), groups.keys.toList())
        assertEquals(2, groups.getValue('#').size)
    }

    @Test fun minutesAreComparedInWholeSeconds() {
        assertEquals(61, minutesToSeconds("1.01"))
        assertEquals("what 61 s reads back as", minutesToSeconds("1.02"), minutesToSeconds("1.01"))
        assertNull(minutesToSeconds(""))
    }

    @Test fun unitSwitchKeepsPlatesPerUnitAndSnapsBar() {
        val kg = AppSettings(plates = listOf(20.0, 10.0))
        val lb = kg.withUnit(WeightUnit.LB)
        assertEquals(WeightUnit.LB, lb.unit)
        assertEquals(45.0, lb.barWeightKg * WeightUnit.LB.perKg, 1e-6)
        assertEquals(DefaultLbPlates, lb.plates)
        val back = lb.copy(plates = listOf(45.0)).withUnit(WeightUnit.KG)
        assertEquals(20.0, back.barWeightKg, 1e-9)
        assertEquals(listOf(20.0, 10.0), back.plates)
        assertEquals(listOf(45.0), back.withUnit(WeightUnit.LB).plates)
    }

    @Test fun customBarIsNotSnapped() {
        val s = AppSettings(barWeightKg = 15.0).withUnit(WeightUnit.LB)
        assertEquals(15.0, s.barWeightKg, 1e-9)
    }

    @Test fun aCustomBarSurvivesAUnitRoundTrip() {
        val s = AppSettings(barWeightKg = 15.0, plates = listOf(20.0, 10.0))
        val back = s.withUnit(WeightUnit.LB).withUnit(WeightUnit.KG)
        assertEquals(15.0, back.barWeightKg, 1e-9)
        assertEquals(listOf(20.0, 10.0), back.plates)
        assertEquals(WeightUnit.KG, back.unit)
        // The standard bar goes 20 kg -> 45 lb -> 20 kg.
        assertEquals(20.0, AppSettings().withUnit(WeightUnit.LB).withUnit(WeightUnit.KG).barWeightKg, 1e-9)
    }

    @Test fun blankSetsAreDetected() {
        assertTrue(SessionSet(key = 1).isBlank)
        assertFalse(SessionSet(key = 1, reps = 5).isBlank)
        assertFalse(SessionSet(key = 1, seconds = 30).isBlank)
    }

    @Test fun missingSeedsMatchByNameIgnoringCase() {
        val seeds = SeedExercises.take(3)
        val have = setOf(seeds[0].name.uppercase().lowercase(), seeds[1].name.lowercase())
        assertEquals(listOf(seeds[2].name), missingSeeds(have, seeds).map { it.name })
        assertEquals(seeds.size, missingSeeds(emptySet(), seeds).size)
    }
}
