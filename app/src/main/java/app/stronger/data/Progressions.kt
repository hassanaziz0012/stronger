package app.stronger.data

/**
 * Progressions: an exercise's ordered steps, easiest first. You're on one step at a time
 * ([ExerciseEntity.currentProgressionId]); every logged set records its step, and history, records
 * and targets only compare sets at the same step, so a fresh, harder step starts its own records
 * instead of looking like a collapse.
 */

/** The steps you can pick, easiest first: archived ones are left out. */
fun List<ProgressionEntity>.active(): List<ProgressionEntity> = filter { !it.isArchived }.sortedBy { it.position }

/** The step after [currentId] among [steps], or null when it's the last (or unknown). */
fun nextStep(steps: List<ProgressionEntity>, currentId: Long?): ProgressionEntity? {
    val list = steps.active()
    val i = list.indexOfFirst { it.id == currentId }
    return if (i < 0) null else list.getOrNull(i + 1)
}

/** What [goal] counts for this tracking: reps, or seconds for timed exercises. Null where steps have no goals. */
private fun SetEntity.stepValue(t: TrackingType): Int? = when (t) {
    TrackingType.WEIGHT_REPS, TrackingType.REPS -> straightReps
    TrackingType.DURATION -> seconds ?: 0
    TrackingType.DISTANCE_DURATION -> null
}

private fun SessionSet.stepValue(t: TrackingType): Int? = when (t) {
    TrackingType.WEIGHT_REPS, TrackingType.REPS -> straightReps ?: 0
    TrackingType.DURATION -> seconds ?: 0
    TrackingType.DISTANCE_DURATION -> null
}

private fun SetType.working() = this == SetType.NORMAL || this == SetType.FAILURE

/** True when every working set in [sets] (last time at [step]) reached the step's advance goal. */
fun readyForNextStep(sets: List<SetEntity>?, step: ProgressionEntity?, tracking: TrackingType): Boolean {
    val goal = step?.advanceGoal?.takeIf { it > 0 } ?: return false
    val working = sets.orEmpty().filter { it.type.working() && it.progressionId == step.id }
    return working.isNotEmpty() && working.all { (it.stepValue(tracking) ?: return false) >= goal }
}

/** [readyForNextStep] for an exercise in a live workout, once every working set is ticked. */
fun readyForNextStepNow(ex: SessionExercise, step: ProgressionEntity?, tracking: TrackingType): Boolean {
    val goal = step?.advanceGoal?.takeIf { it > 0 } ?: return false
    if (ex.progressionId != step.id) return false
    val working = ex.sets.filter { it.type.working() }
    return working.isNotEmpty() && working.all { it.done && (it.stepValue(tracking) ?: return false) >= goal }
}

/**
 * Fills each exercise's step from [current] (the exercise's current step) where it has none yet.
 * Exercises without progressions keep null.
 */
fun Session.withSteps(current: (exerciseId: Long) -> Long?): Session {
    if (exercises.none { it.progressionId == null && current(it.exerciseId) != null }) return this
    return copy(exercises = exercises.map { ex -> if (ex.progressionId != null) ex else ex.copy(progressionId = current(ex.exerciseId)) })
}

/** The step each exercise of the session is done at, for scoping its history; the first occurrence wins. */
fun Session.stepsByExercise(): Map<Long, Long?> =
    exercises.groupBy { it.exerciseId }.mapValues { (_, list) -> list.first().progressionId }

/**
 * A step with no history yet starts its blank, unticked working sets at its start goal (reps, or
 * seconds for timed exercises), so a new step opens at "1 s" rather than last step's numbers.
 */
fun Session.withStartGoals(
    step: (Long) -> ProgressionEntity?,
    tracking: (Long) -> TrackingType?,
    hasHistory: (exerciseId: Long) -> Boolean,
): Session = copy(exercises = exercises.map { ex ->
    val id = ex.progressionId ?: return@map ex
    val start = step(id)?.startGoal?.takeIf { it > 0 } ?: return@map ex
    if (hasHistory(ex.exerciseId)) return@map ex
    val t = tracking(ex.exerciseId) ?: return@map ex
    ex.copy(sets = ex.sets.map { s ->
        if (s.done || !s.type.working() || !s.isBlank) s
        else when (t) {
            TrackingType.DURATION -> s.copy(seconds = start)
            TrackingType.REPS, TrackingType.WEIGHT_REPS -> s.copy(reps = start)
            TrackingType.DISTANCE_DURATION -> s
        }
    })
})

/** "Inverted Knee Hang · One hand", or just the exercise name without a step. */
fun withStep(name: String, step: ProgressionEntity?): String = if (step == null) name else "$name · ${step.name}"

/** [withGoals] for just the exercises whose keys are in [keys]. */
fun Session.withGoalsFor(keys: Set<Long>, tracking: (Long) -> TrackingType?): Session {
    if (keys.isEmpty()) return this
    val goaled = withGoals(tracking).exercises.associateBy { it.key }
    return copy(exercises = exercises.map { ex -> if (ex.key in keys) goaled[ex.key] ?: ex else ex })
}
