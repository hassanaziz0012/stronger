package app.stronger.data

/**
 * Counting plates: on a machine whose plates have no weight written on them, sets are logged as a
 * number of plates ([SetEntity.plates]) on a named [MachineEntity]. Everything that compares sets
 * (last time's numbers, records, est. 1RM, targets, plateaus) goes by [SetEntity.load] and only looks
 * at one exercise on one machine at a time, or at its sets in kg, so the two are never held against
 * each other. Once you enter what a plate weighs, its sets also get a weight in kg and count towards
 * volume; records stay per machine.
 */

/** A value per exercise, kept apart per machine. As a plain map, by exercise id, it holds the sets in kg. */
class HistoryMap<T>(private val kg: Map<Long, T>, private val machines: Map<Pair<Long, Long>, T> = emptyMap()) : Map<Long, T> by kg {
    /** The value for [exerciseId] on [machineId], or in kg when that's null. */
    fun at(exerciseId: Long, machineId: Long?): T? = if (machineId == null) kg[exerciseId] else machines[exerciseId to machineId]

    // Two maps that differ only on a machine aren't equal, so a StateFlow passes the change on.
    override fun equals(other: Any?) = when (other) {
        is HistoryMap<*> -> kg == other.kg && machines == other.machines
        else -> machines.isEmpty() && kg == other
    }
    override fun hashCode() = kg.hashCode() + machines.hashCode()
    override fun toString() = "HistoryMap(kg=$kg, machines=$machines)"

    companion object {
        /** [rows] grouped by exercise and machine, each group made into a value by [make]. */
        fun <T> of(rows: List<SetWithWorkout>, make: (List<SetWithWorkout>) -> T): HistoryMap<T> {
            val (kg, plates) = rows.partition { it.set.machineId == null }
            return HistoryMap(
                kg.groupBy { it.set.exerciseId }.mapValues { make(it.value) },
                plates.groupBy { it.set.exerciseId to it.set.machineId!! }.mapValues { make(it.value) },
            )
        }
    }
}

/** What this map holds for [ex]: for its machine when it's done on one, else for its sets in kg. */
fun <T> Map<Long, T>.of(ex: SessionExercise): T? = on(ex.exerciseId, ex.machineId)

/** What this map holds for [exerciseId] on [machineId], or for its sets in kg when that's null. */
fun <T> Map<Long, T>.on(exerciseId: Long, machineId: Long?): T? =
    if (this is HistoryMap<T>) at(exerciseId, machineId) else if (machineId == null) this[exerciseId] else null

/** What this exercise's sets are counted in: plates on a machine, else [setting]. */
fun SessionExercise.loadUnit(setting: WeightUnit) = if (machineId != null) WeightUnit.PLATES else setting
fun SetEntity.loadUnit(setting: WeightUnit) = if (machineId != null) WeightUnit.PLATES else setting

/** Exercises that can be counted in plates on a machine. */
fun canCountPlates(info: ExerciseEntity?) = info != null && when (info.equipment) {
    Equipment.MACHINE, Equipment.CABLE, Equipment.ASSISTED_BODYWEIGHT, Equipment.OTHER -> true
    else -> false
}

/** The machine the next workout does this exercise on, or null for kg. */
val ExerciseEntity.machineInUse: Long? get() = currentMachineId?.takeIf { canCountPlates(this) }

/** Machines to pick from: archived ones are left out. */
fun List<MachineEntity>.active(): List<MachineEntity> = filter { !it.isArchived }

/**
 * This exercise on [machineId] (null: back to kg). Weights belong to the machine it was on, so they're
 * cleared and fill from this one's history instead; reps stay.
 */
fun SessionExercise.onMachine(machineId: Long?): SessionExercise =
    if (machineId == this.machineId) this
    else copy(machineId = machineId, sets = sets.map { it.copy(weightKg = null, plates = null, goal = null, goalKg = null, goalPlates = null, prMask = 0) })

/**
 * Switches exercise [key] to [machineId] during a workout. Sets already ticked were done where they
 * were done: they stay, and the rest carry on in a block of their own right after.
 */
fun Session.switchMachine(key: Long, machineId: Long?): Session {
    val ex = exercises.firstOrNull { it.key == key } ?: return this
    if (ex.machineId == machineId) return this
    val (done, left) = ex.sets.partition { it.done }
    if (done.isEmpty()) return updateExercise(key) { it.onMachine(machineId) }
    val rest = ex.copy(key = Keys.next(), sets = left.ifEmpty { listOf(SessionSet(key = Keys.next())) }).onMachine(machineId)
    return copy(exercises = exercises.flatMap { if (it.key == key) listOf(it.copy(sets = done), rest) else listOf(it) })
}

/**
 * Fixes which machine a past exercise was done on. The numbers stay as you see them: 7 typed as kg
 * (or lbs, going by [setting]) becomes 7 plates.
 */
fun SessionExercise.relabelledTo(machineId: Long?, setting: WeightUnit): SessionExercise {
    if (machineId == this.machineId) return this
    fun shown(kg: Double) = Math.round(kg * setting.perKg * 100) / 100.0
    return copy(machineId = machineId, sets = sets.map { s ->
        when {
            machineId == null -> s.copy(weightKg = s.plates?.div(setting.perKg), plates = null, goalKg = s.goalPlates?.div(setting.perKg), goalPlates = null)
            this.machineId == null -> s.copy(weightKg = null, plates = s.weightKg?.let(::shown), goalKg = null, goalPlates = s.goalKg?.let(::shown))
            else -> s
        }
    })
}

/** Puts the exercises whose keys are in [keys] on the machine each was last done on ([current], null: kg). */
fun Session.withMachines(keys: Set<Long>, current: (exerciseId: Long) -> Long?): Session {
    if (keys.isEmpty()) return this
    return copy(exercises = exercises.map { ex -> if (ex.key in keys && ex.sets.none { it.done }) ex.onMachine(current(ex.exerciseId)) else ex })
}

/** "Chest Press · Blue machine", or just the name without a machine. */
fun withMachine(name: String, machine: MachineEntity?): String = if (machine == null) name else "$name · ${machine.name}"
