package app.stronger.data

import app.stronger.health.HealthSync
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthDailyTest {
    private val zone = ZoneId.of("Asia/Karachi")
    private fun at(day: Int, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun session(start: Long, end: Long) = HealthSessionEntity(
        hcId = "hc-$start", title = "Run", exerciseType = 56, typeLabel = "Run", startedAt = start, endedAt = end, source = "com.watch",
    )

    @Test fun sleepGoesToTheMorningYouWokeUp() {
        val nights = listOf(
            HealthSync.Companion.Night(at(9, 23), at(10, 7), 450),
            // A nap that afternoon counts too, but the night is the "main" sleep.
            HealthSync.Companion.Night(at(10, 14), at(10, 15), 50),
        )
        val days = HealthSync.dailySummaries(LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 10), zone, emptyMap(), emptyMap(), nights, emptyList())
        assertEquals(1, days.size)
        val d = days.single()
        assertEquals("2026-11-10", d.date)
        assertEquals(LocalDate.of(2026, 11, 10).toEpochDay(), d.id)
        assertEquals(500, d.sleepMinutes)
        assertEquals(at(9, 23), d.sleepStart)
        assertEquals(at(10, 7), d.sleepEnd)
    }

    @Test fun combinesSourcesAndSkipsEmptyDays() {
        val first = LocalDate.of(2026, 11, 1)
        val days = HealthSync.dailySummaries(
            first, first.plusDays(4), zone,
            steps = mapOf(first to 8000L, first.plusDays(2) to 0L),
            heart = mapOf(first to 58L, first.plusDays(3) to 61L),
            nights = emptyList(),
            sessions = listOf(session(at(1, 18), at(1, 18, 45)), session(at(1, 20), at(1, 20, 15))),
        )
        assertEquals(listOf("2026-11-01", "2026-11-04"), days.map { it.date })
        assertEquals(8000L, days[0].steps)
        assertEquals(58L, days[0].restingHeartRate)
        assertEquals(60, days[0].exerciseMinutes)
        assertNull(days[1].steps)
        assertEquals(61L, days[1].restingHeartRate)
    }

    @Test fun aRunTwoAppsRecordedCountsOnce() {
        val watch = session(at(1, 18), at(1, 18, 40))
        val phone = session(at(1, 18, 1), at(1, 18, 50)).copy(hcId = "p", source = "com.phone")
        val later = session(at(1, 20), at(1, 20, 15)).copy(source = "com.phone")
        assertEquals(listOf(watch, later), HealthSync.onePerTime(listOf(phone, later, watch), setOf("com.watch")))
        assertEquals("no preference: the longest", listOf(phone, later), HealthSync.onePerTime(listOf(phone, later, watch), emptySet()))
    }

    @Test fun historyHealthConnectNoLongerHasIsKept() {
        fun day(id: Long, steps: Long? = null, sleep: Int? = null) = HealthDayEntity(id = id, date = "d$id", steps = steps, sleepMinutes = sleep)
        val all = HealthSync.Companion.Readable(true, true, true, true, true, true, true, true, true)
        val old = listOf(day(1, 100, 400), day(2, 200, 420), day(9, 900, 450), day(10, 50))
        // Day 1 is gone from Health Connect, 2 has steps only, 9 and 10 are recent: what it says there goes.
        val kept = HealthSync.keepStored(listOf(day(2, 250), day(10, 60)), old, all, recent = 9)
        assertEquals(listOf(day(1, 100, 400), day(2, 250, 420), day(10, 60)), kept)

        val stored = listOf(session(100, 200), session(300, 400), session(900, 950))
        val again = session(310, 390).copy(hcId = "new id")
        assertEquals("the same run under a new id isn't kept twice", listOf(again, stored[0]), HealthSync.keepOlder(listOf(again), stored, recent = 800))
    }

    @Test fun healthRowsUseTheCloudColumnNames() {
        val row = HealthDayEntity(id = 20_000, date = "2024-10-04", steps = 1234).cloudRow()
        assertEquals(
            setOf(
                "id", "date", "steps", "resting_heart_rate", "sleep_minutes", "sleep_start", "sleep_end", "exercise_minutes",
                "heart_rate_min", "heart_rate_avg", "heart_rate_max", "spo2", "hrv_ms", "active_kcal", "distance_m",
                "sleep_deep_minutes", "sleep_light_minutes", "sleep_rem_minutes", "sleep_awake_minutes", "sleep_stages", "source",
            ),
            row.keys,
        )
        assertEquals(
            setOf("id", "hc_id", "title", "exercise_type", "type_label", "started_at", "ended_at", "source"),
            session(1, 2).cloudRow().keys,
        )
    }
}
