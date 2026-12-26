package app.stronger.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream

/** Something a session editor screen can read and edit. */
interface SessionStore {
    val session: StateFlow<Session?>
    fun update(f: (Session) -> Session)
}

/**
 * The workout in progress. Survives process death by mirroring itself to a small JSON file on
 * every change, so a killed app resumes exactly where you left off.
 */
class ActiveWorkout(context: Context, private val repo: Repository, private val scope: CoroutineScope) : SessionStore {
    private val mirror = SessionFile(File(context.filesDir, "active_session.json"))
    private val _session = MutableStateFlow(mirror.load())
    override val session: StateFlow<Session?> = _session.asStateFlow()

    private val finishLock = Mutex()
    /** One history load at a time, in the order asked for, so an earlier one can't replace a later one's results. */
    private val historyLock = Mutex()
    private val _finishing = MutableStateFlow(false)
    /** True while a finished workout is being saved, so Finish can't be tapped twice. */
    val finishing: StateFlow<Boolean> = _finishing.asStateFlow()

    private val _previous = MutableStateFlow<Map<Long, List<SetEntity>>>(emptyMap())
    /** Last workout's sets per exercise and machine (see [of]), for the "Previous" column. */
    val previous: StateFlow<Map<Long, List<SetEntity>>> = _previous.asStateFlow()

    private val _bests = MutableStateFlow<Map<Long, Bests>>(emptyMap())
    /** Bests from before this workout, for effort estimates. */
    val bests: StateFlow<Map<Long, Bests>> = _bests.asStateFlow()
    private val _pace = MutableStateFlow<Long?>(null)
    /** Your usual milliseconds per set for this kind of workout, for estimating when it ends. */
    val pace: StateFlow<Long?> = _pace.asStateFlow()
    private val _exercises = mutableMapOf<Long, ExerciseEntity>()
    private val _steps = mutableMapOf<Long, ProgressionEntity>()

    private val _saveFailed = MutableStateFlow(false)
    /** True while the latest state couldn't be written to disk, so a crash now would lose the workout. */
    val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()

    private var unit = WeightUnit.KG
    private var countdownSeconds = AppSettings().setCountdownSeconds
    private var goalGraceSeconds = AppSettings().goalGraceSeconds

    init {
        // One writer, always the latest state: a conflated StateFlow collected in order, so an
        // older snapshot can never land after a newer one (or after the file is deleted).
        scope.launch(Dispatchers.IO) { _session.collect { _saveFailed.value = !mirror.save(it) } }
        _session.value?.let { loaded ->
            // Killed after saving but before clearing the file: it's already in history.
            scope.launch {
                if (repo.isSaved(loaded.startedAt)) _session.update { if (it?.startedAt == loaded.startedAt) null else it }
            }
            refreshHistory(loaded)
        }
        // Keep exercise details fresh so target changes apply mid-workout.
        scope.launch { repo.exerciseIndex.collect { _exercises.putAll(it) } }
        scope.launch { repo.progressionIndex.collect { _steps.putAll(it) } }
        scope.launch { repo.settings.settings.collect { unit = it.unit; countdownSeconds = it.setCountdownSeconds; goalGraceSeconds = it.goalGraceSeconds } }
    }

    val isActive get() = _session.value != null

    fun start(session: Session) {
        _session.value = session
        refreshHistory(session, starting = true)
    }

    override fun update(f: (Session) -> Session) {
        var withNewExercise: Session? = null
        var steppedKeys: Set<Long> = emptySet()
        var freshKeys: Set<Long> = emptySet()
        var swappedKeys: Set<Long> = emptySet()
        var drawnKeys: Set<Long> = emptySet()
        _session.update { current ->
            withNewExercise = null // the lambda can run more than once
            steppedKeys = emptySet()
            current?.let { old ->
                val new = f(old)
                val before = old.exercises.associateBy { it.key }
                steppedKeys = new.exercises.filter { ex -> before[ex.key]?.let { it.progressionId != ex.progressionId || it.machineId != ex.machineId } == true }.map { it.key }.toSet()
                freshKeys = new.exercises.filter { before[it.key]?.exerciseId != it.exerciseId }.map { it.key }.toSet()
                swappedKeys = freshKeys.filter { it in before }.toSet()
                val known = old.exercises.map { it.exerciseId }.toSet()
                drawnKeys = if (new.pool == null) emptySet() else new.exercises.filter { it.key !in before && it.exerciseId !in known }.map { it.key }.toSet()
                if (freshKeys.isNotEmpty() || steppedKeys.isNotEmpty()) withNewExercise = new
                withPrs(new).withoutStaleTimer()
            }
        }
        withNewExercise?.let { refreshHistory(it, regoal = steppedKeys - swappedKeys, fresh = freshKeys, swapped = swappedKeys, drawn = drawnKeys) }
    }

    /**
     * Moves an exercise of this workout to progression step [stepId], and makes it the exercise's
     * current step. Unticked sets are cleared, since the old step's numbers don't apply, and fill
     * again from this step's history (or its start goal).
     */
    fun setStep(exKey: Long, stepId: Long) {
        val ex = _session.value?.exercises?.firstOrNull { it.key == exKey } ?: return
        if (ex.progressionId == stepId) return
        update { s ->
            s.updateExercise(exKey) { e ->
                e.copy(progressionId = stepId, sets = e.sets.map { x ->
                    if (x.done) x else x.copy(weightKg = null, plates = null, reps = null, seconds = null, distanceKm = null, goal = null, goalKg = null, goalPlates = null)
                })
            }
        }
        scope.launch { repo.setCurrentProgression(ex.exerciseId, stepId) }
    }

    /**
     * Moves an exercise of this workout to a machine, counting plates (null: back to kg), and makes it
     * what the exercise is done on from now on. See [switchMachine] for what happens to its sets.
     */
    fun setMachine(exKey: Long, machineId: Long?) {
        val ex = _session.value?.exercises?.firstOrNull { it.key == exKey } ?: return
        scope.launch {
            // Saved first: loading the machine's history below reads it back for a block split off here.
            repo.setCurrentMachine(ex.exerciseId, machineId)
            update { it.switchMachine(exKey, machineId) }
        }
    }

    fun step(id: Long?): ProgressionEntity? = id?.let { _steps[it] }

    /** Drops the set timer once its set is deleted or its exercise removed. */
    private fun Session.withoutStaleTimer(): Session {
        val t = setTimer ?: return this
        val exists = exercises.any { e -> e.key == t.exKey && e.sets.any { it.key == t.setKey && !it.done } }
        return if (exists) this else copy(setTimer = null)
    }

    private fun withPrs(s: Session): Session {
        val bests = _bests.value
        return s.copy(exercises = s.exercises.map { ex ->
            val info = _exercises[ex.exerciseId] ?: return@map ex
            ex.copy(sets = computePrMasks(ex.sets, info.tracking, bests.of(ex), info.isAssisted))
        })
    }

    /**
     * Loads history for [s]; [regoal] holds exercises (by key) whose step or machine just changed, to
     * capture goals for afresh, and [fresh] those just added, which start on their current machine.
     * [swapped] are the fresh ones that took another exercise's place, sets and all, and [drawn] those
     * that came from the pool with its numbers, which start like the ones drawn at the beginning.
     */
    private fun refreshHistory(s: Session, starting: Boolean = false, regoal: Set<Long> = emptySet(), fresh: Set<Long> = emptySet(), swapped: Set<Long> = emptySet(), drawn: Set<Long> = emptySet()) {
        val planned = if (starting && s.templateId != null) s.exercises.map { it.key }.toSet() else drawn
        scope.launch { historyLock.withLock {
            val ids = s.exercises.map { it.exerciseId }.distinct()
            ids.forEach { id -> repo.getExercise(id)?.let { _exercises[id] = it } }
            ids.forEach { id -> repo.progressionsFor(id).forEach { _steps[it.id] = it } }
            val currentStep = { id: Long -> _exercises[id]?.currentProgressionId?.takeIf { _steps[it]?.isArchived == false } }
            val steps = s.withSteps(currentStep).stepsByExercise()
            val history = repo.history(ids, before = s.startedAt, steps = steps)
            val (workouts, setCounts) = repo.workoutsWithSetCounts()
            val templateName = s.templateId?.let { repo.template(it)?.name } ?: s.name
            val pace = millisPerSet(workouts.filter { it.startedAt < s.startedAt }, setCounts, s.templateId, templateName)
            // Discarded or replaced by another workout while loading: these results belong to the old one.
            if (_session.value?.startedAt != s.startedAt) return@withLock
            _previous.value = history.previous
            _bests.value = history.bests
            _pace.value = pace
            _session.update { current ->
                val tracking = { id: Long -> _exercises[id]?.tracking }
                val machine = { id: Long -> _exercises[id]?.machineInUse }
                val toMachine = if (starting) s.exercises.map { it.key }.toSet() else fresh
                if (current == null || current.startedAt != s.startedAt) return@update current
                val placed = current.withSteps(currentStep).withMachines(toMachine, machine)
                val hasHistory = { id: Long -> !placed.exercises.firstOrNull { it.exerciseId == id }?.let { history.previous.of(it) }.isNullOrEmpty() }
                val targeted = { id: Long -> _exercises[id]?.repTarget(unit) != null && hasHistory(id) }
                placed
                    .let { if (planned.isNotEmpty()) it.clearForTargets(s.copy(exercises = s.exercises.filter { ex -> ex.key in planned }).withMachines(toMachine, machine), targeted) else it }
                    .withStartGoals(::step, tracking, hasHistory)
                    .let { if (starting) it.withGoals(tracking) else it.withGoalsFor(regoal + drawn, tracking).withGoalsFromLastTime(swapped, tracking, history.previous::of) }
                    .let(::withPrs)
            }
        } }
    }

    /** Adds exercises to this workout, each with as many sets as it had last time (one when it's new). */
    fun addExercises(ids: List<Long>, sectionKey: Long? = null) {
        val s = _session.value ?: return
        scope.launch {
            val info = ids.distinct().mapNotNull { repo.getExercise(it) }.associateBy { it.id }
            val steps = info.mapValues { (_, e) -> e.currentProgressionId?.takeIf { step(it)?.isArchived == false } }
            val last = repo.previousSets(ids, before = s.startedAt, steps = steps)
            update { it.addExercises(ids, { id -> last.on(id, info[id]?.machineInUse)?.size ?: 1 }, sectionKey ?: it.lastSectionKey) }
        }
    }

    /** Toggles a set; completing one fills blanks from its target or last time, and starts the rest timer. */
    fun toggleSet(exKey: Long, setKey: Long) {
        val s = _session.value ?: return
        val ex = s.exercises.firstOrNull { it.key == exKey } ?: return
        val index = ex.sets.indexOfFirst { it.key == setKey }
        if (index < 0) return
        val set = ex.sets[index]
        when {
            !set.done && s.setTimer?.setKey == setKey -> finishSetTimer()
            set.done -> untickSet(ex, setKey)
            else -> tickSet(s, ex, index, set)
        }
    }

    /** An unticked timed set shows its goal again, ready for another go with the timer. */
    private fun untickSet(ex: SessionExercise, setKey: Long) {
        val timed = _exercises[ex.exerciseId]?.tracking == TrackingType.DURATION
        update { it.updateSet(ex.key, setKey) { x -> x.copy(done = false, rir = null, doneAt = null, seconds = if (timed) x.goal ?: x.seconds else x.seconds) } }
    }

    /** Ticks a set, filling its blanks from its target or last time, and starts the rest unless a superset partner is still to come. A paused workout carries on. */
    private fun tickSet(s: Session, ex: SessionExercise, index: Int, set: SessionSet) {
        val hint = suggestionFor(ex, index, _previous.value.of(ex), _exercises[ex.exerciseId], ex.loadUnit(unit))
        // Nothing to fill it with (no target, no history): leave it for the lifter to enter numbers.
        if (set.applyHint(hint).isBlank) return
        val now = System.currentTimeMillis()
        update { it.resumed(now).updateSet(ex.key, set.key) { x -> x.applyHint(hint).copy(done = true, doneAt = now) } }
        val lastOfGroup = ex.supersetId == null || s.exercises.last { it.supersetId == ex.supersetId }.key == ex.key
        if (lastOfGroup) scope.launch { startRest(restSecondsFor(ex)) }
    }

    /**
     * Adds a rest-pause to a set. A running rest restarts, so the rest before the next set counts
     * from the last mini-set rather than the first.
     */
    fun addPause(exKey: Long, setKey: Long, goal: Int?) {
        val s = _session.value ?: return
        update { it.updateSet(exKey, setKey) { x -> x.addPause(goal) } }
        if (s.restEndsAt != null) startRest(s.restTotalSeconds)
    }

    /** Completes the first unfinished set, e.g. from the notification. */
    fun completeNextSet() {
        val s = _session.value ?: return
        for (ex in s.exercises) {
            val index = ex.sets.indexOfFirst { !it.done }
            if (index < 0) continue
            val set = ex.sets[index]
            val hint = suggestionFor(ex, index, _previous.value.of(ex), _exercises[ex.exerciseId], ex.loadUnit(unit))
            if (set.applyHint(hint).isBlank && s.setTimer?.setKey != set.key) continue
            toggleSet(ex.key, set.key)
            return
        }
    }

    suspend fun restSecondsFor(ex: SessionExercise): Int =
        ex.restSeconds ?: _exercises[ex.exerciseId]?.restSeconds ?: repo.settings.current().defaultRestSeconds

    fun exerciseInfo(id: Long): ExerciseEntity? = _exercises[id]

    // ---- Pausing the workout ----
    fun pause() = update { it.paused(System.currentTimeMillis()) }

    fun resume() = update { it.resumed(System.currentTimeMillis()) }

    // ---- Rest timer ----
    fun startRest(seconds: Int) {
        if (seconds <= 0) return
        val now = System.currentTimeMillis()
        update { it.resumed(now).copy(restEndsAt = now + seconds * 1000L, restTotalSeconds = seconds) }
    }

    fun adjustRest(deltaSeconds: Int) = update { s ->
        val ends = s.restEndsAt ?: return@update s
        val newEnd = ends + deltaSeconds * 1000L
        if (newEnd <= System.currentTimeMillis()) s.copy(restEndsAt = null)
        else s.copy(restEndsAt = newEnd, restTotalSeconds = (s.restTotalSeconds + deltaSeconds).coerceAtLeast(1))
    }

    fun skipRest() = update { it.copy(restEndsAt = null) }

    // ---- Set timer ----
    /**
     * Starts timing a duration set after the get-ready countdown from settings, replacing any rest
     * or other set timer. The goal is the time typed into the set, else last time's; a shorter last
     * time becomes a milestone on the way.
     */
    fun startSetTimer(exKey: Long, setKey: Long) {
        val s = _session.value ?: return
        val ex = s.exercises.firstOrNull { it.key == exKey } ?: return
        val index = ex.sets.indexOfFirst { it.key == setKey }
        if (index < 0) return
        val set = ex.sets[index]
        val previous = _previous.value.of(ex)
        val target = (set.seconds ?: set.goal ?: suggestionFor(ex, index, previous, _exercises[ex.exerciseId], unit)?.seconds)?.takeIf { it > 0 }
        val last = previousFor(ex, index, previous)?.seconds
        val timer = SetTimer(
            exKey, setKey, System.currentTimeMillis() + countdownSeconds.coerceAtLeast(0) * 1000L,
            targetSeconds = target, milestoneSeconds = last?.takeIf { target != null && it in 1 until target },
            graceSeconds = goalGraceSeconds.coerceAtLeast(0),
        )
        update { it.resumed(System.currentTimeMillis()).copy(setTimer = timer, restEndsAt = null).updateSet(exKey, setKey) { x -> x.copy(goal = target ?: x.goal) } }
    }

    /** Skips the rest of the get-ready countdown. */
    fun goNow() = updateTimer { t, now -> if (t.startedAt > now && !t.paused) t.copy(startedAt = now) else t }

    fun pauseSetTimer() = updateTimer { t, now -> t.pausedAt(now) }

    fun resumeSetTimer() = updateTimer { t, now -> t.pausedAt?.let { p -> t.copy(startedAt = t.startedAt + (now - p), pausedAt = null) } ?: t }

    fun cancelSetTimer() = update { it.copy(setTimer = null) }

    /**
     * Logs the time on the set and ticks it, which starts the rest timer as usual. Stopping just past
     * the goal logs the goal, so the moment it takes to tap Done isn't counted as time held.
     */
    fun finishSetTimer() {
        val t = _session.value?.setTimer ?: return
        val seconds = t.loggedSeconds(System.currentTimeMillis())
        update { s -> s.copy(setTimer = null).let { if (seconds > 0) it.updateSet(t.exKey, t.setKey) { x -> x.copy(seconds = seconds) } else it } }
        toggleSet(t.exKey, t.setKey)
    }

    private fun updateTimer(f: (SetTimer, Long) -> SetTimer) = update { s ->
        s.setTimer?.let { s.copy(setTimer = f(it, System.currentTimeMillis())) } ?: s
    }

    /** Ticked sets that look like typos, to check before they're saved. */
    fun suspects(): List<Suspect> = _session.value?.let { suspiciousSets(it, _bests.value, ::exerciseInfo) }.orEmpty()

    /**
     * Saves the workout to history and clears it. A second call while one is saving does nothing,
     * and saving is idempotent (see [Repository.finishWorkout]), so a kill between the save and
     * clearing the file can't produce a duplicate either.
     */
    suspend fun finish(): Finish? {
        if (!finishLock.tryLock()) return null
        _finishing.value = true
        try {
            val s = _session.value ?: return null
            val defaultRest = repo.settings.current().defaultRestSeconds
            val now = System.currentTimeMillis()
            val endedAt = s.realEnd(now) { ex -> ex.restSeconds ?: _exercises[ex.exerciseId]?.restSeconds ?: defaultRest }
            val id = repo.finishWorkout(s.copy(restEndsAt = null), endedAt)
            discard()
            return Finish(id, trimmedMs = if (endedAt < (s.pausedSince ?: now)) now - endedAt else 0)
        } finally {
            _finishing.value = false
            finishLock.unlock()
        }
    }

    fun discard() {
        _session.value = null
        _previous.value = emptyMap()
        _bests.value = emptyMap()
        _pace.value = null
    }
}

/** A saved workout, and how much later than its recorded end it was finished. */
data class Finish(val id: Long, val trimmedMs: Long)

/**
 * The JSON file mirroring the workout in progress. Writes go to a temp file that's then renamed
 * over the real one, so a kill mid-write leaves the last good copy. A file that won't parse is
 * moved aside to `<name>.bad-<time>.json` instead of being silently dropped.
 */
class SessionFile(private val file: File) {
    private val temp = File(file.parentFile, file.name + ".tmp")

    fun load(): Session? {
        if (!file.exists()) return null
        return runCatching { AppJson.decodeFromString<Session>(file.readText()) }.getOrElse {
            keepAside()
            null
        }
    }

    /** Moves the unreadable file to a timestamped `.bad-<time>.json`, keeping the newest few. */
    private fun keepAside() {
        val dir = file.parentFile ?: return
        runCatching { file.renameTo(File(dir, "${file.nameWithoutExtension}.bad-${System.currentTimeMillis()}.json")) }
        runCatching {
            dir.listFiles { f -> f.name.startsWith(file.nameWithoutExtension + ".bad") }
                ?.sortedByDescending { it.name }?.drop(MAX_BAD_FILES)?.forEach { it.delete() }
        }
    }

    /** Writes [s] (or deletes the file for null); returns whether it worked. */
    fun save(s: Session?): Boolean = runCatching {
        if (s == null) {
            file.delete()
        } else {
            FileOutputStream(temp).use { out ->
                out.write(AppJson.encodeToString(s).toByteArray())
                out.fd.sync()
            }
            if (!temp.renameTo(file)) error("rename failed")
        }
    }.isSuccess

    private companion object {
        const val MAX_BAD_FILES = 5
    }
}
