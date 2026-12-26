package app.stronger.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

val firstDayOfWeek: DayOfWeek get() = WeekFields.of(Locale.getDefault()).firstDayOfWeek
fun LocalDate.weekStart(firstDay: DayOfWeek = firstDayOfWeek): LocalDate = with(TemporalAdjusters.previousOrSame(firstDay))

/** Consecutive weeks with at least one workout, counting back from this week (or last, if this one is still empty). */
fun weekStreak(workouts: List<WorkoutEntity>): Int {
    val zone = ZoneId.systemDefault()
    return weekStreak(workouts.map { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }, LocalDate.now(), firstDayOfWeek)
}

/** Copied in cloud/web/src/stats.ts; cloud/test/shared-cases.json holds both to the same answers. */
fun weekStreak(days: List<LocalDate>, today: LocalDate, firstDay: DayOfWeek): Int {
    val weeks = days.map { it.weekStart(firstDay) }.toSet()
    var week = today.weekStart(firstDay)
    if (week !in weeks) week = week.minusWeeks(1)
    var n = 0
    while (week in weeks) { n++; week = week.minusWeeks(1) }
    return n
}
