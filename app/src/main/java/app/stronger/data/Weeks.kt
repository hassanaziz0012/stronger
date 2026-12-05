package app.stronger.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

val firstDayOfWeek: DayOfWeek get() = WeekFields.of(Locale.getDefault()).firstDayOfWeek
fun LocalDate.weekStart(): LocalDate = with(TemporalAdjusters.previousOrSame(firstDayOfWeek))

/** Consecutive weeks with at least one workout, counting back from this week (or last, if this one is still empty). */
fun weekStreak(workouts: List<WorkoutEntity>): Int {
    val zone = ZoneId.systemDefault()
    val weeks = workouts.map { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate().weekStart() }.toSet()
    var week = LocalDate.now().weekStart()
    if (week !in weeks) week = week.minusWeeks(1)
    var n = 0
    while (week in weeks) { n++; week = week.minusWeeks(1) }
    return n
}
