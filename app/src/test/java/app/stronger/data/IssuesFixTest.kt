package app.stronger.data

import app.stronger.health.HealthSync
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IssuesFixTest {
    @Test fun sleepAverageGroupsByWakeDayAndSkipsEmpty() {
        val z = ZoneId.of("UTC")
        val h = 3_600_000L
        val day = 20_000L * 24 * h
        val nights = listOf(
            HealthSync.Companion.Night(day - 2 * h, day + 6 * h, 420),
            HealthSync.Companion.Night(day + 13 * h, day + 14 * h, 60), // nap, same wake day
            HealthSync.Companion.Night(day + 22 * h, day + 30 * h, 480),
            HealthSync.Companion.Night(day + 40 * h, day + 41 * h, 0),
        )
        assertEquals((480 + 480) / 2, HealthSync.averageSleepMinutes(nights, z))
        assertNull(HealthSync.averageSleepMinutes(emptyList(), z))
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
