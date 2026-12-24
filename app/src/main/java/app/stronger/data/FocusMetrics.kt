package app.stronger.data

/** What a focus metric measures, which decides how it's formatted. */
enum class MetricUnit { WEIGHT, REPS, SECONDS, DISTANCE }

/**
 * A number worth watching on an exercise, shown beside it in workouts and history with the change
 * since last session. Only working sets count (warm-ups never do); in a live workout, only ticked ones.
 */
enum class FocusMetric(val label: String, val unit: MetricUnit, val tracking: Set<TrackingType>) {
    VOLUME_TOTAL("Volume", MetricUnit.WEIGHT, setOf(TrackingType.WEIGHT_REPS)),
    VOLUME_MAX("Best set volume", MetricUnit.WEIGHT, setOf(TrackingType.WEIGHT_REPS)),
    VOLUME_AVG("Avg set volume", MetricUnit.WEIGHT, setOf(TrackingType.WEIGHT_REPS)),
    WEIGHT_MAX("Top weight", MetricUnit.WEIGHT, setOf(TrackingType.WEIGHT_REPS)),
    ONE_RM_MAX("Best est. 1RM", MetricUnit.WEIGHT, setOf(TrackingType.WEIGHT_REPS)),
    REPS_TOTAL("Total reps", MetricUnit.REPS, setOf(TrackingType.WEIGHT_REPS, TrackingType.REPS)),
    REPS_MAX("Most reps", MetricUnit.REPS, setOf(TrackingType.WEIGHT_REPS, TrackingType.REPS)),
    REPS_AVG("Avg reps", MetricUnit.REPS, setOf(TrackingType.WEIGHT_REPS, TrackingType.REPS)),
    DURATION_TOTAL("Total time", MetricUnit.SECONDS, setOf(TrackingType.DURATION, TrackingType.DISTANCE_DURATION)),
    DURATION_MAX("Longest", MetricUnit.SECONDS, setOf(TrackingType.DURATION, TrackingType.DISTANCE_DURATION)),
    DURATION_AVG("Avg time", MetricUnit.SECONDS, setOf(TrackingType.DURATION, TrackingType.DISTANCE_DURATION)),
    DISTANCE_TOTAL("Distance", MetricUnit.DISTANCE, setOf(TrackingType.DISTANCE_DURATION)),
    DISTANCE_MAX("Longest distance", MetricUnit.DISTANCE, setOf(TrackingType.DISTANCE_DURATION));

    /** Volume and weight mean nothing on assisted lifts, where the weight is the help you got. */
    fun appliesTo(tracking: TrackingType, assisted: Boolean) =
        tracking in this.tracking && !(assisted && unit == MetricUnit.WEIGHT)
}

/** The metric an exercise shows when none were picked. */
fun defaultFocus(tracking: TrackingType, assisted: Boolean): FocusMetric = when (tracking) {
    TrackingType.WEIGHT_REPS -> if (assisted) FocusMetric.REPS_TOTAL else FocusMetric.VOLUME_TOTAL
    TrackingType.REPS -> FocusMetric.REPS_TOTAL
    TrackingType.DURATION -> FocusMetric.DURATION_TOTAL
    TrackingType.DISTANCE_DURATION -> FocusMetric.DISTANCE_TOTAL
}

/** The metrics this exercise shows, in the order picked: [ExerciseEntity.focusMetrics], else the default. */
val ExerciseEntity.focus: List<FocusMetric>
    get() {
        val raw = focusMetrics ?: return listOf(defaultFocus(tracking, isAssisted))
        return raw.split(',').mapNotNull { n -> FocusMetric.entries.firstOrNull { it.name == n.trim() } }
            .filter { it.appliesTo(tracking, isAssisted) }
    }

fun encodeFocus(metrics: List<FocusMetric>): String = metrics.joinToString(",") { it.name }

/**
 * The parts of a set the metrics read, from either a live set or a saved one. [straightReps] is the reps before the first
 * rest-pause: strength metrics (1RM, top weight, max reps) go by it, volume and total reps by [reps].
 * [weightKg] is the set's load: plates for sets on a machine (see [SetEntity.load]).
 */
data class MetricSet(val type: SetType, val weightKg: Double?, val reps: Int?, val seconds: Int?, val distanceKm: Double?, val straightReps: Int? = reps)

fun SetEntity.metricSet() = MetricSet(type, load, reps, seconds, distanceKm, straightReps)
fun SessionSet.metricSet() = MetricSet(type, load, reps, seconds, distanceKm, straightReps)

/** The metric's value over [sets] (warm-ups left out), or null when no set has the numbers it needs. */
fun FocusMetric.value(sets: List<MetricSet>): Double? {
    val work = sets.filter { it.type != SetType.WARMUP }
    fun List<Double>.orNull(f: (List<Double>) -> Double) = if (isEmpty()) null else f(this)
    val volumes = work.filter { it.weightKg != null && (it.reps ?: 0) > 0 }.map { it.weightKg!! * it.reps!! }
    val reps = work.mapNotNull { it.reps?.takeIf { r -> r > 0 }?.toDouble() }
    val straight = work.mapNotNull { it.straightReps?.takeIf { r -> r > 0 }?.toDouble() }
    val secs = work.mapNotNull { it.seconds?.takeIf { s -> s > 0 }?.toDouble() }
    val dist = work.mapNotNull { it.distanceKm?.takeIf { d -> d > 0 } }
    return when (this) {
        FocusMetric.VOLUME_TOTAL -> volumes.orNull { it.sum() }
        FocusMetric.VOLUME_MAX -> volumes.orNull { it.max() }
        FocusMetric.VOLUME_AVG -> volumes.orNull { it.average() }
        FocusMetric.WEIGHT_MAX -> work.mapNotNull { s -> s.weightKg?.takeIf { (s.straightReps ?: 0) > 0 } }.orNull { it.max() }
        FocusMetric.ONE_RM_MAX -> work.map { estimatedOneRepMax(it.weightKg ?: 0.0, it.straightReps ?: 0) }.filter { it > 0 }.orNull { it.max() }
        FocusMetric.REPS_TOTAL -> reps.orNull { it.sum() }
        FocusMetric.REPS_MAX -> straight.orNull { it.max() }
        FocusMetric.REPS_AVG -> reps.orNull { it.average() }
        FocusMetric.DURATION_TOTAL -> secs.orNull { it.sum() }
        FocusMetric.DURATION_MAX -> secs.orNull { it.max() }
        FocusMetric.DURATION_AVG -> secs.orNull { it.average() }
        FocusMetric.DISTANCE_TOTAL -> dist.orNull { it.sum() }
        FocusMetric.DISTANCE_MAX -> dist.orNull { it.max() }
    }
}

/** A metric's value now and last session; [changePct] is null without both. */
data class MetricReading(val metric: FocusMetric, val value: Double?, val last: Double?) {
    val changePct: Double? get() = if (value == null || last == null || last == 0.0) null else (value - last) / last * 100
}

fun focusReadings(metrics: List<FocusMetric>, now: List<MetricSet>, last: List<MetricSet>?): List<MetricReading> =
    metrics.map { MetricReading(it, it.value(now), last?.let(it::value)) }
