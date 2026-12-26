package app.stronger.data

import kotlinx.serialization.Serializable

enum class BodyPart(val label: String) {
    CHEST("Chest"),
    BACK("Back"),
    SHOULDERS("Shoulders"),
    ARMS("Arms"),
    LEGS("Legs"),
    CORE("Core"),
    FULL_BODY("Full Body"),
    CARDIO("Cardio"),
    OLYMPIC("Olympic"),
    OTHER("Other"),
}

/** What a set of this exercise records. */
enum class TrackingType { WEIGHT_REPS, REPS, DURATION, DISTANCE_DURATION }

enum class Equipment(val label: String, val tracking: TrackingType) {
    BARBELL("Barbell", TrackingType.WEIGHT_REPS),
    DUMBBELL("Dumbbell", TrackingType.WEIGHT_REPS),
    MACHINE("Machine", TrackingType.WEIGHT_REPS),
    CABLE("Cable", TrackingType.WEIGHT_REPS),
    KETTLEBELL("Kettlebell", TrackingType.WEIGHT_REPS),
    BAND("Band", TrackingType.WEIGHT_REPS),
    WEIGHTED_BODYWEIGHT("Weighted bodyweight", TrackingType.WEIGHT_REPS),
    ASSISTED_BODYWEIGHT("Assisted bodyweight", TrackingType.WEIGHT_REPS),
    REPS_ONLY("Reps only", TrackingType.REPS),
    DURATION("Duration", TrackingType.DURATION),
    CARDIO("Cardio", TrackingType.DISTANCE_DURATION),
    OTHER("Other", TrackingType.WEIGHT_REPS),
}

@Serializable
enum class SetType(val short: String, val label: String) {
    NORMAL("", "Normal"),
    WARMUP("W", "Warm-up"),
    DROP("D", "Drop set"),
    FAILURE("F", "Failure"),
}

enum class WeightUnit(val label: String, val perKg: Double) {
    KG("kg", 1.0),
    LB("lbs", 2.2046226218),
    /**
     * What sets on a [MachineEntity] are counted in; [perKg] is 1 so a number of plates shows as it
     * is. Never a setting: see [settable].
     */
    PLATES("plates", 1.0);

    companion object {
        /** The units weights can be shown and typed in. */
        val settable = listOf(KG, LB)
    }
}

/** Body measurements. Weight is stored in kg, body fat in %, and lengths in cm. */
enum class MeasureKind(val label: String, val isLength: Boolean = false) {
    WEIGHT("Body weight"),
    BODY_FAT("Body fat"),
    WAIST("Waist", true),
    CHEST("Chest", true),
    SHOULDERS("Shoulders", true),
    ARMS("Arms", true),
    THIGHS("Thighs", true),
    CALVES("Calves", true),
    HIPS("Hips", true),
    NECK("Neck", true),
}

/** Personal-record kinds, stored as a bitmask on each logged set. */
object Pr {
    const val WEIGHT = 1
    const val ONE_RM = 2
    const val VOLUME = 4
    const val REPS = 8
    const val DURATION = 16
    const val DISTANCE = 32
    /** Least assistance, on assisted exercises (see [isAssisted]). */
    const val ASSIST = 64

    fun labels(mask: Int): List<String> = buildList {
        if (mask and ONE_RM != 0) add("Est. 1RM")
        if (mask and WEIGHT != 0) add("Weight")
        if (mask and ASSIST != 0) add("Least assistance")
        if (mask and VOLUME != 0) add("Volume")
        if (mask and REPS != 0) add("Reps")
        if (mask and DURATION != 0) add("Duration")
        if (mask and DISTANCE != 0) add("Distance")
    }
}

/** RIR at or above this is recorded and shown as "4+". */
const val RIR_MAX = 4

fun rirLabel(rir: Int) = if (rir >= RIR_MAX) "$RIR_MAX+ RIR" else "$rir RIR"

/** Epley estimate, the same formula most lifting apps show. Single reps are their own max.
 * Copied in cloud/web/src/format.ts (`oneRm`); the other copy must change too. */
fun estimatedOneRepMax(weightKg: Double, reps: Int): Double = when {
    reps <= 0 || weightKg <= 0 -> 0.0
    reps == 1 -> weightKg
    else -> weightKg * (1 + reps / 30.0)
}

// ---- Session: the editable shape shared by active workouts, templates and history edits ----

@Serializable
data class Session(
    val name: String,
    val notes: String = "",
    val startedAt: Long = System.currentTimeMillis(),
    val templateId: Long? = null,
    val exercises: List<SessionExercise> = emptyList(),
    val restEndsAt: Long? = null,
    val restTotalSeconds: Int = 0,
    /** A stopwatch timing one set of a duration exercise, if running. */
    val setTimer: SetTimer? = null,
    /** Template editing: whether the template is a pool, and how many exercises it draws. */
    val isPool: Boolean = false,
    val poolDraw: Int? = null,
    /** Set on a live workout drawn from a pool. */
    val pool: PoolState? = null,
    /** Named groups of exercises, in order (see [SessionSection]). */
    val sections: List<SessionSection> = emptyList(),
    /** Times a live workout was paused, oldest first; the last has no [WorkoutPause.to] while paused. */
    val pauses: List<WorkoutPause> = emptyList(),
)

/** A stretch of a workout that doesn't count towards its duration. */
@Serializable
data class WorkoutPause(val from: Long, val to: Long? = null)

/**
 * Times a duration set. [startedAt] starts in the future by the get-ready countdown, to give you
 * time to get into position; pausing records [pausedAt], and resuming shifts [startedAt] by the pause.
 */
@Serializable
data class SetTimer(
    val exKey: Long,
    val setKey: Long,
    val startedAt: Long,
    val pausedAt: Long? = null,
    /** Seconds to reach: what the set had typed in, else last time's. */
    val targetSeconds: Int? = null,
    /** Last time's seconds when short of the goal: a mark to pass on the way there. */
    val milestoneSeconds: Int? = null,
    /** Seconds past the goal that count as reaction time: stopping within them logs the goal. */
    val graceSeconds: Int = 0,
) {
    /** Milliseconds timed so far; negative while still counting down to the start. */
    fun elapsedMillis(now: Long): Long = (pausedAt ?: now) - startedAt

    /** Whole seconds to log if stopped [now]: the goal while within [graceSeconds] past it, else the time held. */
    fun loggedSeconds(now: Long): Int {
        val raw = (elapsedMillis(now) / 1000).toInt()
        val t = targetSeconds ?: return raw
        return if (raw > t && raw <= t + graceSeconds) t else raw
    }
    val paused get() = pausedAt != null

    fun pausedAt(now: Long): SetTimer = if (paused) this else copy(pausedAt = now.coerceAtLeast(startedAt))
}

@Serializable
data class SessionExercise(
    // Defaulted, because templates written in the cloud leave the keys out.
    val key: Long = Keys.next(),
    val exerciseId: Long,
    val note: String = "",
    val restSeconds: Int? = null,
    val supersetId: Int? = null,
    val sets: List<SessionSet> = emptyList(),
    /**
     * The progression step this exercise is done at. Filled from the exercise's current step when a
     * workout loads it; templates never keep it, so they always follow the step you're on.
     */
    val progressionId: Long? = null,
    /** The [SessionSection] this exercise is in, if any. */
    val sectionKey: Long? = null,
    /** That section's name, filled in when saved as a template, so the template keeps it (see [sectionsOf]). */
    val sectionName: String? = null,
    /**
     * The [MachineEntity] this exercise is done on, its sets counted in plates; null for sets in kg.
     * A workout starts on the exercise's current machine (see [withMachines]); a template keeps the one
     * its plate numbers belong to.
     */
    val machineId: Long? = null,
)

@Serializable
data class SessionSet(
    val key: Long = Keys.next(),
    val type: SetType = SetType.NORMAL,
    val weightKg: Double? = null,
    val reps: Int? = null,
    val seconds: Int? = null,
    val distanceKm: Double? = null,
    val done: Boolean = false,
    val prMask: Int = 0,
    /** Reps in reserve the lifter reported; 4 means "4 or more". Null when not given. */
    val rir: Int? = null,
    /** When the set was ticked in a live workout. */
    val doneAt: Long? = null,
    /** Reps done after each rest-pause, in order. [reps] is the total, these included. */
    val pauseReps: List<Int> = emptyList(),
    /**
     * What the set aimed for: the reps (seconds, for timed exercises) it started the workout with,
     * or the goal its set timer ran to. Meeting it on every set makes the exercise ready to progress.
     * Captured when a workout starts and when a set timer starts; `readyToProgress` reads it.
     */
    val goal: Int? = null,
    /** The weight [goal] was to be done at; lifting less (or with more assistance) doesn't meet it. */
    val goalKg: Double? = null,
    /** Plates on the machine, when the exercise is done on one; [weightKg] is then null. */
    val plates: Double? = null,
    /** [goalKg] in plates. */
    val goalPlates: Double? = null,
    /** The [SetEntity] this is, while a past workout is edited, so saving updates that row. */
    val savedId: Long? = null,
) {
    /** What the set was done with, in its own unit: plates or kg. Only compare it within one [HistoryMap] entry. */
    val load: Double? get() = plates ?: weightKg
    /** Reps before the first rest-pause: what records and progression go by. */
    val straightReps: Int? get() = reps?.let { (it - pauseReps.sum()).coerceAtLeast(0) }
}

object Keys {
    private var last = 0L
    @Synchronized
    fun next(): Long {
        val now = System.nanoTime()
        last = if (now > last) now else last + 1
        return last
    }
}
