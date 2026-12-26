package app.stronger.data

import app.stronger.health.HealthSync
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }

private const val RECORDS_VERSION = 1

/** Bump when [SeedExercises] gains exercises; existing installs then get the missing ones. */
const val SEED_VERSION = 1

/** Seeded exercises whose names (case-insensitive) aren't in [existingLowercase] yet. */
fun missingSeeds(existingLowercase: Set<String>, seeds: List<ExerciseEntity>): List<ExerciseEntity> =
    seeds.filter { it.name.lowercase() !in existingLowercase }

class Repository(private val db: AppDatabase, val settings: SettingsStore, private val health: HealthSync, scope: CoroutineScope) {
    private val exerciseDao = db.exercises()
    private val workoutDao = db.workouts()
    private val templateDao = db.templates()
    private val measurementDao = db.measurements()
    private val progressionDao = db.progressions()
    private val machineDao = db.machines()

    // ---- Exercises ----
    val exercises: Flow<List<ExerciseEntity>> = exerciseDao.observeAll()
    /** Including archived ones, for naming exercises in old workouts. */
    val exerciseIndex: Flow<Map<Long, ExerciseEntity>> = exerciseDao.observeEverything().map { list -> list.associateBy { it.id } }
    val exerciseUsage: Flow<List<ExerciseUsage>> = exerciseDao.observeUsage()
    fun exercise(id: Long) = exerciseDao.observe(id)
    suspend fun getExercise(id: Long) = exerciseDao.get(id)
    suspend fun createExercise(e: ExerciseEntity): Long = exerciseDao.insert(e.copy(id = 0, isCustom = true))
    suspend fun updateExercise(e: ExerciseEntity) {
        val old = exerciseDao.get(e.id)
        exerciseDao.update(e)
        if (old != null && (old.equipment != e.equipment || old.isAssisted != e.isAssisted)) refreshRecords(listOf(e.id))
    }
    suspend fun archiveExercise(id: Long) {
        exerciseDao.get(id)?.let { exerciseDao.update(it.copy(isArchived = true)) }
    }

    /**
     * Recalculates saved trophies once after the record rules change. Version 1: assisted lifts
     * earn least-assistance and rep records instead of weight, 1RM and volume.
     */
    suspend fun migrateRecords() {
        if (settings.recordsVersion() >= RECORDS_VERSION) return
        refreshRecords(exerciseDao.all().filter { it.isAssisted }.map { it.id })
        settings.setRecordsVersion(RECORDS_VERSION)
    }

    suspend fun seedIfNeeded() {
        if (settings.seedVersion() >= SEED_VERSION) return
        val have = exerciseDao.all().map { it.name.lowercase() }.toSet()
        val missing = missingSeeds(have, SeedExercises)
        if (missing.isNotEmpty()) exerciseDao.insertAll(missing)
        settings.setSeedVersion(SEED_VERSION)
    }

    // ---- Progressions ----
    /** Every exercise's steps, archived ones included, easiest first. */
    val progressions: Flow<List<ProgressionEntity>> = progressionDao.observeAll()
    /** Steps by id, for labelling logged sets. */
    val progressionIndex: Flow<Map<Long, ProgressionEntity>> = progressions.map { list -> list.associateBy { it.id } }
    suspend fun progressionsFor(exerciseId: Long) = progressionDao.forExercise(exerciseId)

    /** Makes [progressionId] the step you're on for [exerciseId] (null: none). */
    suspend fun setCurrentProgression(exerciseId: Long, progressionId: Long?) = progressionDao.setCurrent(exerciseId, progressionId)

    /** Adds a step after the existing ones; the first step added becomes the current one. Returns its id. */
    suspend fun addProgression(exerciseId: Long, name: String, notes: String = "", startGoal: Int? = null, advanceGoal: Int? = null): Long {
        val existing = progressionDao.forExercise(exerciseId)
        val id = progressionDao.insert(
            ProgressionEntity(
                exerciseId = exerciseId, position = (existing.maxOfOrNull { it.position } ?: -1) + 1, name = name.trim(),
                notes = notes, startGoal = startGoal, advanceGoal = advanceGoal,
            )
        )
        if (existing.none { !it.isArchived } || exerciseDao.get(exerciseId)?.currentProgressionId == null) progressionDao.setCurrent(exerciseId, id)
        return id
    }

    /** Saves edited steps (names, notes, goals, order) as given. */
    suspend fun saveProgressions(steps: List<ProgressionEntity>) {
        if (steps.isNotEmpty()) progressionDao.update(steps.mapIndexed { i, p -> p.copy(position = i) })
    }

    /**
     * Removes a step: one with logged sets, or that the workout in progress ([live]) is done at, is
     * archived so they keep their label; any other is deleted. If it was current, the next step (else
     * the one before) becomes current.
     */
    suspend fun removeProgression(id: Long, live: Session? = null) {
        val p = progressionDao.get(id) ?: return
        val siblings = progressionDao.forExercise(p.exerciseId).active()
        if (progressionDao.setCount(id) > 0 || live?.exercises.orEmpty().any { it.progressionId == id }) progressionDao.update(listOf(p.copy(isArchived = true))) else progressionDao.delete(id)
        if (exerciseDao.get(p.exerciseId)?.currentProgressionId == id) {
            val i = siblings.indexOfFirst { it.id == id }
            val replacement = siblings.getOrNull(i + 1) ?: siblings.getOrNull(i - 1)
            progressionDao.setCurrent(p.exerciseId, replacement?.id)
        }
    }

    /** Labels [exerciseId]'s sets logged without a step as [progressionId], and re-awards its records per step. */
    suspend fun assignHistory(exerciseId: Long, progressionId: Long) {
        progressionDao.assignUnassigned(exerciseId, progressionId)
        refreshRecords(listOf(exerciseId))
    }

    // ---- Machines ----
    /** Every machine sets are counted in plates on, archived ones included, by name. */
    val machines: Flow<List<MachineEntity>> = machineDao.observeAll()
    val machineIndex: Flow<Map<Long, MachineEntity>> = machines.map { list -> list.associateBy { it.id } }

    suspend fun addMachine(name: String, plateKg: Double? = null): Long = machineDao.insert(MachineEntity(name = name.trim(), plateKg = plateKg))

    /** Saves a machine's name and plate weight. A new plate weight reaches every set ever done on it, so volume counts them. */
    suspend fun saveMachine(m: MachineEntity) = db.withTransaction {
        machineDao.update(m)
        workoutDao.refreshPlateWeights()
        Unit
    }

    /**
     * Removes a machine: one with logged sets, or that a template or the workout in progress ([live])
     * is done on, is archived so they keep its name; any other is deleted.
     */
    suspend fun removeMachine(id: Long, live: Session? = null) {
        val m = machineDao.get(id) ?: return
        machineDao.clearCurrent(id)
        val planned = live?.exercises.orEmpty() + templateDao.all().flatMap { templateExercises(it) }
        if (machineDao.setCount(id) > 0 || planned.any { it.machineId == id }) machineDao.update(m.copy(isArchived = true)) else machineDao.delete(id)
    }

    /** Makes [machineId] what the next workout does [exerciseId] on (null: count it in kg). */
    suspend fun setCurrentMachine(exerciseId: Long, machineId: Long?) = machineDao.setCurrent(exerciseId, machineId)

    // ---- Templates ----
    val templates: Flow<List<TemplateEntity>> = templateDao.observeAll()
    suspend fun template(id: Long) = templateDao.get(id)

    /** The template's exercises, or null when its JSON can't be read. */
    private fun decodeTemplate(t: TemplateEntity): List<SessionExercise>? =
        runCatching { AppJson.decodeFromString<List<SessionExercise>>(t.exercisesJson) }.getOrNull()

    fun templateExercises(t: TemplateEntity): List<SessionExercise> = decodeTemplate(t).orEmpty()

    /** Saves [session]'s exercises as template [id] (new when null). [pool] sets whether it's a pool and its draw; null keeps what it was. */
    suspend fun saveTemplate(id: Long?, session: Session, pool: Pair<Boolean, Int?>? = null): Long {
        val json = AppJson.encodeToString(session.asTemplateExercises())
        val name = session.name.ifBlank { "New template" }
        val existing = id?.let { templateDao.get(it) }
        return if (existing != null) {
            val (isPool, draw) = pool ?: (existing.isPool to existing.poolDraw)
            templateDao.update(existing.copy(name = name, notes = session.notes, exercisesJson = json, isPool = isPool, poolDraw = draw))
            existing.id
        } else {
            templateDao.insert(TemplateEntity(name = name, notes = session.notes, exercisesJson = json, isPool = pool?.first ?: false, poolDraw = pool?.second))
        }
    }

    /**
     * Updates pool [id] with the sets done in [session]: exercises done get today's sets, new ones join the pool.
     * A pool whose JSON can't be read is left alone rather than replaced by just today's exercises.
     */
    suspend fun mergeIntoPool(id: Long, session: Session) {
        val t = templateDao.get(id) ?: return
        val done = session.asTemplateExercises().associateBy { it.exerciseId }
        val old = decodeTemplate(t) ?: return
        val merged = old.map { ex -> done[ex.exerciseId]?.let { ex.copy(sets = it.sets, machineId = it.machineId, restSeconds = it.restSeconds ?: ex.restSeconds) } ?: ex } +
            done.values.filter { d -> old.none { it.exerciseId == d.exerciseId } }.map { it.copy(supersetId = null) }
        templateDao.update(t.copy(exercisesJson = AppJson.encodeToString(merged)))
    }

    /** When each exercise was last done in a workout started from template [id]. */
    suspend fun lastDoneFrom(id: Long): Map<Long, Long> = workoutDao.lastDoneFrom(id).associate { it.exerciseId to it.lastAt }

    suspend fun setPoolDraw(id: Long, count: Int) { templateDao.get(id)?.let { templateDao.update(it.copy(poolDraw = count)) } }

    /** A live workout drawing [count] exercises from pool [t], making sure to include a body part skipped lately. */
    suspend fun sessionFromPool(t: TemplateEntity, count: Int): Session {
        val exercises = templateExercises(t)
        val parts = exercises.map { it.exerciseId }.distinct().mapNotNull { id -> exerciseDao.get(id)?.let { id to it.bodyPart } }.toMap()
        return poolSession(t, exercises, count, lastDoneFrom(t.id), parts, favour = skippedLately())
    }

    /** The body part you've skipped lately (see [skippedBodyPart]), from the last 8 weeks of history. */
    suspend fun skippedLately(now: Long = System.currentTimeMillis()): BodyPart? {
        val sets = workoutDao.observeSetsSince(now - 57 * DAY).first()
        val startedAt = workoutDao.observeAll().first().associate { it.id to it.startedAt }
        val partOf = sets.map { it.exerciseId }.distinct().mapNotNull { id -> exerciseDao.get(id)?.let { id to it.bodyPart } }.toMap()
        return skippedBodyPart(sets, startedAt, partOf, java.time.ZoneId.systemDefault(), now)?.part
    }

    suspend fun duplicateTemplate(id: Long) {
        val t = templateDao.get(id) ?: return
        templateDao.insert(t.copy(id = 0, name = "${t.name} (copy)", createdAt = System.currentTimeMillis(), lastUsedAt = null))
    }

    /** Saves [session], rebuilt from a finished workout, as template [id], keeping the template's sections. */
    suspend fun updateTemplateFromWorkout(id: Long, session: Session): Long {
        val t = templateDao.get(id)
        val withSections = t?.let { session.copy(name = it.name).withSectionsFrom(templateExercises(it)) } ?: session
        return saveTemplate(id, withSections)
    }

    suspend fun deleteTemplate(id: Long) = templateDao.delete(id)
    suspend fun markTemplateUsed(id: Long) = templateDao.markUsed(id, System.currentTimeMillis())

    // ---- Workouts ----
    val workouts: Flow<List<WorkoutEntity>> = workoutDao.observeAll()
    /** Sets of workouts started at or after [from] (a bounded window, not the whole history). */
    fun setsSince(from: Long): Flow<List<SetEntity>> = workoutDao.observeSetsSince(from)
    /** The newest [limit] record-setting sets. */
    fun recentRecords(limit: Int): Flow<List<SetEntity>> = workoutDao.observeRecentRecords(limit)
    /** All-time volume lifted, summed in SQL per exercise. */
    val volumeByExercise: Flow<List<ExerciseVolume>> = workoutDao.observeVolumeByExercise()
    fun workout(id: Long) = workoutDao.observe(id)
    fun workoutSets(id: Long) = workoutDao.observeSets(id)
    fun exerciseSets(exerciseId: Long) = workoutDao.observeExerciseSets(exerciseId)
    suspend fun deleteWorkout(id: Long) {
        val exerciseIds = workoutDao.sets(id).map { it.exerciseId }
        workoutDao.delete(id)
        health.workoutDeleted(id)
        refreshRecords(exerciseIds)
    }

    /**
     * Re-awards record trophies for [exerciseIds] across all history, after a workout was edited
     * or deleted: a fixed typo stops blocking the real records that came after it.
     */
    internal suspend fun refreshRecords(exerciseIds: Collection<Long>) {
        val ids = exerciseIds.distinct()
        if (ids.isEmpty()) return
        val info = ids.associateWith { exerciseDao.get(it) }
        // Records are per progression step and per machine: only sets that share both compete with each other.
        val changed = workoutDao.exerciseSets(ids).groupBy { Triple(it.set.exerciseId, it.set.progressionId, it.set.machineId) }
            .flatMap { (key, rows) -> recomputePrMasks(rows, info[key.first]?.tracking ?: TrackingType.WEIGHT_REPS, info[key.first]?.isAssisted == true) }
        if (changed.isNotEmpty()) workoutDao.updateSets(changed)
    }

    /** Workouts with their set counts, for estimating pace. */
    suspend fun workoutsWithSetCounts(): Pair<List<WorkoutEntity>, Map<Long, Int>> =
        workoutDao.all() to workoutDao.setCounts().associate { it.workoutId to it.sets }

    /** What [Repository.history] finds for a set of exercises. */
    class ExerciseHistory(val previous: HistoryMap<List<SetEntity>>, val bests: HistoryMap<Bests>)

    /**
     * [previousSets] and [bests] from one load of the history. An exercise with a step in [steps]
     * only looks at sets done at that step. Each machine's sets are kept apart, and from those in kg.
     */
    suspend fun history(exerciseIds: List<Long>, before: Long = Long.MAX_VALUE, steps: Map<Long, Long?> = emptyMap()): ExerciseHistory {
        if (exerciseIds.isEmpty()) return ExerciseHistory(HistoryMap(emptyMap()), HistoryMap(emptyMap()))
        val sets = workoutDao.exerciseSets(exerciseIds.distinct())
            .filter { it.startedAt < before }
            .filter { row -> steps[row.set.exerciseId]?.let { it == row.set.progressionId } ?: true }
        return ExerciseHistory(
            previous = HistoryMap.of(sets) { rows ->
                val latest = rows.first().set.workoutId
                rows.filter { it.set.workoutId == latest }.map { it.set }
            },
            bests = HistoryMap.of(sets) { rows -> bestsOf(rows.map { it.set }) },
        )
    }

    /** Sets from the most recent workout (started before [before]) that included each exercise. */
    suspend fun previousSets(exerciseIds: List<Long>, before: Long = Long.MAX_VALUE, steps: Map<Long, Long?> = emptyMap()): HistoryMap<List<SetEntity>> =
        history(exerciseIds, before, steps).previous

    /** Best values per exercise across workouts started before [before]; absent = no history. */
    suspend fun bests(exerciseIds: List<Long>, before: Long = Long.MAX_VALUE, steps: Map<Long, Long?> = emptyMap()): HistoryMap<Bests> =
        history(exerciseIds, before, steps).bests

    fun sessionFromTemplate(t: TemplateEntity) = Session(
        name = t.name,
        notes = t.notes,
        templateId = t.id,
        exercises = templateExercises(t).freshCopy(),
        isPool = t.isPool,
        poolDraw = t.poolDraw,
    ).let { if (t.isPool) it else it.withTemplateSections() }

    suspend fun sessionFromWorkout(id: Long): Session? {
        val w = workoutDao.get(id) ?: return null
        val sets = workoutDao.sets(id)
        val exercises = sets.groupBy { it.exerciseIndex }.toSortedMap().values.map { group ->
            val first = group.first()
            SessionExercise(
                key = Keys.next(),
                exerciseId = first.exerciseId,
                note = first.exerciseNote,
                restSeconds = first.restSeconds,
                supersetId = first.supersetId,
                sets = group.sortedBy { it.setIndex }.map { it.toSessionSet().copy(savedId = it.id) },
                progressionId = first.progressionId,
                machineId = first.machineId,
            )
        }
        return Session(name = w.name, notes = w.notes, startedAt = w.startedAt, templateId = w.templateId, exercises = exercises)
    }

    private suspend fun toSetEntities(session: Session, workoutId: Long): List<SetEntity> {
        val exercises = session.exercises.filter { ex -> ex.sets.any { it.done && !it.isBlank } }
        val exById = exercises.map { it.exerciseId }.distinct().associateWith { exerciseDao.get(it) }
        val bests = bests(exById.keys.toList(), before = session.startedAt, steps = session.stepsByExercise())
        val plateKg = exercises.mapNotNull { it.machineId }.distinct().associateWith { machineDao.get(it)?.plateKg }
        return exercises.flatMapIndexed { exIndex, ex ->
            val info = exById[ex.exerciseId]
            val done = ex.sets.filter { it.done && !it.isBlank }
            val marked = computePrMasks(done, info?.tracking ?: TrackingType.WEIGHT_REPS, bests.of(ex), info?.isAssisted == true)
            marked.mapIndexed { setIndex, s ->
                s.toSetEntity(workoutId, ex.exerciseId, exIndex, setIndex, ex.supersetId, ex.note, ex.restSeconds, ex.progressionId, ex.machineId, ex.machineId?.let(plateKg::get))
            }
        }
    }

    /** Saves a finished workout (idempotently) and returns its id. A default name becomes what was trained (see [namedByTraining]). */
    suspend fun finishWorkout(finished: Session, endedAt: Long = System.currentTimeMillis()): Long {
        val parts = finished.exercises.map { it.exerciseId }.distinct().associateWith { exerciseDao.get(it)?.bodyPart }
        val session = finished.namedByTraining { parts[it] }
        val workout = WorkoutEntity(
            name = session.name.ifBlank { "Workout" }, notes = session.notes,
            startedAt = session.startedAt, endedAt = endedAt, templateId = session.templateId,
            pausedMs = session.pausedMillis(endedAt),
        )
        val sets = toSetEntities(session, 0)
        val (id, isNew) = workoutDao.insertFinished(workout, sets)
        if (isNew) {
            health.workoutSaved(id)
            session.templateId?.let { markTemplateUsed(it) }
        }
        return id
    }

    suspend fun workoutCount() = workoutDao.count()
    suspend fun workoutEndedAt(id: Long): Long? = workoutDao.get(id)?.endedAt

    /** Whether a workout that started at [startedAt] is already in history. */
    suspend fun isSaved(startedAt: Long) = workoutDao.idStartedAt(startedAt) != null

    suspend fun updateWorkout(id: Long, session: Session, endedAt: Long) {
        val w = workoutDao.get(id) ?: return
        val before = workoutDao.sets(id).map { it.exerciseId }
        val moved = w.startedAt != session.startedAt || w.endedAt != endedAt
        // New times make the stored heart rate stale; the next health collection measures it again.
        val updated = w.copy(
            name = session.name.ifBlank { w.name }, notes = session.notes, startedAt = session.startedAt, endedAt = endedAt,
            heartRateMin = w.heartRateMin.takeUnless { moved }, heartRateAvg = w.heartRateAvg.takeUnless { moved },
            heartRateMax = w.heartRateMax.takeUnless { moved },
            pausedMs = w.pausedMs.coerceIn(0, (endedAt - session.startedAt).coerceAtLeast(0)),
        )
        workoutDao.replace(updated, toSetEntities(session, id))
        health.workoutSaved(id)
        refreshRecords(before + session.exercises.map { it.exerciseId })
    }

    /**
     * Follow-up for changes that came from the cloud, as the app does after its own edits: record
     * trophies are worked out again, and Health Connect gets the workouts and measurements.
     */
    suspend fun afterCloudChanges(a: CloudApplied) {
        // A plate weight or a number of plates may have changed: work the kg out again.
        workoutDao.refreshPlateWeights()
        if (a.unfinished) {
            refreshRecords(exerciseDao.all().map { it.id })
            health.writeAgain()
            return
        }
        refreshRecords(a.exerciseIds)
        a.workoutsSaved.forEach { health.workoutSaved(it) }
        a.workoutsDeleted.forEach { health.workoutDeleted(it) }
        a.measurementsSaved.forEach { health.measurementSaved(it) }
        a.measurementsDeleted.forEach { health.measurementDeleted(it) }
    }

    // ---- Body measurements ----
    val measurements: Flow<List<MeasurementEntity>> = measurementDao.observeAll()

    suspend fun saveMeasurement(m: MeasurementEntity) {
        val saved = if (m.id == 0L) m.copy(id = measurementDao.insert(m)) else m.also { measurementDao.update(it) }
        health.measurementSaved(saved)
    }

    suspend fun deleteMeasurement(m: MeasurementEntity) {
        measurementDao.delete(m.id)
        health.measurementDeleted(m)
    }

    suspend fun insertExercise(e: ExerciseEntity) = exerciseDao.insert(e)
    /** Raw access for the backup code, which replaces whole tables in one transaction. */
    internal val database get() = db
}
