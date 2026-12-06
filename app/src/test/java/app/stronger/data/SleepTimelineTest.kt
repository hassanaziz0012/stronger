package app.stronger.data

import app.stronger.health.HealthSync
import app.stronger.ui.profile.hourTicks
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleepTimelineTest {
    private val zone = ZoneId.of("Asia/Karachi")
    private fun at(day: Int, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun roundTripsSortedAndDropsEmptyStretches() {
        val night = listOf(
            SleepSegment(SleepStage.DEEP, at(6, 0, 30), at(6, 1, 10)),
            SleepSegment(SleepStage.LIGHT, at(5, 23, 58), at(6, 0, 30)),
            SleepSegment(SleepStage.AWAKE, at(6, 2), at(6, 2)),
        )
        val text = SleepTimeline.encode(night)!!
        assertEquals("L${at(5, 23, 58) / 1000}+1920,D${at(6, 0, 30) / 1000}+2400", text)
        assertEquals(night.take(2).reversed(), SleepTimeline.decode(text))
        assertNull(SleepTimeline.encode(emptyList()))
    }

    @Test fun decodeSkipsWhatItCannotRead() {
        assertEquals(listOf(SleepSegment(SleepStage.REM, 60_000, 120_000)), SleepTimeline.decode("R60+60,X1+2,L5,D7+0,Afoo+3"))
        assertEquals(emptyList<SleepSegment>(), SleepTimeline.decode(null))
    }

    @Test fun mainNightLeavesOutAnAfternoonNap() {
        val night = SleepSegment(SleepStage.LIGHT, at(5, 23), at(6, 7))
        val nap = SleepSegment(SleepStage.LIGHT, at(6, 14), at(6, 15))
        val beforeWaking = SleepSegment(SleepStage.AWAKE, at(6, 7), at(6, 7, 20))
        assertEquals(listOf(night, beforeWaking), SleepTimeline.mainNight(listOf(night, beforeWaking, nap), at(5, 23), at(6, 7)))
    }

    @Test fun dailySummaryStoresEveryStageOfTheDaysNights() {
        val stages = listOf(
            SleepSegment(SleepStage.LIGHT, at(5, 23), at(6, 1)),
            SleepSegment(SleepStage.DEEP, at(6, 1), at(6, 2)),
            SleepSegment(SleepStage.REM, at(6, 2), at(6, 3)),
        )
        val nights = listOf(
            HealthSync.Companion.Night(at(5, 23), at(6, 3), 240, light = 120, deep = 60, rem = 60, stages = stages),
            HealthSync.Companion.Night(at(6, 14), at(6, 15), 60),
        )
        val day = HealthSync.dailySummaries(LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 6), zone, emptyMap(), emptyMap(), nights, emptyList()).single()
        assertEquals(stages, SleepTimeline.decode(day.sleepStages))
        val noStages = HealthSync.dailySummaries(LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 6), zone, emptyMap(), emptyMap(), nights.drop(1), emptyList()).single()
        assertNull(noStages.sleepStages)
    }

    @Test fun hourTicksSpaceOutOnLongNights() {
        assertEquals(listOf(1, 2, 3, 4, 5), hourTicks(at(6, 0, 10), at(6, 6), zone).map { ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone).hour })
        assertEquals(listOf(0, 2, 4, 6, 8), hourTicks(at(5, 23, 40), at(6, 9, 30), zone).map { ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), zone).hour })
    }
}
