package app.stronger.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthHistoryTest {
    // Monday, 2026-11-23.
    private val monday = LocalDate.of(2026, 11, 23).toEpochDay()
    private fun day(id: Long, steps: Long? = null, rhr: Long? = null) =
        HealthDayEntity(id = id, date = LocalDate.ofEpochDay(id).toString(), steps = steps, restingHeartRate = rhr)

    @Test fun dailySeriesSkipsMissingAndZeroDays() {
        val days = listOf(day(monday, steps = 5000), day(monday + 1, steps = 0), day(monday + 2), day(monday + 3, steps = 8000))
        val s = healthSeries(days, HealthMetric.STEPS, monday, monday + 6, weekly = false)
        assertEquals(listOf(HealthPoint(monday, 5000.0), HealthPoint(monday + 3, 8000.0)), s)
    }

    @Test fun weeklySeriesAveragesDaysWithDataFromMonday() {
        val days = listOf(
            day(monday - 1, steps = 1000), // Sunday: the week before
            day(monday, steps = 4000), day(monday + 6, steps = 6000), // Monday and Sunday of one week
        )
        val s = healthSeries(days, HealthMetric.STEPS, monday - 7, monday + 6, weekly = true)
        assertEquals(listOf(HealthPoint(monday - 7, 1000.0), HealthPoint(monday, 5000.0)), s)
    }

    @Test fun summaryLeavesOutTodayForOngoingMetrics() {
        val today = monday + 6
        val days = listOf(day(today, steps = 300, rhr = 50), day(today - 1, steps = 9000, rhr = 60), day(today - 7, steps = 7000, rhr = 70))
        val steps = healthSummary(days, HealthMetric.STEPS, today, span = 7)
        // Today's 300 is left out, so the 7 days end yesterday and reach back to today−7.
        assertEquals(8000.0, steps.average!!, 0.0)
        assertEquals(2, steps.daysWithData)
        assertNull(steps.previous)

        val rhr = healthSummary(days, HealthMetric.RESTING_HR, today, span = 7)
        assertEquals(55.0, rhr.average!!, 0.0)
        assertEquals(70.0, rhr.previous!!, 0.0)
    }
}
