package app.stronger.data

/** Pure edits on a [Session], shared by the live workout, template editor and history editor. */

fun Session.updateExercise(key: Long, f: (SessionExercise) -> SessionExercise) =
    copy(exercises = exercises.map { if (it.key == key) f(it) else it })

fun Session.updateSet(exKey: Long, setKey: Long, f: (SessionSet) -> SessionSet) =
    updateExercise(exKey) { ex -> ex.copy(sets = ex.sets.map { if (it.key == setKey) f(it) else it }) }

/** Adds [ids] at the end of section [sectionKey]; by default the last section, so they show at the end. */
fun Session.addExercises(ids: List<Long>, setCounts: (Long) -> Int = { 1 }, sectionKey: Long? = lastSectionKey) = copy(
    exercises = exercises + ids.map { id ->
        SessionExercise(
            key = Keys.next(),
            exerciseId = id,
            sets = List(setCounts(id).coerceIn(1, 10)) { SessionSet(key = Keys.next()) },
            sectionKey = sectionKey?.takeIf { k -> sections.any { it.key == k } },
        )
    }
).withSectionOrder()

fun Session.removeExercise(key: Long): Session {
    val remaining = exercises.filterNot { it.key == key }
    return copy(exercises = remaining.dissolveLonelySupersets())
}

/**
 * Moves exercise [key] one place up (negative [delta]) or down. At the edge of its section it moves
 * into the neighbouring one instead, keeping its place on screen, and leaves its superset.
 */
fun Session.moveExercise(key: Long, delta: Int): Session {
    val i = exercises.indexOfFirst { it.key == key }
    val j = i + delta
    if (i < 0 || j !in exercises.indices) return this
    val neighbour = exercises[j]
    if (neighbour.sectionKey != exercises[i].sectionKey) {
        val moved = exercises.mapIndexed { n, ex -> if (n == i) ex.copy(sectionKey = neighbour.sectionKey, sectionName = null, supersetId = null) else ex }
        return copy(exercises = moved.dissolveLonelySupersets()).withSectionOrder()
    }
    // Past a whole superset at once, so it never lands between exercises that belong together.
    val group = neighbour.supersetId?.takeIf { it != exercises[i].supersetId }
    val step = if (delta < 0) -1 else 1
    var to = j
    if (group != null) while (exercises.getOrNull(to + step)?.supersetId == group) to += step
    val list = exercises.toMutableList()
    list.add(to, list.removeAt(i))
    return copy(exercises = list.leaveSupersetIfApart(key))
}

/** Swaps exercise [key] for another. What you typed stays; what the sets aimed for was the old exercise's, so it goes (see [withGoalsFromLastTime]). */
fun Session.replaceExercise(key: Long, newExerciseId: Long) =
    updateExercise(key) { it.copy(exerciseId = newExerciseId, progressionId = null, machineId = null, sets = it.sets.map { s -> s.copy(prMask = 0, plates = null, goal = null, goalKg = null, goalPlates = null) }) }

/** Links [a] and [b] into one superset, joining an existing group if either is already in one. */
fun Session.superset(a: Long, b: Long): Session {
    val ea = exercises.firstOrNull { it.key == a } ?: return this
    val eb = exercises.firstOrNull { it.key == b } ?: return this
    val id = ea.supersetId ?: eb.supersetId ?: ((exercises.mapNotNull { it.supersetId }.maxOrNull() ?: 0) + 1)
    val merged = setOfNotNull(ea.supersetId, eb.supersetId)
    // Supersets stay within a section: everyone joins a's.
    val linked = exercises.map {
        if (it.key == a || it.key == b || (it.supersetId != null && it.supersetId in merged)) it.copy(supersetId = id, sectionKey = ea.sectionKey) else it
    }
    // Keep superset members adjacent: move b's group right after a.
    val members = linked.filter { it.supersetId == id }
    val firstIndex = linked.indexOfFirst { it.supersetId == id }
    val others = linked.filterNot { it.supersetId == id }.toMutableList()
    val insertAt = linked.take(firstIndex).count { it.supersetId != id }
    others.addAll(insertAt, members)
    return copy(exercises = others).withSectionOrder()
}

fun Session.removeFromSuperset(key: Long) =
    copy(exercises = exercises.map { if (it.key == key) it.copy(supersetId = null) else it }.dissolveLonelySupersets())


fun Session.addSet(exKey: Long) = updateExercise(exKey) { ex ->
    val last = ex.sets.lastOrNull()
    ex.copy(sets = ex.sets + SessionSet(key = Keys.next(), type = if (last?.type == SetType.WARMUP) SetType.WARMUP else SetType.NORMAL))
}

fun Session.removeSet(exKey: Long, setKey: Long) =
    updateExercise(exKey) { ex -> ex.copy(sets = ex.sets.filterNot { it.key == setKey }) }

/** Puts a removed set back at [index] (clamped), for undo. Does nothing if the exercise is gone or the set is back. */
fun Session.restoreSet(exKey: Long, index: Int, set: SessionSet) = updateExercise(exKey) { ex ->
    if (ex.sets.any { it.key == set.key }) ex
    else ex.copy(sets = ex.sets.toMutableList().apply { add(index.coerceIn(0, size), set) })
}

/** A template keeps targets but never completion state. */
fun Session.asTemplateExercises() = namedSections().exercises.map { ex ->
    ex.copy(progressionId = null, sets = ex.sets.map { it.copy(done = false, prMask = 0, rir = null, doneAt = null, pauseReps = emptyList(), goal = null, goalKg = null, goalPlates = null, savedId = null) })
}

/** Starts a workout from the exercises of a template or a past workout, with fresh keys. Sets with rest-pauses start at the reps before the first. */
fun List<SessionExercise>.freshCopy() = map { ex ->
    ex.copy(key = Keys.next(), progressionId = null, sets = ex.sets.map {
        it.copy(
            key = Keys.next(), done = false, prMask = 0, rir = null, doneAt = null, reps = it.straightReps, pauseReps = emptyList(),
            goal = null, goalKg = null, goalPlates = null, savedId = null,
        )
    })
}

val Session.doneSetCount get() = exercises.sumOf { ex -> ex.sets.count { it.done } }

// ---- Volume ----

/**
 * The one rule for "volume lifted": weight × reps of working (not warm-up) sets on loaded lifts.
 * Assistance isn't lifted, and bodyweight, timed and cardio exercises have no weight to count;
 * weighted bodyweight counts the added weight. Mirrored in the Worker (`/api/overview` in
 * cloud/worker/index.ts) and the web app (`countsVolume` in cloud/web/src/format.ts): change them
 * together.
 */
fun countsVolume(tracking: TrackingType?, assisted: Boolean) = tracking == TrackingType.WEIGHT_REPS && !assisted

fun countsVolume(e: ExerciseEntity?) = e != null && countsVolume(e.tracking, e.isAssisted)

/** Volume lifted by [sets] under [countsVolume], given whether each exercise id [counts]. */
fun volumeLiftedKg(sets: Iterable<SetEntity>, counts: (exerciseId: Long) -> Boolean): Double =
    sets.sumOf { if (it.type != SetType.WARMUP && counts(it.exerciseId)) it.volumeKg else 0.0 }

/** [volumeLiftedKg] from the per-exercise totals SQL already summed (warm-ups left out). */
fun totalVolumeKg(byExercise: Iterable<ExerciseVolume>, counts: (exerciseId: Long) -> Boolean): Double =
    byExercise.sumOf { if (counts(it.exerciseId)) it.volumeKg else 0.0 }

/** Volume of the ticked sets of this workout, by the same rule as [volumeLiftedKg]. */
fun Session.volumeKg(exercise: (Long) -> ExerciseEntity?): Double {
    val done = exercises.flatMapIndexed { i, ex -> ex.sets.filter { it.done }.mapIndexed { j, s -> s.toSetEntity(0, ex.exerciseId, i, j) } }
    return volumeLiftedKg(done) { countsVolume(exercise(it)) }
}

// ---- Assisted ----

/** On an assisted machine the weight is help: less of it is the stronger lift. */
val ExerciseEntity.isAssisted get() = equipment == Equipment.ASSISTED_BODYWEIGHT

/**
 * The load your muscles moved in a set: the weight, or for assisted lifts your body weight less
 * the assistance. Null for an assisted set when there's no body weight to go on.
 */
fun movedKg(weightKg: Double?, assisted: Boolean, bodyKg: Double?): Double? =
    if (!assisted) weightKg ?: 0.0 else bodyKg?.let { (it - (weightKg ?: 0.0)).coerceAtLeast(0.0) }

/** [movedKg] of this set; also null for plates whose weight isn't known. */
fun SetEntity.movedKg(assisted: Boolean, bodyKg: Double?): Double? =
    if (machineId != null && weightKg == null) null else movedKg(weightKg, assisted, bodyKg)

/** Est. 1RM of [movedKg]; 0 for an assisted set without a body weight, or plates of unknown weight. */
fun SetEntity.strengthKg(assisted: Boolean, bodyKg: Double?): Double =
    movedKg(assisted, bodyKg)?.let { estimatedOneRepMax(it, straightReps) } ?: 0.0

/**
 * The matching set from last time: warm-ups pair with warm-ups and working sets with working
 * sets, so adding or deleting a warm-up doesn't shift the comparison.
 */
fun previousFor(ex: SessionExercise, index: Int, previous: List<SetEntity>?): SetEntity? {
    previous ?: return null
    val warm = ex.sets[index].type == SetType.WARMUP
    val ordinal = ex.sets.take(index).count { (it.type == SetType.WARMUP) == warm }
    return previous.filter { (it.type == SetType.WARMUP) == warm }.getOrNull(ordinal)
}

/**
 * What a blank set should default to: the same set from last time, else the set above it.
 */
fun hintFor(ex: SessionExercise, index: Int, previous: List<SetEntity>?): SessionSet? {
    previousFor(ex, index, previous)?.let {
        return it.numbers()
    }
    return ex.sets.take(index).lastOrNull { it.load != null || it.reps != null || it.seconds != null || it.distanceKm != null }
}

// ---- Targets ----

/**
 * A rep range to work in, and how much weight to add once every working set reaches the top of
 * it. Set per exercise by the user.
 */
data class RepTarget(val min: Int, val max: Int, val incrementKg: Double)

fun defaultIncrementKg(equipment: Equipment, unit: WeightUnit): Double = when (unit) {
    WeightUnit.LB -> 5.0 / WeightUnit.LB.perKg
    WeightUnit.PLATES -> 1.0
    WeightUnit.KG -> if (equipment == Equipment.KETTLEBELL) 4.0 else 2.5
}

/** Pass [WeightUnit.PLATES] for sets on a machine: they go up a plate at a time, whatever the exercise adds in kg. */
fun ExerciseEntity.repTarget(unit: WeightUnit): RepTarget? {
    if (tracking != TrackingType.WEIGHT_REPS && tracking != TrackingType.REPS) return null
    val min = repMin ?: return null
    val max = repMax ?: return null
    return RepTarget(min, max.coerceAtLeast(min), incrementKg?.takeIf { unit != WeightUnit.PLATES } ?: defaultIncrementKg(equipment, unit))
}

internal fun SetType.isWorking() = this == SetType.NORMAL || this == SetType.FAILURE

/** True when every working set last time reached the top of the range, so the weight goes up. */
fun readyToProgress(previous: List<SetEntity>?, target: RepTarget): Boolean {
    val working = previous.orEmpty().filter { it.type.isWorking() }
    return working.isNotEmpty() && working.all { it.straightReps >= target.max }
}

/** What a working set aimed for and what it got: reps (or seconds), and the load they were at. */
private data class Attempt(val goal: Int?, val got: Int, val goalLoad: Double? = null, val gotLoad: Double? = null)

private fun SetEntity.attempt(t: TrackingType) = toSessionSet(0).attempt(t)

private fun SessionSet.attempt(t: TrackingType) =
    if (t == TrackingType.DURATION) Attempt(goal, seconds ?: 0) else Attempt(goal, straightReps ?: 0, goalPlates ?: goalKg, load)

/**
 * True when every working set that aimed for something got there, at the weight it aimed for or
 * heavier (lighter, when [assisted]: the weight is help).
 */
private fun metGoals(attempts: List<Attempt>, assisted: Boolean): Boolean {
    val aimed = attempts.filter { it.goal != null }
    return aimed.isNotEmpty() && aimed.all { a ->
        val got = a.gotLoad ?: 0.0
        val heavyEnough = a.goalLoad == null || if (assisted) got <= a.goalLoad + 1e-6 else got >= a.goalLoad - 1e-6
        a.got >= a.goal!! && heavyEnough
    }
}

private fun ExerciseEntity.goalTracked() = tracking != TrackingType.DISTANCE_DURATION

/**
 * Whether last time earned a step up: every working set reached the top of the rep range or,
 * without a range, the goal it set out with (see [SessionSet.goal]). Stays true until a session
 * falls short again, which the first one at a heavier weight or longer goal usually does.
 *
 * Workouts logged before goals were recorded have none; for those, last time is held against what
 * [planned] (today's sets, as the template filled them) aims for, set by set.
 */
fun readyToProgress(previous: List<SetEntity>?, info: ExerciseEntity?, unit: WeightUnit, planned: List<SessionSet>? = null): Boolean {
    if (info == null || !info.goalTracked()) return false
    info.repTarget(unit)?.let { return readyToProgress(previous, it) }
    val working = previous.orEmpty().filter { it.type.isWorking() }
    val assisted = info.equipment == Equipment.ASSISTED_BODYWEIGHT
    if (working.any { it.goal != null } || planned == null) return metGoals(working.map { it.attempt(info.tracking) }, assisted)
    val plan = planned.filter { it.type.isWorking() }
    return working.size >= plan.size && metGoals(
        working.zip(plan) { done, aim -> done.copy(goal = aim.goal, goalKg = aim.goalKg, goalPlates = aim.goalPlates).attempt(info.tracking) }, assisted,
    )
}

/** [readyToProgress] for the workout in progress, once every working set of the exercise is ticked. */
fun readyNextTime(ex: SessionExercise, info: ExerciseEntity?, unit: WeightUnit): Boolean {
    if (info == null || !info.goalTracked()) return false
    val working = ex.sets.filter { it.type.isWorking() }
    if (working.isEmpty() || working.any { !it.done }) return false
    info.repTarget(unit)?.let { target -> return working.all { (it.straightReps ?: 0) >= target.max } }
    return metGoals(working.map { it.attempt(info.tracking) }, info.equipment == Equipment.ASSISTED_BODYWEIGHT)
}

/** Records what each unticked set starts the workout aiming for, from the numbers already in it. */
fun Session.withGoals(tracking: (Long) -> TrackingType?): Session = copy(exercises = exercises.map { ex ->
    val t = tracking(ex.exerciseId)
    ex.copy(sets = ex.sets.map { set ->
        if (set.done || set.goal != null) return@map set
        val goal = when (t) {
            TrackingType.WEIGHT_REPS, TrackingType.REPS -> set.reps
            TrackingType.DURATION -> set.seconds
            else -> null
        }?.takeIf { it > 0 }
        val weighed = goal != null && t == TrackingType.WEIGHT_REPS
        set.copy(goal = goal, goalKg = set.weightKg.takeIf { weighed }, goalPlates = set.plates.takeIf { weighed })
    })
})

/**
 * For exercises swapped in mid-workout ([keys]): each unticked set aims for what the new exercise did
 * last time ([previous]), since the numbers in it may still be the old exercise's. No history, no goal.
 */
fun Session.withGoalsFromLastTime(keys: Set<Long>, tracking: (Long) -> TrackingType?, previous: (SessionExercise) -> List<SetEntity>?): Session {
    if (keys.isEmpty()) return this
    return copy(exercises = exercises.map { ex ->
        if (ex.key !in keys) return@map ex
        val last = previous(ex)
        val t = tracking(ex.exerciseId)
        ex.copy(sets = ex.sets.mapIndexed { i, set ->
            val p = previousFor(ex, i, last)
            if (set.done || p == null) return@mapIndexed set
            val goal = when (t) {
                TrackingType.WEIGHT_REPS, TrackingType.REPS -> p.straightReps
                TrackingType.DURATION -> p.seconds
                else -> null
            }?.takeIf { it > 0 }
            val weighed = goal != null && t == TrackingType.WEIGHT_REPS
            set.copy(goal = goal, goalKg = p.weightKg.takeIf { weighed && p.machineId == null }, goalPlates = p.plates.takeIf { weighed })
        })
    })
}

/** Reported this many reps in reserve or more on every working set: it was easy, so progress faster. */
private const val EASY_RIR = 3

private fun List<SetEntity>.allEasy() = isNotEmpty() && all { (it.rir ?: -1) >= EASY_RIR }

/**
 * Double progression: keep the weight and add a rep each session until every working set reaches
 * the top of the range, then add [RepTarget.incrementKg] (take it off, for assisted exercises)
 * and start again from the bottom. Rest-paused reps count toward the next target but not toward
 * progressing, so the weight stays until the whole range is done without pausing. Warm-ups and drop sets have no target. When every working set
 * was reported as easy ([EASY_RIR]+ reps in reserve), the jump is doubled: two reps, or two
 * increments.
 */
fun targetFor(ex: SessionExercise, index: Int, previous: List<SetEntity>?, info: ExerciseEntity?, unit: WeightUnit): SessionSet? {
    val target = info?.repTarget(unit) ?: return null
    if (!ex.sets[index].type.isWorking()) return null
    val working = previous.orEmpty().filter { it.type.isWorking() }
    val prev = previousFor(ex, index, previous)?.takeIf { it.type.isWorking() } ?: working.lastOrNull() ?: return null
    val ready = readyToProgress(previous, target)
    val step = if (working.allEasy()) 2 else 1
    val reps = if (ready) target.min else ((prev.reps ?: 0) + step).coerceIn(target.min, target.max)
    return when (info.tracking) {
        TrackingType.WEIGHT_REPS -> {
            val w = prev.load ?: return null
            val load = when {
                !ready -> w
                info.equipment == Equipment.ASSISTED_BODYWEIGHT -> (w - step * target.incrementKg).coerceAtLeast(0.0)
                else -> w + step * target.incrementKg
            }
            if (prev.machineId != null) SessionSet(key = 0, plates = load, reps = reps) else SessionSet(key = 0, weightKg = load, reps = reps)
        }
        // No weight to add, so bodyweight sets just climb to the top of the range.
        TrackingType.REPS -> SessionSet(key = 0, reps = if (ready) target.max else reps)
        else -> null
    }
}

/**
 * Blanks working sets that still hold the numbers a template started them with, for exercises
 * where [targeted] is true, so their targets show instead of stale template values.
 */
fun Session.clearForTargets(original: Session, targeted: (Long) -> Boolean): Session {
    val before = original.exercises.flatMap { it.sets }.associateBy { it.key }
    return copy(exercises = exercises.map { ex ->
        if (!targeted(ex.exerciseId)) return@map ex
        ex.copy(sets = ex.sets.map { set ->
            val o = before[set.key]
            if (set.done || !set.type.isWorking() || o == null || o.load != set.load || o.reps != set.reps) set
            else set.copy(weightKg = null, plates = null, reps = null)
        })
    })
}

/** What a blank set suggests: its target if the exercise has one, else last time's values. */
fun suggestionFor(ex: SessionExercise, index: Int, previous: List<SetEntity>?, info: ExerciseEntity?, unit: WeightUnit): SessionSet? =
    targetFor(ex, index, previous, info, unit) ?: hintFor(ex, index, previous)

/** A set with no weight, reps, time or distance: nothing worth saving. */
val SessionSet.isBlank: Boolean get() = load == null && reps == null && seconds == null && distanceKm == null

fun SessionSet.applyHint(hint: SessionSet?): SessionSet = if (hint == null) this else copy(
    weightKg = weightKg ?: hint.weightKg,
    plates = plates ?: hint.plates,
    reps = reps ?: hint.reps,
    seconds = seconds ?: hint.seconds,
    distanceKm = distanceKm ?: hint.distanceKm,
)

// ---- Effort ----

/** Effort is asked for exercises measured in reps; time and distance have no "reps left". */
fun tracksEffort(info: ExerciseEntity?) = info?.tracking == TrackingType.WEIGHT_REPS || info?.tracking == TrackingType.REPS

/**
 * A guess at reps in reserve, to suggest before the lifter answers: the reps your best est. 1RM
 * says you could do at this weight (inverse Epley), minus what you did. Bodyweight sets compare
 * against your best set's reps. Null when there's nothing to go on.
 */
fun estimateRir(set: SessionSet, info: ExerciseEntity?, bests: Bests?): Int? {
    val reps = set.reps?.takeIf { it > 0 } ?: return null
    if (bests == null || info == null) return null
    return when (info.tracking) {
        TrackingType.WEIGHT_REPS -> {
            if (info.equipment == Equipment.ASSISTED_BODYWEIGHT) return null
            val w = set.load?.takeIf { it > 0 } ?: return null
            if (bests.oneRm <= 0) return null
            val possible = if (w >= bests.oneRm) 1.0 else 30 * (bests.oneRm / w - 1)
            Math.round(possible - reps).toInt().coerceIn(0, RIR_MAX)
        }
        TrackingType.REPS -> if (bests.reps <= 0) null else (bests.reps - reps).coerceIn(0, RIR_MAX)
        else -> null
    }
}

/** Est. 1RM counting the reps left in reserve, so an easy 8 rates above a grinding 8. */
fun effortOneRepMax(weightKg: Double, reps: Int, rir: Int?): Double = estimatedOneRepMax(weightKg, reps + (rir ?: 0))

// ---- Records ----

/** The best of one exercise's sets, on one machine or in kg: loads are in plates or kg to match (see [SetEntity.load]). */
data class Bests(
    val weight: Double = 0.0,
    /** Least assistance on a set with reps, for assisted lifts; null when none was weighed. */
    val assist: Double? = null,
    val oneRm: Double = 0.0,
    val volume: Double = 0.0,
    val reps: Int = 0,
    val seconds: Int = 0,
    val distance: Double = 0.0,
)

private fun counts(type: SetType) = type != SetType.WARMUP

/** A record needs to beat the old best by more than float noise. */
private fun beatsBest(value: Double, best: Double) = value > best + 1e-9

/** The least assistance among sets with reps and a weight typed in. */
private fun List<SessionSet>.leastAssist(): Double? = filter { (it.reps ?: 0) > 0 }.mapNotNull { it.load }.minOrNull()

fun bestsOf(sets: List<SetEntity>): Bests = Bests().with(sets.map { it.toSessionSet(0) })

/** A saved set as a finished [SessionSet] with the given [key]. */
fun SetEntity.toSessionSet(key: Long = Keys.next()) = SessionSet(
    key = key, type = type, weightKg = weightKg.takeIf { machineId == null }, plates = plates.takeIf { machineId != null },
    reps = reps, seconds = seconds, distanceKm = distanceKm,
    done = true, prMask = prMask, rir = rir, pauseReps = pauseReps, goal = goal, goalKg = goalKg, goalPlates = goalPlates,
)

/** Just what was lifted, as a blank set's suggestion: with rest-pauses, the reps before the first, since that's what was done straight. */
fun SetEntity.numbers() = toSessionSet(0).let { SessionSet(key = 0, weightKg = it.weightKg, plates = it.plates, reps = it.straightReps, seconds = it.seconds, distanceKm = it.distanceKm) }

/**
 * This set as a row of [workoutId]'s [exerciseIndex]th exercise, taking the exercise-level fields
 * alongside. On a machine its kg come from [plateKg], what one plate weighs there, if known.
 */
fun SessionSet.toSetEntity(
    workoutId: Long, exerciseId: Long, exerciseIndex: Int, setIndex: Int,
    supersetId: Int? = null, exerciseNote: String = "", restSeconds: Int? = null, progressionId: Long? = null,
    machineId: Long? = null, plateKg: Double? = null,
) = SetEntity(
    id = savedId ?: 0, workoutId = workoutId, exerciseId = exerciseId, exerciseIndex = exerciseIndex, setIndex = setIndex,
    type = type, weightKg = if (machineId == null) weightKg else plateKg?.let { kg -> plates?.times(kg) },
    reps = reps, seconds = seconds, distanceKm = distanceKm,
    prMask = prMask, supersetId = supersetId, exerciseNote = exerciseNote, restSeconds = restSeconds,
    rir = rir, pauseReps = pauseReps, goal = goal, goalKg = goalKg, progressionId = progressionId,
    machineId = machineId, plates = plates.takeIf { machineId != null }, goalPlates = goalPlates.takeIf { machineId != null },
)

/**
 * Marks the single best done set per record type when it beats [previous]. Rep and 1RM records go
 * by reps before any rest-pause; volume counts them all. With no history at
 * all there is nothing to beat, so a first-ever session sets no records.
 *
 * [assisted] lifts have two records instead of weight, 1RM and volume: least assistance (on a set
 * with reps) and most reps.
 */
fun computePrMasks(sets: List<SessionSet>, tracking: TrackingType, previous: Bests?, assisted: Boolean = false): List<SessionSet> {
    val masks = mutableMapOf<Long, Int>()
    if (previous != null) {
        val candidates = sets.filter { it.done && counts(it.type) }
        fun mark(bit: Int, value: (SessionSet) -> Double, prev: Double) {
            val best = candidates.maxByOrNull(value) ?: return
            if (beatsBest(value(best), prev)) masks[best.key] = (masks[best.key] ?: 0) or bit
        }
        when {
            tracking == TrackingType.WEIGHT_REPS && assisted -> {
                val least = candidates.filter { (it.reps ?: 0) > 0 && it.load != null }.minByOrNull { it.load!! }
                if (least != null && (previous.assist == null || beatsBest(previous.assist, least.load!!))) {
                    masks[least.key] = (masks[least.key] ?: 0) or Pr.ASSIST
                }
                mark(Pr.REPS, { (it.straightReps ?: 0).toDouble() }, previous.reps.toDouble())
            }
            tracking == TrackingType.WEIGHT_REPS -> {
                mark(Pr.WEIGHT, { if ((it.reps ?: 0) > 0) it.load ?: 0.0 else 0.0 }, previous.weight)
                mark(Pr.ONE_RM, { estimatedOneRepMax(it.load ?: 0.0, it.straightReps ?: 0) }, previous.oneRm)
                mark(Pr.VOLUME, { (it.load ?: 0.0) * (it.reps ?: 0) }, previous.volume)
            }
            tracking == TrackingType.REPS -> mark(Pr.REPS, { (it.straightReps ?: 0).toDouble() }, previous.reps.toDouble())
            tracking == TrackingType.DURATION -> mark(Pr.DURATION, { (it.seconds ?: 0).toDouble() }, previous.seconds.toDouble())
            tracking == TrackingType.DISTANCE_DURATION -> mark(Pr.DISTANCE, { it.distanceKm ?: 0.0 }, previous.distance)
        }
    }
    return sets.map { it.copy(prMask = masks[it.key] ?: 0) }
}

/**
 * Recalculates the record trophies across one exercise's whole history (on one machine, or in kg), oldest first, so fixing
 * or deleting an old workout moves the trophies on later ones too. Returns only the sets whose
 * trophies changed.
 */
fun recomputePrMasks(rows: List<SetWithWorkout>, tracking: TrackingType, assisted: Boolean = false): List<SetEntity> {
    val history = mutableListOf<SetEntity>()
    val changed = mutableListOf<SetEntity>()
    rows.groupBy { it.set.workoutId }.values
        .sortedWith(compareBy({ it.first().startedAt }, { it.first().set.workoutId }))
        .forEach { workout ->
            val bests = if (history.isEmpty()) null else bestsOf(history)
            workout.map { it.set }.groupBy { it.exerciseIndex }.toSortedMap().values.forEach { group ->
                val sets = group.sortedBy { it.setIndex }
                val session = sets.map { it.toSessionSet(it.id) }
                computePrMasks(session, tracking, bests, assisted).zip(sets).forEach { (marked, s) ->
                    if (marked.prMask != s.prMask) changed += s.copy(prMask = marked.prMask)
                }
            }
            history += workout.map { it.set }
        }
    return changed
}

/** [this] raised by the done working sets in [sets] (a workout in progress, or saved history). */
private fun Bests.with(sets: List<SessionSet>): Bests {
    val working = sets.filter { it.done && counts(it.type) }
    return Bests(
        weight = maxOf(weight, working.filter { (it.reps ?: 0) > 0 }.maxOfOrNull { it.load ?: 0.0 } ?: 0.0),
        assist = listOfNotNull(assist, working.leastAssist()).minOrNull(),
        oneRm = maxOf(oneRm, working.maxOfOrNull { estimatedOneRepMax(it.load ?: 0.0, it.straightReps ?: 0) } ?: 0.0),
        volume = maxOf(volume, working.maxOfOrNull { (it.load ?: 0.0) * (it.reps ?: 0) } ?: 0.0),
        reps = maxOf(reps, working.maxOfOrNull { it.straightReps ?: 0 } ?: 0),
        seconds = maxOf(seconds, working.maxOfOrNull { it.seconds ?: 0 } ?: 0),
        distance = maxOf(distance, working.maxOfOrNull { it.distanceKm ?: 0.0 } ?: 0.0),
    )
}

enum class RecordChance { NOW, ONE_MORE_REP }

/**
 * Whether an unticked set would set a record at the numbers it shows (what's typed, else its
 * target or last time's), or with one more rep. Measured against [bests] from before the workout
 * plus the sets already ticked today. Null when it wouldn't, or there's no history to beat.
 */
fun recordChance(ex: SessionExercise, index: Int, hint: SessionSet?, tracking: TrackingType, bests: Bests?, assisted: Boolean = false): RecordChance? {
    val set = ex.sets[index]
    if (set.done || !counts(set.type) || bests == null) return null
    val b = bests.with(ex.sets)
    val reps = set.straightReps ?: hint?.reps ?: return null
    if (reps <= 0) return null
    val typed = set.load ?: hint?.load
    val w = typed ?: 0.0
    fun beats(r: Int) = when {
        tracking == TrackingType.WEIGHT_REPS && assisted -> (typed != null && (b.assist == null || beatsBest(b.assist, typed))) || r > b.reps
        tracking == TrackingType.WEIGHT_REPS -> w > 0 && (beatsBest(w, b.weight) || beatsBest(estimatedOneRepMax(w, r), b.oneRm) || beatsBest(w * r, b.volume))
        tracking == TrackingType.REPS -> r > b.reps
        else -> false
    }
    return when {
        beats(reps) -> RecordChance.NOW
        beats(reps + 1) -> RecordChance.ONE_MORE_REP
        else -> null
    }
}

/**
 * The best set for each rep count from 1 to 12, among those that reached it before any rest-pause:
 * the heaviest, or with the least assistance on [assisted] lifts. Copied in cloud/web/src/stats.ts;
 * cloud/test/shared-cases.json holds both to the same answers.
 */
fun <T> repRecords(sets: List<T>, assisted: Boolean, set: (T) -> SetEntity): Map<Int, T> = (1..12).mapNotNull { reps ->
    val reached = sets.filter { set(it).straightReps >= reps && set(it).load != null }
    val best = if (assisted) reached.minByOrNull { set(it).load!! } else reached.maxByOrNull { set(it).load!! }?.takeIf { set(it).load!! > 0 }
    best?.let { reps to it }
}.toMap()

// ---- Rest-pause ----

/** Whether a set's reps can be split by rest-pauses: rep-counted working sets. */
fun canRestPause(set: SessionSet, tracking: TrackingType) =
    set.type != SetType.WARMUP && (tracking == TrackingType.WEIGHT_REPS || tracking == TrackingType.REPS)

/**
 * The reps working sets aim for, to offer finishing a short one with a rest-pause: the most that
 * any of them suggests through [suggest], or did last time ([previous]), rest-pauses included. A later set's own suggestion is often lower (last
 * time's tailed off, or there was no such set and it copies the one above), but you're still
 * going for the same reps.
 */
fun pauseGoal(ex: SessionExercise, previous: List<SetEntity>?, suggest: (Int) -> SessionSet?): Int? =
    ex.sets.indices.filter { ex.sets[it].type.isWorking() }.flatMap { listOfNotNull(suggest(it)?.reps, previousFor(ex, it, previous)?.reps) }.maxOrNull()

/** Whether a ticked set should offer finishing it with a rest-pause: a working set short of [goal]. */
fun offersPause(set: SessionSet, goal: Int?): Boolean =
    set.done && set.type.isWorking() && set.pauseReps.isEmpty() && goal != null && (set.reps ?: 0) in 1 until goal

/**
 * Adds a rest-pause after the set's last mini-set, starting at the reps still needed to reach
 * [goal] (what the set was aiming for), else one.
 */
fun SessionSet.addPause(goal: Int?): SessionSet {
    val done = reps ?: 0
    val next = goal?.let { it - done }?.takeIf { it > 0 } ?: 1
    return copy(reps = done + next, pauseReps = pauseReps + next)
}

/** Sets the [index]th rest-pause's reps, or removes it when [value] is below one. */
fun SessionSet.setPause(index: Int, value: Int): SessionSet {
    val old = pauseReps.getOrNull(index) ?: return this
    val pauses = if (value < 1) pauseReps.filterIndexed { i, _ -> i != index } else pauseReps.toMutableList().also { it[index] = value }
    return copy(reps = reps?.let { it - old + value.coerceAtLeast(0) }, pauseReps = pauses)
}

/** Sets the reps before the first rest-pause, keeping the ones after it. */
fun SessionSet.withStraightReps(value: Int?): SessionSet =
    copy(reps = value?.let { it + pauseReps.sum() })

/**
 * Done sets that finished, with no rest-pause, the reps that needed one last time at the same
 * weight or less: the goal of rest-pausing. Paired by the same set from last time.
 */
fun pauseFreeWins(ex: SessionExercise, previous: List<SetEntity>?): List<SessionSet> =
    ex.sets.filterIndexed { i, set ->
        if (!set.done || set.pauseReps.isNotEmpty() || set.type == SetType.WARMUP) return@filterIndexed false
        val prev = previousFor(ex, i, previous) ?: return@filterIndexed false
        prev.pauseReps.isNotEmpty() && (set.reps ?: 0) >= (prev.reps ?: 0) && (set.load ?: 0.0) >= (prev.load ?: 0.0) - 1e-9
    }

// ---- Typos ----

enum class SuspectField { WEIGHT, REPS, TIME, DISTANCE }

/** A ticked set whose [field] is far beyond your [best], likely a slip of the keyboard. */
data class Suspect(val exercise: SessionExercise, val set: SessionSet, val field: SuspectField, val best: Double)

/** With no history to compare against, only the absurd is flagged. */
private const val ABSURD_KG = 500.0
private const val ABSURD_PLATES = 60.0
private const val ABSURD_REPS = 150

/**
 * Ticked sets that look like typos: an extra digit or a lost decimal point (225 kg for 22.5, 100
 * reps for 10). A real jump is rarely 75% over your best weight or 2.5× your best reps in one
 * session, so these get checked before a bad number becomes a record nothing can beat.
 */
fun suspiciousSets(session: Session, bests: Map<Long, Bests>, info: (Long) -> ExerciseEntity?): List<Suspect> =
    session.exercises.flatMap { ex ->
        val e = info(ex.exerciseId) ?: return@flatMap emptyList()
        val b = bests.of(ex)
        val absurd = if (ex.machineId != null) ABSURD_PLATES else ABSURD_KG
        ex.sets.filter { it.done }.mapNotNull { s ->
            val weight = s.load ?: 0.0
            val reps = s.reps ?: 0
            val seconds = s.seconds ?: 0
            val distance = s.distanceKm ?: 0.0
            fun far(value: Double, best: Double, ratio: Double, margin: Double) = best > 0 && value >= best * ratio && value - best >= margin
            when {
                e.tracking == TrackingType.WEIGHT_REPS && e.equipment != Equipment.ASSISTED_BODYWEIGHT &&
                    (if (b == null) weight > absurd else far(weight, b.weight, 1.75, 10.0)) ->
                    Suspect(ex, s, SuspectField.WEIGHT, b?.weight ?: 0.0)
                (e.tracking == TrackingType.WEIGHT_REPS || e.tracking == TrackingType.REPS) &&
                    (if (b == null) reps > ABSURD_REPS else far(reps.toDouble(), b.reps.toDouble(), 2.5, 10.0)) ->
                    Suspect(ex, s, SuspectField.REPS, b?.reps?.toDouble() ?: 0.0)
                e.tracking == TrackingType.DURATION || e.tracking == TrackingType.DISTANCE_DURATION ->
                    when {
                        b != null && far(seconds.toDouble(), b.seconds.toDouble(), 3.0, 600.0) -> Suspect(ex, s, SuspectField.TIME, b.seconds.toDouble())
                        b != null && far(distance, b.distance, 3.0, 5.0) -> Suspect(ex, s, SuspectField.DISTANCE, b.distance)
                        else -> null
                    }
                else -> null
            }
        }
    }

// ---- Timing ----

/** Gap after the last set beyond which the workout counts as forgotten rather than still going. */
const val FORGOTTEN_AFTER_MS = 10 * 60_000L

/** When the running pause began, or null while the workout is going. */
val Session.pausedSince: Long? get() = pauses.lastOrNull()?.takeIf { it.to == null }?.from
val Session.isPaused: Boolean get() = pausedSince != null

/** Milliseconds spent paused between [from] and [until]; a running pause counts up to [until]. */
fun Session.pausedMillis(until: Long, from: Long = startedAt): Long =
    pauses.sumOf { ((it.to ?: until).coerceAtMost(until) - it.from.coerceAtLeast(from)).coerceAtLeast(0) }

/** The workout's duration so far, without its pauses. */
fun Session.elapsedMillis(now: Long): Long = (now - startedAt - pausedMillis(now)).coerceAtLeast(0)

/** Pauses the workout. A rest ends, since the pause is one, and a running set timer pauses too. */
fun Session.paused(now: Long): Session = if (isPaused) this else copy(
    pauses = pauses + WorkoutPause(now.coerceAtLeast(startedAt)),
    restEndsAt = null,
    setTimer = setTimer?.pausedAt(now),
)

/** Carries on after a pause. A set timer stays paused, to give you time to get back into position. */
fun Session.resumed(now: Long): Session {
    val since = pausedSince ?: return this
    return copy(pauses = pauses.dropLast(1) + WorkoutPause(since, now.coerceAtLeast(since)))
}

/** When the last set was ticked or the workout last resumed, or the start if neither has happened. */
fun Session.lastActivityAt(): Long =
    (exercises.flatMap { it.sets }.mapNotNull { it.doneAt } + pauses.mapNotNull { it.to }).maxOrNull()?.coerceAtLeast(startedAt) ?: startedAt

/**
 * When the workout really ended. Once every set is ticked it ended with the last one, however late
 * it's finished. Otherwise, finishing long after the last set (the app was left open) ends it
 * one rest after that set instead, so duration and Health Connect aren't padded with the drive
 * home. A finish within [FORGOTTEN_AFTER_MS] keeps the current time, so a cooldown still counts.
 * Time paused doesn't count as time since the last set, and finishing while paused ends it at the pause.
 */
fun Session.realEnd(now: Long, restSeconds: (SessionExercise) -> Int): Long {
    val stopped = pausedSince?.coerceAtMost(now) ?: now
    val all = exercises.flatMap { it.sets }
    if (all.isNotEmpty() && all.all { it.done && it.doneAt != null }) {
        return all.maxOf { it.doneAt!! }.coerceAtMost(stopped).coerceAtLeast(startedAt)
    }
    var last: Pair<Long, SessionExercise>? = null
    exercises.forEach { ex ->
        ex.sets.forEach { s -> if (s.done && s.doneAt != null && s.doneAt > (last?.first ?: 0)) last = s.doneAt to ex }
    }
    val (lastSet, ex) = last ?: return stopped
    if (stopped - lastSet - pausedMillis(stopped, from = lastSet) <= FORGOTTEN_AFTER_MS) return stopped
    return (lastSet + restSeconds(ex).coerceIn(0, 300) * 1000L).coerceAtMost(stopped).coerceAtLeast(startedAt)
}

// ---- Naming a workout by what was trained ----

/** The names an empty workout starts with (see `defaultWorkoutName`), which [namedByTraining] replaces. */
val DefaultWorkoutNames = listOf("Morning Workout", "Afternoon Workout", "Evening Workout", "Night Workout", "Workout")

private val UpperBody = setOf(BodyPart.CHEST, BodyPart.BACK, BodyPart.SHOULDERS, BodyPart.ARMS)

/**
 * A name for a workout from the body parts of its working sets, one entry per set: the parts with
 * at least a fifth of the sets, most sets first, as "Back & Arms" or "Chest, Shoulders & Arms".
 * All four upper-body parts make "Upper Body", and four or more parts in all make "Full Body".
 * Cardio and Other only name a workout that's all cardio or other. Null with no sets.
 */
fun trainedName(setParts: List<BodyPart>): String? {
    if (setParts.isEmpty()) return null
    val lifting = setParts.filter { it != BodyPart.CARDIO && it != BodyPart.OTHER }
    if (lifting.isEmpty()) return if (BodyPart.CARDIO in setParts) "Cardio" else null
    val counts = lifting.groupingBy { it }.eachCount()
    val main = counts.filter { it.value * 5 >= lifting.size }.entries
        .sortedWith(compareByDescending<Map.Entry<BodyPart, Int>> { it.value }.thenBy { it.key.ordinal })
        .map { it.key }
    return when {
        // Spread so evenly over six or more parts that none has a fifth.
        main.isEmpty() -> "Full Body"
        main == listOf(BodyPart.FULL_BODY) -> "Full Body"
        main.size >= 4 && main.toSet() == UpperBody -> "Upper Body"
        main.size >= 4 -> "Full Body"
        main.size == 1 -> main.single().label
        else -> main.dropLast(1).joinToString(", ") { it.label } + " & " + main.last().label
    }
}

/**
 * A finished empty workout (not from a template) still called by its default name gets named by
 * what you trained instead, like "Back & Arms". Warm-ups and unticked sets don't count.
 */
fun Session.namedByTraining(bodyPart: (exerciseId: Long) -> BodyPart?): Session {
    if (templateId != null) return this
    if (DefaultWorkoutNames.none { it.equals(name.trim(), ignoreCase = true) } && name.isNotBlank()) return this
    val parts = exercises.flatMap { ex ->
        val part = bodyPart(ex.exerciseId) ?: return@flatMap emptyList()
        ex.sets.filter { it.done && !it.isBlank && it.type != SetType.WARMUP }.map { part }
    }
    return trainedName(parts)?.let { copy(name = it) } ?: this
}
