package app.stronger.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs
import kotlin.math.exp

/**
 * Pure analysis of training history: plateaus, deloads, body-weight trends, timing, the next
 * workout, weekly-goal nudges and monthly recaps.
 */

internal const val DAY = 86_400_000L

enum class Trend { PROGRESSING, STALLED, REGRESSING }

/**
 * Where an exercise stands. [sessionsSinceBest] counts sessions after the most recent new best
 * within the recent window.
 */
data class ProgressStatus(val trend: Trend, val sessionsSinceBest: Int, val best: Double, val bestAt: Long)

/**
 * How well a session went: best est. 1RM, or most reps or seconds when there's no weight. Reps in
 * reserve count as reps, so the same weight feeling harder shows up as a drop before it shows in
 * the numbers. [assisted] lifts go by the load moved (see [movedKg]), so they need [bodyKg]; without
 * it they score 0 and aren't judged. Sets on a machine score in plates, so [sets] must all be from
 * the same machine, or all in kg.
 */
fun sessionScore(sets: List<SetEntity>, tracking: TrackingType, assisted: Boolean = false, bodyKg: Double? = null): Double {
    val working = sets.filter { it.type != SetType.WARMUP }
    return when (tracking) {
        TrackingType.WEIGHT_REPS -> working.maxOfOrNull { s ->
            (if (assisted) s.movedKg(true, bodyKg) else s.load ?: 0.0)?.let { effortOneRepMax(it, s.straightReps, s.rir) } ?: 0.0
        } ?: 0.0
        TrackingType.REPS -> working.maxOfOrNull { (it.straightReps + (it.rir ?: 0)).toDouble() } ?: 0.0
        TrackingType.DURATION -> working.maxOfOrNull { (it.seconds ?: 0).toDouble() } ?: 0.0
        TrackingType.DISTANCE_DURATION -> 0.0
    }
}

/**
 * Looks at the last [windowDays] of (time, score) sessions, oldest first. Stalled means no new best
 * in [stallAfter] or more sessions; regressing means the last two sessions were both clearly
 * (5%+) below that best. Null when there's too little recent data to judge, or the exercise
 * hasn't been done lately.
 */
fun progressStatus(
    sessions: List<Pair<Long, Double>>,
    now: Long = System.currentTimeMillis(),
    windowDays: Int = 70,
    stallAfter: Int = 3,
): ProgressStatus? {
    val recent = sessions.filter { it.first >= now - windowDays * DAY && it.second > 0 }.sortedBy { it.first }
    if (recent.size < stallAfter + 1) return null
    if (recent.last().first < now - 21 * DAY) return null
    var bestIndex = 0
    recent.forEachIndexed { i, s -> if (s.second > recent[bestIndex].second * 1.001) bestIndex = i }
    val since = recent.lastIndex - bestIndex
    val best = recent[bestIndex].second
    val trend = when {
        since >= 2 && recent.takeLast(2).all { it.second < best * 0.95 } -> Trend.REGRESSING
        since >= stallAfter -> Trend.STALLED
        else -> Trend.PROGRESSING
    }
    return ProgressStatus(trend, since, best, recent[bestIndex].first)
}

/**
 * Status for every exercise that has enough recent history to judge. [assisted] exercise ids are
 * scored against [bodyKg] (see [sessionScore]). An exercise is judged on its machine in
 * [currentMachine] only, or by its sets in kg when it has none: switching isn't a gain or a drop.
 */
fun progressByExercise(
    sets: List<SetEntity>,
    startedAt: Map<Long, Long>,
    tracking: Map<Long, TrackingType>,
    now: Long = System.currentTimeMillis(),
    assisted: Set<Long> = emptySet(),
    bodyKg: Double? = null,
    currentStep: Map<Long, Long> = emptyMap(),
    currentMachine: Map<Long, Long> = emptyMap(),
): Map<Long, ProgressStatus> =
    sets.groupBy { it.exerciseId }.mapNotNull { (exId, all) ->
        val t = tracking[exId] ?: return@mapNotNull null
        val a = exId in assisted
        // With a progression, only the step you're on counts: a harder step starting lower isn't a regression.
        val atStep = currentStep[exId]?.let { step -> all.filter { it.progressionId == step } } ?: all
        val exSets = atStep.filter { it.machineId == currentMachine[exId] }
        val sessions = exSets.groupBy { it.workoutId }.mapNotNull { (wid, s) -> startedAt[wid]?.let { it to sessionScore(s, t, a, bodyKg) } }
        progressStatus(sessions, now)?.let { exId to it }
    }.toMap()

/**
 * A deload is worth suggesting when several lifts have stopped moving at once: that points at
 * accumulated fatigue rather than one exercise needing a change.
 */
fun deloadSuggested(statuses: Collection<ProgressStatus>): Boolean {
    val regressing = statuses.count { it.trend == Trend.REGRESSING }
    val stuck = statuses.count { it.trend != Trend.PROGRESSING }
    return regressing >= 2 || stuck >= 3
}

/**
 * Exponentially smoothed weight trend (time-aware, about a 10-day half-life), so a salty dinner
 * doesn't look like a kilo gained. Input is (time, value) oldest first; output pairs each entry
 * with the trend at that point.
 */
fun smoothedTrend(points: List<Pair<Long, Double>>, halfLifeDays: Double = 10.0): List<Pair<Long, Double>> {
    if (points.isEmpty()) return emptyList()
    val sorted = points.sortedBy { it.first }
    var trend = sorted.first().second
    var last = sorted.first().first
    return sorted.map { (t, v) ->
        val days = (t - last).coerceAtLeast(0) / DAY.toDouble()
        val keep = exp(-days * kotlin.math.ln(2.0) / halfLifeDays)
        trend = trend * keep + v * (1 - keep)
        last = t
        t to trend
    }
}

/** Trend change over the last [days], or null without data on both ends: none that old, or none since. Copied in cloud/web/src/charts.tsx. */
fun trendChange(trend: List<Pair<Long, Double>>, days: Int, now: Long = System.currentTimeMillis()): Double? {
    if (trend.size < 2) return null
    val from = now - days * DAY
    if (trend.last().first <= from) return null
    val start = trend.lastOrNull { it.first <= from } ?: return null
    return trend.last().second - start.second
}

// ---- Timing ----

private fun <T : Comparable<T>> List<T>.median(): T? = sorted().getOrNull(size / 2)

/** Durations outside this range are forgotten timers or quick logs, not real sessions. */
private fun WorkoutEntity.plausible() = durationMillis in 10 * 60_000L..4 * 3_600_000L

/** Done from template [id], or (for imported history, which has no template link) one with its name. */
fun WorkoutEntity.isFrom(id: Long, name: String) = templateId == id || (templateId == null && this.name.equals(name, ignoreCase = true))

/** How long a template usually takes: the median of its last 5 sessions. */
fun typicalDuration(workouts: List<WorkoutEntity>, templateId: Long, templateName: String): Long? =
    workouts.filter { it.isFrom(templateId, templateName) && it.plausible() }
        .sortedByDescending { it.startedAt }.take(5).map { it.durationMillis }.median()

/**
 * Your pace in milliseconds per set, from the same template's recent sessions when there are at
 * least 2, else from your last 20 workouts. Null without history.
 */
fun millisPerSet(workouts: List<WorkoutEntity>, setCounts: Map<Long, Int>, templateId: Long?, templateName: String): Long? {
    val usable = workouts.filter { it.plausible() && (setCounts[it.id] ?: 0) >= 3 }.sortedByDescending { it.startedAt }
    val same = templateId?.let { id -> usable.filter { it.isFrom(id, templateName) }.take(10) }.orEmpty()
    val pool = if (same.size >= 2) same else usable.take(20)
    return pool.map { it.durationMillis / setCounts.getValue(it.id) }.median()
}

/** When a workout in progress should be done, at your usual pace for its remaining sets. Null while paused. */
fun Session.estimatedEnd(millisPerSet: Long?, now: Long): Long? {
    val pace = millisPerSet?.takeUnless { isPaused } ?: return null
    val left = exercises.sumOf { ex -> ex.sets.count { !it.done } }
    return if (left == 0) null else now + left * pace
}

// ---- Next workout ----

/**
 * The template you're most likely to do next. Your rotation is the templates done at least twice
 * in your last 12 template workouts and at least once in the last 6 (so one-offs and dropped
 * templates fall out); of those, the one done longest ago is next. Null without a rotation of two
 * or more, or after 8 weeks without one.
 */
fun nextTemplate(templates: List<TemplateEntity>, workouts: List<WorkoutEntity>, now: Long = System.currentTimeMillis()): Long? {
    val recent = workouts.filter { it.startedAt >= now - 56 * DAY }.sortedByDescending { it.startedAt }
    val sequence = recent.mapNotNull { w -> templates.firstOrNull { w.isFrom(it.id, it.name) }?.let { it.id to w.startedAt } }.take(12)
    val lastSix = sequence.take(6).map { it.first }.toSet()
    val rotation = sequence.groupBy { it.first }
        .filter { (id, uses) -> uses.size >= 2 && id in lastSix }
        .mapValues { (_, uses) -> uses.maxOf { it.second } }
    if (rotation.size < 2) return null
    return rotation.minBy { it.value }.key
}

// ---- Weekly goal ----

/**
 * A reminder for today, only when skipping today would cost something: the weekly goal now needs
 * a workout every remaining day, or this is the last day to keep the week streak alive. Null when
 * you've already trained today or there's nothing left to save.
 */
fun goalNudge(days: List<LocalDate>, goal: Int, streak: Int, today: LocalDate, firstDay: DayOfWeek): String? {
    if (today in days) return null
    val start = today.with(TemporalAdjusters.previousOrSame(firstDay))
    val count = days.count { it >= start && it <= today }
    val daysLeft = 7 - ChronoUnit.DAYS.between(start, today).toInt()
    val needed = goal - count
    return when {
        needed > 0 && needed == daysLeft && daysLeft == 1 ->
            "Last day of the week: one more workout hits your goal of $goal."
        needed > 0 && needed == daysLeft ->
            "$needed more workouts and $daysLeft days left: train today to hit your goal of $goal."
        count == 0 && daysLeft == 1 && streak > 0 ->
            "Train today to keep your $streak-week streak going."
        else -> null
    }
}

/**
 * When you usually start training, in minutes after midnight: the circular median start of your
 * workouts in the last 60 days (so 23:50 and 00:10 average to midnight, not noon), or null with
 * fewer than 3.
 */
fun usualStartMinute(startTimes: List<Long>, zone: ZoneId, now: Long = System.currentTimeMillis()): Int? {
    val recent = startTimes.filter { it >= now - 60 * DAY }
    if (recent.size < 3) return null
    return circularMedianMinute(recent.map { Instant.ofEpochMilli(it).atZone(zone).let { t -> t.hour * 60 + t.minute } })
}

/** The minute of day (0 until 1440) with the least total distance around the clock to all of [minutes]; ties go to the later one. */
internal fun circularMedianMinute(minutes: List<Int>): Int? {
    fun gap(a: Int, b: Int) = abs(a - b).let { minOf(it, 1440 - it) }
    return minutes.minWithOrNull(compareBy<Int>({ c -> minutes.sumOf { gap(c, it) } }, { -it }))
}

// ---- Monthly recap ----

data class MonthRecap(
    val month: YearMonth,
    val workouts: Int,
    val previousWorkouts: Int,
    val durationMillis: Long,
    val volumeKg: Double,
    val records: Int,
    /**
     * Exercise id to est. 1RM gain in kg over its best in the 3 months before, biggest first.
     * Assisted lifts go by the load moved at your latest body weight (see [movedKg]). Each machine is
     * held against itself, and counts only once its plates have a weight; the biggest gain stands for the exercise.
     */
    val gains: List<Pair<Long, Double>>,
    /** Change in smoothed body weight over the month, in kg. */
    val bodyWeightChange: Double?,
    /** When you lift best, by sleep and time of day (see [liftTimingLines]); empty until there's enough history. */
    val timing: List<String> = emptyList(),
)

/**
 * A summary of [month], or null if you didn't train in it. [assisted] holds assisted exercise ids.
 * [sleepByDay] (minutes asleep by the epoch day you woke up) feeds [MonthRecap.timing], which looks
 * at the 120 days up to the month's end.
 */
fun monthRecap(
    month: YearMonth,
    workouts: List<WorkoutEntity>,
    sets: List<SetEntity>,
    tracking: Map<Long, TrackingType>,
    bodyWeights: List<Pair<Long, Double>>,
    zone: ZoneId,
    assisted: Set<Long> = emptySet(),
    sleepByDay: Map<Long, Int> = emptyMap(),
): MonthRecap? {
    fun startOf(m: YearMonth) = m.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val from = startOf(month)
    val to = startOf(month.plusMonths(1))
    val inMonth = workouts.filter { it.startedAt in from until to }
    if (inMonth.isEmpty()) return null
    val prevFrom = startOf(month.minusMonths(1))
    val baseFrom = startOf(month.minusMonths(3))
    val startedAt = workouts.associate { it.id to it.startedAt }
    val monthIds = inMonth.map { it.id }.toSet()
    val monthSets = sets.filter { it.workoutId in monthIds }
    val bodyKg = bodyWeights.maxByOrNull { it.first }?.second
    val setsByExercise = sets.groupBy { it.exerciseId to it.machineId }
    val gains = monthSets.filter { tracking[it.exerciseId] == TrackingType.WEIGHT_REPS && it.type != SetType.WARMUP }
        .groupBy { it.exerciseId to it.machineId }
        .mapNotNull { (key, exSets) ->
            val exId = key.first
            val a = exId in assisted
            val before = (setsByExercise[key] ?: emptyList()).filter {
                it.type != SetType.WARMUP && (startedAt[it.workoutId] ?: 0) in baseFrom until from
            }.maxOfOrNull { it.strengthKg(a, bodyKg) } ?: return@mapNotNull null
            val gain = exSets.maxOf { it.strengthKg(a, bodyKg) } - before
            if (before > 0 && gain > 0.05) exId to gain else null
        }
        .sortedByDescending { it.second }
        .distinctBy { it.first }
    val trend = smoothedTrend(bodyWeights)
    val weightStart = trend.lastOrNull { it.first < from }?.second
    val weightEnd = trend.lastOrNull { it.first < to }?.second
    return MonthRecap(
        month = month,
        workouts = inMonth.size,
        previousWorkouts = workouts.count { it.startedAt in prevFrom until from },
        durationMillis = inMonth.sumOf { it.durationMillis },
        volumeKg = volumeLiftedKg(monthSets) { countsVolume(tracking[it], it in assisted) },
        records = monthSets.count { it.prMask != 0 },
        gains = gains,
        bodyWeightChange = if (weightStart != null && weightEnd != null && trend.any { it.first in from until to }) weightEnd - weightStart else null,
        timing = liftTimingLines(sessionStrengths(workouts, sets, tracking, sleepByDay, zone, now = to - 1, assisted = assisted, bodyKg = bodyKg)),
    )
}

/** Your most recently logged body weight in kg, for scoring assisted lifts (see [movedKg]). */
fun latestBodyWeightKg(measurements: List<MeasurementEntity>): Double? =
    measurements.filter { it.kind == MeasureKind.WEIGHT }.maxByOrNull { it.takenAt }?.value

// ---- Muscle balance ----

/** The body parts the balance watch keeps track of. */
val BalanceParts = listOf(BodyPart.CHEST, BodyPart.BACK, BodyPart.SHOULDERS, BodyPart.ARMS, BodyPart.LEGS, BodyPart.CORE)

/** A body part's working sets over the last few weeks, and when it was last trained. */
data class PartLoad(val part: BodyPart, val sets: Int, val lastTrained: Long?)

/** A body part gone [days] days without while you kept training the rest. */
data class SkippedPart(val part: BodyPart, val days: Int, val lastTrained: Long)

/**
 * Working sets (warm-ups left out) per [BalanceParts] entry over the last [weeks] weeks, and when
 * each was last trained in any of [sets].
 */
fun muscleBalance(
    sets: List<SetEntity>,
    startedAt: Map<Long, Long>,
    bodyParts: Map<Long, BodyPart>,
    now: Long = System.currentTimeMillis(),
    weeks: Int = 4,
): List<PartLoad> {
    val from = now - weeks * 7 * DAY
    val working = sets.filter { it.type != SetType.WARMUP }.mapNotNull { s ->
        val part = bodyParts[s.exerciseId] ?: return@mapNotNull null
        val at = startedAt[s.workoutId] ?: return@mapNotNull null
        part to at
    }
    return BalanceParts.map { p ->
        val mine = working.filter { it.first == p }
        PartLoad(p, mine.count { it.second >= from }, mine.maxOfOrNull { it.second })
    }
}

/**
 * The body part you've skipped lately, if any: one you trained in the last 8 weeks but not for at
 * least [minDays] days, while you did at least [minWorkouts] workouts of other things since (so a
 * week off isn't "skipping legs"). The longest gap wins; null when nothing stands out.
 */
fun skippedBodyPart(
    sets: List<SetEntity>,
    startedAt: Map<Long, Long>,
    bodyParts: Map<Long, BodyPart>,
    zone: ZoneId,
    now: Long = System.currentTimeMillis(),
    minDays: Int = 9,
    minWorkouts: Int = 3,
): SkippedPart? {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val trainedWorkouts = sets.filter { it.type != SetType.WARMUP }.mapNotNull { startedAt[it.workoutId] }.toSet()
    return muscleBalance(sets, startedAt, bodyParts, now, weeks = 8)
        .mapNotNull { load ->
            val last = load.lastTrained ?: return@mapNotNull null
            if (last < now - 56 * DAY) return@mapNotNull null
            val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(last).atZone(zone).toLocalDate(), today).toInt()
            val since = trainedWorkouts.count { it > last }
            if (days >= minDays && since >= minWorkouts) SkippedPart(load.part, days, last) else null
        }
        .maxByOrNull { it.days }
}

// ---- When you lift best ----

/** When in the day a workout started, by the hour. */
enum class DayTime(val label: String, val hours: IntRange) {
    MORNING("morning", 5..11),
    AFTERNOON("afternoon", 12..16),
    EVENING("evening", 17..21),
    NIGHT("night", -1..-1);

    companion object {
        fun of(hour: Int) = entries.firstOrNull { hour in it.hours } ?: NIGHT
    }
}

/** A workout's strength against your usual, and what came before it. */
data class SessionStrength(val workoutId: Long, val startedAt: Long, val ratio: Double, val sleepMinutes: Int?, val dayTime: DayTime)

/**
 * How strong each workout in the [days] before [now] was, as the average of its exercises' scores
 * (see [sessionScore]) over their median in that window. Only exercises done 3 or more times count,
 * so one-offs don't skew it; each machine counts as its own exercise. [sleepByDay] is minutes asleep keyed by the epoch day you woke up, so
 * a workout's own day holds the night before it.
 */
fun sessionStrengths(
    workouts: List<WorkoutEntity>,
    sets: List<SetEntity>,
    tracking: Map<Long, TrackingType>,
    sleepByDay: Map<Long, Int>,
    zone: ZoneId,
    now: Long = System.currentTimeMillis(),
    days: Int = 120,
    assisted: Set<Long> = emptySet(),
    bodyKg: Double? = null,
): List<SessionStrength> {
    val inWindow = workouts.filter { it.startedAt in (now - days * DAY)..now }.associateBy { it.id }
    val scores = sets.filter { it.workoutId in inWindow }.groupBy { it.exerciseId to it.machineId }.mapNotNull { (key, exSets) ->
        val exId = key.first
        val t = tracking[exId]?.takeIf { it != TrackingType.DISTANCE_DURATION } ?: return@mapNotNull null
        val byWorkout = exSets.groupBy { it.workoutId }.mapValues { (_, s) -> sessionScore(s, t, exId in assisted, bodyKg) }.filterValues { it > 0 }
        if (byWorkout.size < 3) return@mapNotNull null
        val median = byWorkout.values.sorted().let { v -> if (v.size % 2 == 1) v[v.size / 2] else (v[v.size / 2 - 1] + v[v.size / 2]) / 2 }
        byWorkout.mapValues { it.value / median }
    }
    val perWorkout = mutableMapOf<Long, MutableList<Double>>()
    scores.forEach { m -> m.forEach { (wid, r) -> perWorkout.getOrPut(wid) { mutableListOf() } += r } }
    return perWorkout.map { (wid, ratios) ->
        val w = inWindow.getValue(wid)
        val at = Instant.ofEpochMilli(w.startedAt).atZone(zone)
        SessionStrength(wid, w.startedAt, ratios.average(), sleepByDay[at.toLocalDate().toEpochDay()]?.takeIf { it > 0 }, DayTime.of(at.hour))
    }.sortedBy { it.startedAt }
}

/** Sleep that counts as a full night for [liftTimingLines]. */
const val GOOD_SLEEP_MINUTES = 7 * 60

/**
 * Up to two lines on when you lift best, for the monthly recap: after a full night's sleep (7h+)
 * or a short one, and at which time of day. A comparison needs [minEach] sessions on each side,
 * at least [minSpanDays] days of history, and a gap of 3% or more; until then there's nothing to say.
 */
fun liftTimingLines(strengths: List<SessionStrength>, minEach: Int = 6, minSpanDays: Int = 60): List<String> {
    if (strengths.size < 2 * minEach) return emptyList()
    if (strengths.last().startedAt - strengths.first().startedAt < minSpanDays * DAY) return emptyList()
    fun pct(a: List<SessionStrength>, b: List<SessionStrength>) = (a.map { it.ratio }.average() / b.map { it.ratio }.average() - 1) * 100
    val lines = mutableListOf<String>()

    val slept = strengths.filter { it.sleepMinutes != null }
    val (rested, short) = slept.partition { it.sleepMinutes!! >= GOOD_SLEEP_MINUTES }
    if (rested.size >= minEach && short.size >= minEach) {
        val gap = pct(rested, short)
        if (gap >= 3) lines += "Your best sessions follow 7h+ sleep: about ${kotlin.math.round(gap).toInt()}% stronger than after shorter nights."
        else if (gap <= -3) lines += "Oddly, you've lifted about ${kotlin.math.round(-gap).toInt()}% stronger after nights under 7h than after longer ones."
    }

    val byTime = strengths.groupBy { it.dayTime }.filterValues { it.size >= minEach }
    if (byTime.size >= 2) {
        val best = byTime.maxBy { (_, s) -> s.map { it.ratio }.average() }
        val rest = strengths.filter { it.dayTime != best.key }
        val gap = pct(best.value, rest)
        if (gap >= 3) lines += "You lift strongest in the ${best.key.label}: about ${kotlin.math.round(gap).toInt()}% above your other sessions."
    }
    return lines
}
