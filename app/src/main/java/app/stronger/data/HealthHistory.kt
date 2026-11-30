package app.stronger.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * A daily Health Connect figure the health history can chart. [ongoing] ones keep growing through
 * the day, so today's partial value is left out of averages and charts. [higherIsBetter] is null
 * when neither direction is good in itself.
 */
enum class HealthMetric(
    val label: String,
    val value: (HealthDayEntity) -> Double?,
    val ongoing: Boolean,
    val higherIsBetter: Boolean?,
) {
    SLEEP("Sleep", { it.sleepMinutes?.toDouble() }, false, true),
    STEPS("Steps", { it.steps?.toDouble() }, true, true),
    RESTING_HR("Resting HR", { it.restingHeartRate?.toDouble() }, false, false),
    HRV("HRV", { it.hrvMs }, false, true),
    HEART_RATE("Heart rate", { it.heartRateAvg?.toDouble() }, true, null),
    SPO2("SpO₂", { it.spo2 }, false, null),
    ACTIVE_KCAL("Active kcal", { it.activeKcal }, true, true),
    DISTANCE("Distance", { it.distanceM }, true, true);

    /** The day's value, or null when it's missing or zero (no data). */
    fun of(day: HealthDayEntity): Double? = value(day)?.takeIf { it > 0 }
}

/** One chart point: a day, or the Monday of a week whose days are averaged. */
data class HealthPoint(val epochDay: Long, val value: Double)

/** Values of [metric] for days [from]..[to] (epoch days), per day or averaged per week. */
fun healthSeries(days: List<HealthDayEntity>, metric: HealthMetric, from: Long, to: Long, weekly: Boolean): List<HealthPoint> {
    val daily = days.filter { it.id in from..to }
        .mapNotNull { d -> metric.of(d)?.let { HealthPoint(d.id, it) } }
        .sortedBy { it.epochDay }
    if (!weekly) return daily
    return daily.groupBy { LocalDate.ofEpochDay(it.epochDay).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toEpochDay() }
        .map { (monday, pts) -> HealthPoint(monday, pts.map { it.value }.average()) }
        .sortedBy { it.epochDay }
}

/** The average over a period, the same-length period before it, and how many days had data. */
data class HealthSummary(val average: Double?, val previous: Double?, val daysWithData: Int)

/**
 * Averages [metric] over the [span] days ending [today] (or yesterday, for [HealthMetric.ongoing]
 * metrics, whose today isn't over), against the [span] days before that.
 */
fun healthSummary(days: List<HealthDayEntity>, metric: HealthMetric, today: Long, span: Int): HealthSummary {
    val end = if (metric.ongoing) today - 1 else today
    fun values(from: Long, to: Long) = days.filter { it.id in from..to }.mapNotNull(metric::of)
    val current = values(end - span + 1, end)
    val before = values(end - 2 * span + 1, end - span)
    return HealthSummary(current.takeIf { it.isNotEmpty() }?.average(), before.takeIf { it.isNotEmpty() }?.average(), current.size)
}
