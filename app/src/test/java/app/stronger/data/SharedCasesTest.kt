package app.stronger.data

import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** The sums the website repeats: cloud/test/shared-cases.test.ts runs its own code on these same cases. */
class SharedCasesTest {
    @Serializable private data class Cases(val oneRm: List<OneRm>, val smoothedTrend: List<Trend>, val weekStreak: List<Streak>, val repRecords: List<Records>)
    @Serializable private data class OneRm(val name: String, val load: Double?, val reps: Int?, val pauses: List<Int>, val expected: Double)
    @Serializable private data class Point(val t: Long, val value: Double)
    @Serializable private data class Trend(val name: String, val points: List<Point>, val expected: List<Double>)
    @Serializable private data class Streak(val name: String, val firstDayOfWeek: Int, val today: String, val workouts: List<String>, val expected: Int)
    @Serializable private data class Lift(val type: SetType, val load: Double?, val reps: Int?, val pauses: List<Int>)
    @Serializable private data class Records(val name: String, val assisted: Boolean, val sets: List<Lift>, val expected: Map<Int, Double>)

    // Unit tests run in app/.
    private val cases = Json { ignoreUnknownKeys = true }.decodeFromString<Cases>(File("../cloud/test/shared-cases.json").readText())

    private fun set(load: Double?, reps: Int?, pauses: List<Int>, type: SetType = SetType.NORMAL) =
        SetEntity(workoutId = 1, exerciseId = 1, exerciseIndex = 0, setIndex = 0, type = type, weightKg = load, reps = reps, pauseReps = pauses)

    @Test fun oneRepMax() = cases.oneRm.forEach { assertEquals(it.name, it.expected, set(it.load, it.reps, it.pauses).oneRm, 0.01) }

    @Test fun trend() = cases.smoothedTrend.forEach { c ->
        smoothedTrend(c.points.map { it.t to it.value }).map { it.second }.zip(c.expected).forEach { (got, want) -> assertEquals(c.name, want, got, 0.01) }
    }

    @Test fun streak() = cases.weekStreak.forEach {
        assertEquals(it.name, it.expected, weekStreak(it.workouts.map(LocalDate::parse), LocalDate.parse(it.today), DayOfWeek.of(it.firstDayOfWeek)))
    }

    @Test fun records() = cases.repRecords.forEach { c ->
        val sets = c.sets.filter { it.type != SetType.WARMUP }.map { set(it.load, it.reps, it.pauses, it.type) }
        assertEquals(c.name, c.expected, repRecords(sets, c.assisted) { it }.mapValues { it.value.load!! })
    }
}
