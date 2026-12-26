package app.stronger.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "exercises", indices = [Index("name")])
data class ExerciseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val bodyPart: BodyPart,
    val equipment: Equipment,
    val notes: String = "",
    val isCustom: Boolean = false,
    val isArchived: Boolean = false,
    val restSeconds: Int? = null,
    /** Rep range for progression targets; both null when the exercise has none. */
    val repMin: Int? = null,
    val repMax: Int? = null,
    /** Weight added once every working set reaches [repMax]; null uses the equipment default. */
    val incrementKg: Double? = null,
    /** Comma-separated [FocusMetric] names shown beside the exercise; null uses [defaultFocus], empty shows none. */
    val focusMetrics: String? = null,
    /** The [ProgressionEntity] you're on; null when the exercise has no progressions. */
    val currentProgressionId: Long? = null,
    /** The [MachineEntity] it was last done on, for counting plates; null when it's logged in kg. */
    val currentMachineId: Long? = null,
) {
    val tracking: TrackingType get() = equipment.tracking
}

/**
 * One step of an exercise's progression, easiest first (inverted hang: two hands, one hand,
 * fingertips...). Every step shares the exercise's tracking; goals are in its unit, reps or seconds.
 * A step with history is archived rather than deleted, so old sets keep their label.
 */
@Serializable
@Entity(tableName = "progressions", indices = [Index("exerciseId")])
data class ProgressionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val exerciseId: Long,
    /** Order within the exercise, 0 = easiest. */
    val position: Int,
    val name: String,
    /** Cues and supporting work. */
    val notes: String = "",
    /** Reps (seconds, for timed exercises) blank sets start at when this step has no history yet. */
    val startGoal: Int? = null,
    /** Reps or seconds every working set has to reach before moving on to the next step. */
    val advanceGoal: Int? = null,
    @ColumnInfo(defaultValue = "0") val isArchived: Boolean = false,
)

/**
 * A machine whose sets are counted in plates, because what a plate weighs isn't known (or didn't
 * use to be). One machine can serve several exercises, like a cable stack. Every exercise keeps
 * separate history, records and targets per machine, since a plate on one isn't a plate on another.
 */
@Serializable
@Entity(tableName = "machines")
data class MachineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** What one plate weighs, once known: gives its sets a [SetEntity.weightKg], so they count towards volume. */
    val plateKg: Double? = null,
    @ColumnInfo(defaultValue = "0") val isArchived: Boolean = false,
)

@Serializable
@Entity(tableName = "workouts", indices = [Index("startedAt")])
data class WorkoutEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val notes: String = "",
    val startedAt: Long,
    val endedAt: Long,
    val templateId: Long? = null,
    /** Heart rate during the workout (bpm) from Health Connect, preferring a wearable's; filled in by HealthSync.collectDaily. */
    val heartRateMin: Long? = null,
    val heartRateAvg: Long? = null,
    val heartRateMax: Long? = null,
    /** Time paused between [startedAt] and [endedAt], which doesn't count towards the duration. */
    @ColumnInfo(defaultValue = "0") val pausedMs: Long = 0,
) {
    val durationMillis: Long get() = (endedAt - startedAt - pausedMs).coerceAtLeast(0)
}

@Serializable
@Entity(
    tableName = "sets",
    foreignKeys = [
        ForeignKey(WorkoutEntity::class, ["id"], ["workoutId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("workoutId"), Index("exerciseId")],
)
data class SetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workoutId: Long,
    val exerciseId: Long,
    val exerciseIndex: Int,
    val setIndex: Int,
    val type: SetType = SetType.NORMAL,
    /** On a machine: [plates] times what one weighs, null until that's known. Kept up by [WorkoutDao.refreshPlateWeights]. */
    val weightKg: Double? = null,
    val reps: Int? = null,
    val seconds: Int? = null,
    val distanceKm: Double? = null,
    val prMask: Int = 0,
    val supersetId: Int? = null,
    val exerciseNote: String = "",
    val restSeconds: Int? = null,
    /** Reps in reserve, when the lifter gave it. */
    val rir: Int? = null,
    /** Reps done after each rest-pause; [reps] is the total, these included. */
    @ColumnInfo(defaultValue = "") val pauseReps: List<Int> = emptyList(),
    /** What the set aimed for, in reps or (timed exercises) seconds; see [SessionSet.goal]. */
    val goal: Int? = null,
    val goalKg: Double? = null,
    /** The [ProgressionEntity] the set was done at; null when the exercise had none. */
    val progressionId: Long? = null,
    /** The [MachineEntity] the set was done on, measured in [plates]; null for a set in kg. */
    val machineId: Long? = null,
    val plates: Double? = null,
    /** [goalKg] in plates. */
    val goalPlates: Double? = null,
) {
    /**
     * What records and progress go by, in the set's own unit: plates on a machine, else kg. Only
     * comparable between sets of one exercise on the same [machineId].
     */
    val load: Double? get() = if (machineId != null) plates else weightKg
    /** Reps before the first rest-pause. */
    val straightReps: Int get() = ((reps ?: 0) - pauseReps.sum()).coerceAtLeast(0)
    val volumeKg: Double get() = (weightKg ?: 0.0) * (reps ?: 0)
    /** [load] times reps. */
    val loadVolume: Double get() = (load ?: 0.0) * (reps ?: 0)
    /** Goes by [straightReps]: reps squeezed out after a pause would overstate strength. In the unit of [load]. */
    val oneRm: Double get() = estimatedOneRepMax(load ?: 0.0, straightReps)
}

class Converters {
    @TypeConverter fun fromInts(v: List<Int>): String = v.joinToString(",")
    @TypeConverter fun toInts(v: String): List<Int> = v.split(',').mapNotNull { it.trim().toIntOrNull() }
}

@Serializable
@Entity(tableName = "templates")
data class TemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val notes: String = "",
    /** JSON-encoded list of [SessionExercise]. */
    val exercisesJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long? = null,
    val position: Int = 0,
    /** A pool: a big list of exercises from which each workout draws [poolDraw], weighted and shuffled. */
    @ColumnInfo(defaultValue = "0") val isPool: Boolean = false,
    /** How many exercises a pool workout draws by default; null draws 6. */
    val poolDraw: Int? = null,
)

@Serializable
@Entity(tableName = "measurements", indices = [Index("kind", "takenAt"), Index("hcId", unique = true)])
data class MeasurementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: MeasureKind,
    val takenAt: Long,
    /** In the kind's base unit: kg, % or cm. */
    val value: Double,
    /** Health Connect record id when this came from another app. */
    val hcId: String? = null,
)

/**
 * One local day of activity and recovery from Health Connect. [id] is the day's epoch day (the
 * local date's `toEpochDay()`), and sleep counts on the day you woke up. Null fields had no data or weren't shared.
 */
@Serializable
@Entity(tableName = "health_days")
data class HealthDayEntity(
    @PrimaryKey val id: Long,
    /** ISO date, e.g. 2026-11-28. */
    val date: String,
    val steps: Long? = null,
    /** Average resting heart rate, bpm. */
    val restingHeartRate: Long? = null,
    /** Time asleep (awake stages excluded) in sessions that ended this day. */
    val sleepMinutes: Int? = null,
    /** Bedtime and wake time of the longest of those sessions. */
    val sleepStart: Long? = null,
    val sleepEnd: Long? = null,
    /** Minutes of workouts other apps recorded (runs, rides, watch sessions). */
    val exerciseMinutes: Int? = null,
    /** Heart rate over the day, bpm, from every sample. */
    val heartRateMin: Long? = null,
    val heartRateAvg: Long? = null,
    val heartRateMax: Long? = null,
    /** Average blood oxygen, %. */
    val spo2: Double? = null,
    /** Average heart-rate variability (RMSSD), ms. */
    val hrvMs: Double? = null,
    /** Active calories burned, kcal. */
    val activeKcal: Double? = null,
    /** Distance walked or run, metres. */
    val distanceM: Double? = null,
    /** Sleep stages, minutes, in the sessions counted in [sleepMinutes]; light includes unclassified sleep. */
    val sleepDeepMinutes: Int? = null,
    val sleepLightMinutes: Int? = null,
    val sleepRemMinutes: Int? = null,
    val sleepAwakeMinutes: Int? = null,
    /** When each stage began and ended in those sessions, encoded by [SleepTimeline]; null when the app recorded no stages. */
    val sleepStages: String? = null,
    /** App that recorded the day's steps and sleep: a band's companion app when it had data, else whatever Health Connect merged. */
    val source: String? = null,
)

/** A workout another app (a watch, a running app) wrote to Health Connect. */
@Serializable
@Entity(tableName = "health_sessions", indices = [Index("hcId", unique = true), Index("startedAt")])
data class HealthSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val hcId: String,
    val title: String,
    /** Health Connect's ExerciseSessionRecord exercise type. */
    val exerciseType: Int,
    /** A short name for the type: Run, Ride, Walk... */
    val typeLabel: String,
    val startedAt: Long,
    val endedAt: Long,
    /** The app that recorded it. */
    val source: String,
)

@Dao
interface HealthDao {
    @Query("SELECT * FROM health_days")
    suspend fun allDays(): List<HealthDayEntity>

    @Query("SELECT * FROM health_days WHERE id BETWEEN :from AND :to")
    suspend fun days(from: Long, to: Long): List<HealthDayEntity>

    @Query("SELECT * FROM health_days WHERE id BETWEEN :from AND :to ORDER BY id")
    fun observeDays(from: Long, to: Long): Flow<List<HealthDayEntity>>

    @Query("SELECT * FROM health_days ORDER BY id")
    fun observeAllDays(): Flow<List<HealthDayEntity>>

    @Query("SELECT * FROM health_sessions ORDER BY startedAt")
    fun observeAllSessions(): Flow<List<HealthSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertDays(d: List<HealthDayEntity>)

    @Query("DELETE FROM health_days WHERE id IN (:ids)")
    suspend fun deleteDays(ids: List<Long>)

    @Query("SELECT * FROM health_sessions")
    suspend fun allSessions(): List<HealthSessionEntity>

    @Query("SELECT * FROM health_sessions WHERE startedAt >= :from")
    suspend fun sessionsFrom(from: Long): List<HealthSessionEntity>

    @Query("SELECT * FROM health_sessions WHERE hcId IN (:hcIds)")
    suspend fun sessionsByHcId(hcIds: List<String>): List<HealthSessionEntity>

    @Insert suspend fun insertSessions(s: List<HealthSessionEntity>)
    @Update suspend fun updateSessions(s: List<HealthSessionEntity>)

    @Query("DELETE FROM health_sessions WHERE id IN (:ids)")
    suspend fun deleteSessions(ids: List<Long>)

    /** Brings days and sessions from [from] on in line with what Health Connect holds now, touching only what changed. */
    @Transaction
    suspend fun replaceFrom(fromDay: Long, toDay: Long, days: List<HealthDayEntity>, fromMillis: Long, reported: List<HealthSessionEntity>): Int {
        // Health Connect can report one record twice; the unique hcId index would fail the whole update.
        val sessions = reported.distinctBy { it.hcId }
        val oldDays = days(fromDay, toDay).associateBy { it.id }
        val newDays = days.associateBy { it.id }
        val changedDays = newDays.values.filter { oldDays[it.id] != it }
        val goneDays = oldDays.keys.filter { it !in newDays }
        if (changedDays.isNotEmpty()) upsertDays(changedDays)
        if (goneDays.isNotEmpty()) deleteDays(goneDays)

        // Match by hcId whatever the start time, so a session that moved into the window is updated, not inserted twice.
        val oldSessions = (sessionsFrom(fromMillis) + sessions.map { it.hcId }.chunked(500).flatMap { sessionsByHcId(it) }).associateBy { it.hcId }
        val fresh = sessions.associateBy { it.hcId }
        val added = sessions.filter { it.hcId !in oldSessions }
        val updated = sessions.mapNotNull { s -> oldSessions[s.hcId]?.let { old -> s.copy(id = old.id).takeIf { it != old } } }
        val gone = oldSessions.values.filter { it.startedAt >= fromMillis && it.hcId !in fresh }.map { it.id }
        if (added.isNotEmpty()) insertSessions(added)
        if (updated.isNotEmpty()) updateSessions(updated)
        if (gone.isNotEmpty()) deleteSessions(gone)
        return changedDays.size + goneDays.size + added.size + updated.size + gone.size
    }
}

data class SetWithWorkout(
    @Embedded val set: SetEntity,
    val startedAt: Long,
    val workoutName: String,
)

data class SetCount(val workoutId: Long, val sets: Int)

/** When an exercise was last done in workouts started from one template. */
data class ExerciseLastDone(val exerciseId: Long, val lastAt: Long)

/** Non-warm-up volume (weight x reps) logged for one exercise, all time. */
data class ExerciseVolume(val exerciseId: Long, val volumeKg: Double)

data class ExerciseUsage(val exerciseId: Long, val workouts: Int, val lastAt: Long)

@Dao
interface ProgressionDao {
    @Query("SELECT * FROM progressions ORDER BY exerciseId, position")
    fun observeAll(): Flow<List<ProgressionEntity>>

    @Query("SELECT * FROM progressions")
    suspend fun all(): List<ProgressionEntity>

    @Query("SELECT * FROM progressions WHERE exerciseId = :exerciseId ORDER BY position")
    suspend fun forExercise(exerciseId: Long): List<ProgressionEntity>

    @Query("SELECT * FROM progressions WHERE id = :id")
    suspend fun get(id: Long): ProgressionEntity?

    @Insert suspend fun insert(p: ProgressionEntity): Long
    @Update suspend fun update(p: List<ProgressionEntity>)

    @Query("DELETE FROM progressions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM sets WHERE progressionId = :id")
    suspend fun setCount(id: Long): Int

    /** Labels the exercise's sets logged before it had progressions with step [progressionId]. */
    @Query("UPDATE sets SET progressionId = :progressionId WHERE exerciseId = :exerciseId AND progressionId IS NULL")
    suspend fun assignUnassigned(exerciseId: Long, progressionId: Long)

    @Query("UPDATE exercises SET currentProgressionId = :progressionId WHERE id = :exerciseId")
    suspend fun setCurrent(exerciseId: Long, progressionId: Long?)
}

@Dao
interface MachineDao {
    @Query("SELECT * FROM machines ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<MachineEntity>>

    @Query("SELECT * FROM machines")
    suspend fun all(): List<MachineEntity>

    @Query("SELECT * FROM machines WHERE id = :id")
    suspend fun get(id: Long): MachineEntity?

    @Insert suspend fun insert(m: MachineEntity): Long
    @Update suspend fun update(m: MachineEntity)

    @Query("DELETE FROM machines WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM sets WHERE machineId = :id")
    suspend fun setCount(id: Long): Int

    @Query("UPDATE exercises SET currentMachineId = :machineId WHERE id = :exerciseId")
    suspend fun setCurrent(exerciseId: Long, machineId: Long?)

    @Query("UPDATE exercises SET currentMachineId = NULL WHERE currentMachineId = :id")
    suspend fun clearCurrent(id: Long)
}

@Dao
interface ExerciseDao {
    @Query("SELECT * FROM exercises WHERE isArchived = 0 ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<ExerciseEntity>>

    @Query("SELECT * FROM exercises")
    suspend fun all(): List<ExerciseEntity>

    @Query("SELECT * FROM exercises")
    fun observeEverything(): Flow<List<ExerciseEntity>>

    @Query("SELECT * FROM exercises WHERE id = :id")
    fun observe(id: Long): Flow<ExerciseEntity?>

    @Query("SELECT * FROM exercises WHERE id = :id")
    suspend fun get(id: Long): ExerciseEntity?

    @Insert suspend fun insert(e: ExerciseEntity): Long
    @Insert suspend fun insertAll(e: List<ExerciseEntity>): List<Long>
    @Update suspend fun update(e: ExerciseEntity)

    @Query(
        """SELECT s.exerciseId AS exerciseId, COUNT(DISTINCT s.workoutId) AS workouts, MAX(w.startedAt) AS lastAt
           FROM sets s JOIN workouts w ON w.id = s.workoutId GROUP BY s.exerciseId"""
    )
    fun observeUsage(): Flow<List<ExerciseUsage>>
}

@Dao
interface WorkoutDao {
    @Query("SELECT * FROM workouts ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<WorkoutEntity>>

    @Query("SELECT * FROM workouts ORDER BY startedAt DESC")
    suspend fun all(): List<WorkoutEntity>

    @Query("SELECT * FROM workouts WHERE id = :id")
    fun observe(id: Long): Flow<WorkoutEntity?>

    @Query("SELECT * FROM workouts WHERE id = :id")
    suspend fun get(id: Long): WorkoutEntity?

    @Query("SELECT COUNT(*) FROM workouts")
    suspend fun count(): Int

    @Query("SELECT * FROM sets")
    suspend fun allSets(): List<SetEntity>

    /** Sets of workouts started at or after [from], ordered by workout, exercise and set. */
    @Query(
        """SELECT * FROM sets WHERE workoutId IN (SELECT id FROM workouts WHERE startedAt >= :from)
           ORDER BY workoutId, exerciseIndex, setIndex"""
    )
    fun observeSetsSince(from: Long): Flow<List<SetEntity>>

    /** The [limit] newest sets that set a record (newest workout first). */
    @Query(
        """SELECT s.* FROM sets s JOIN workouts w ON w.id = s.workoutId WHERE s.prMask != 0
           ORDER BY w.startedAt DESC, s.workoutId, s.exerciseIndex, s.setIndex LIMIT :limit"""
    )
    fun observeRecentRecords(limit: Int): Flow<List<SetEntity>>

    @Query(
        """SELECT exerciseId, SUM(IFNULL(weightKg, 0) * IFNULL(reps, 0)) AS volumeKg
           FROM sets WHERE type != 'WARMUP' GROUP BY exerciseId"""
    )
    fun observeVolumeByExercise(): Flow<List<ExerciseVolume>>

    @Query("SELECT * FROM sets WHERE workoutId = :workoutId ORDER BY exerciseIndex, setIndex")
    fun observeSets(workoutId: Long): Flow<List<SetEntity>>

    @Query("SELECT * FROM sets WHERE workoutId = :workoutId ORDER BY exerciseIndex, setIndex")
    suspend fun sets(workoutId: Long): List<SetEntity>

    @Query(
        """SELECT s.*, w.startedAt AS startedAt, w.name AS workoutName FROM sets s
           JOIN workouts w ON w.id = s.workoutId WHERE s.exerciseId = :exerciseId
           ORDER BY w.startedAt DESC, s.workoutId, s.exerciseIndex, s.setIndex"""
    )
    fun observeExerciseSets(exerciseId: Long): Flow<List<SetWithWorkout>>

    @Query(
        """SELECT s.*, w.startedAt AS startedAt, w.name AS workoutName FROM sets s
           JOIN workouts w ON w.id = s.workoutId WHERE s.exerciseId IN (:exerciseIds)
           ORDER BY w.startedAt DESC, s.workoutId, s.exerciseIndex, s.setIndex"""
    )
    suspend fun exerciseSets(exerciseIds: List<Long>): List<SetWithWorkout>

    @Query("SELECT workoutId, COUNT(*) AS sets FROM sets GROUP BY workoutId")
    suspend fun setCounts(): List<SetCount>

    @Query(
        """SELECT s.exerciseId AS exerciseId, MAX(w.startedAt) AS lastAt
           FROM sets s JOIN workouts w ON w.id = s.workoutId WHERE w.templateId = :templateId GROUP BY s.exerciseId"""
    )
    suspend fun lastDoneFrom(templateId: Long): List<ExerciseLastDone>

    @Insert suspend fun insert(w: WorkoutEntity): Long
    @Insert suspend fun insertSets(s: List<SetEntity>)
    @Update suspend fun updateSets(s: List<SetEntity>)
    @Update suspend fun update(w: WorkoutEntity)

    @Query("SELECT * FROM workouts WHERE startedAt >= :from OR heartRateAvg IS NULL AND :all")
    suspend fun forHeartRate(from: Long, all: Boolean): List<WorkoutEntity>

    @Query("UPDATE workouts SET heartRateMin = :min, heartRateAvg = :avg, heartRateMax = :max WHERE id = :id")
    suspend fun setHeartRate(id: Long, min: Long?, avg: Long?, max: Long?)

    @Query("DELETE FROM workouts WHERE id = :id")
    suspend fun delete(id: Long)

    /**
     * Brings the kg of every set done on a machine in line with its plates: plates times the
     * machine's plate weight, or nothing while that's unknown. Sets in kg are never touched.
     */
    @Query(
        """UPDATE sets SET weightKg = plates * (SELECT plateKg FROM machines m WHERE m.id = sets.machineId)
           WHERE machineId IS NOT NULL AND weightKg IS NOT plates * (SELECT plateKg FROM machines m WHERE m.id = sets.machineId)"""
    )
    suspend fun refreshPlateWeights(): Int

    @Query("DELETE FROM sets WHERE id IN (:ids)")
    suspend fun deleteSets(ids: List<Long>)

    /**
     * Saves workout [w] as edited, with [sets] as all of its sets. Those that were in it keep their id
     * (0 for new ones), and unchanged ones aren't written: a set under a new id would come back a
     * second time with a cloud edit of the old one.
     */
    @Transaction
    suspend fun replace(w: WorkoutEntity, sets: List<SetEntity>) {
        update(w)
        val old = sets(w.id).associateBy { it.id }
        val claimed = mutableSetOf<Long>()
        val (kept, added) = sets.map { it.copy(workoutId = w.id) }.partition { it.id in old && claimed.add(it.id) }
        deleteSets((old.keys - claimed).toList())
        updateSets(kept.filter { it != old[it.id] })
        insertSets(added.map { it.copy(id = 0) })
    }

    @Transaction
    suspend fun insertWithSets(w: WorkoutEntity, sets: List<SetEntity>): Long {
        val id = insert(w)
        insertSets(sets.map { it.copy(id = 0, workoutId = id) })
        return id
    }

    @Query("SELECT id FROM workouts WHERE startedAt = :startedAt LIMIT 1")
    suspend fun idStartedAt(startedAt: Long): Long?

    /**
     * Inserts a finished live workout unless one with the same start time is already saved; a live
     * workout's start is to the millisecond, so a match means this one was saved before (a double
     * tap, or a kill before the in-progress file was cleared). Returns the id and whether it's new.
     */
    @Transaction
    suspend fun insertFinished(w: WorkoutEntity, sets: List<SetEntity>): Pair<Long, Boolean> =
        idStartedAt(w.startedAt)?.let { it to false } ?: (insertWithSets(w, sets) to true)
}

@Dao
interface TemplateDao {
    @Query("SELECT * FROM templates ORDER BY position, createdAt DESC")
    fun observeAll(): Flow<List<TemplateEntity>>

    @Query("SELECT * FROM templates")
    suspend fun all(): List<TemplateEntity>

    @Query("SELECT * FROM templates WHERE id = :id")
    suspend fun get(id: Long): TemplateEntity?

    @Insert suspend fun insert(t: TemplateEntity): Long
    @Update suspend fun update(t: TemplateEntity)

    @Query("DELETE FROM templates WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE templates SET lastUsedAt = :at WHERE id = :id")
    suspend fun markUsed(id: Long, at: Long)
}

@Dao
interface MeasurementDao {
    @Query("SELECT * FROM measurements ORDER BY takenAt DESC")
    fun observeAll(): Flow<List<MeasurementEntity>>

    @Query("SELECT * FROM measurements")
    suspend fun all(): List<MeasurementEntity>

    @Insert suspend fun insert(m: MeasurementEntity): Long
    @Update suspend fun update(m: MeasurementEntity)

    @Query("SELECT * FROM measurements WHERE hcId = :hcId")
    suspend fun byHcId(hcId: String): MeasurementEntity?

    @Query("DELETE FROM measurements WHERE id = :id")
    suspend fun delete(id: Long)

    /** Measurements that came from Health Connect. */
    @Query("SELECT * FROM measurements WHERE hcId IS NOT NULL")
    suspend fun imported(): List<MeasurementEntity>

    @Query("DELETE FROM measurements WHERE hcId = :hcId")
    suspend fun deleteByHcId(hcId: String)
}

@Dao
interface MaintenanceDao {
    @Query("DELETE FROM sets") suspend fun clearSets()
    @Query("DELETE FROM workouts") suspend fun clearWorkouts()
    @Query("DELETE FROM templates") suspend fun clearTemplates()
    @Query("DELETE FROM exercises") suspend fun clearExercises()
    @Query("DELETE FROM measurements") suspend fun clearMeasurements()
    @Query("DELETE FROM progressions") suspend fun clearProgressions()
    @Query("DELETE FROM machines") suspend fun clearMachines()
    @Query("DELETE FROM health_days") suspend fun clearHealthDays()
    @Query("DELETE FROM health_sessions") suspend fun clearHealthSessions()
    @Insert suspend fun insertExercises(e: List<ExerciseEntity>)
    @Insert suspend fun insertWorkouts(w: List<WorkoutEntity>)
    @Insert suspend fun insertSets(s: List<SetEntity>)
    @Insert suspend fun insertTemplates(t: List<TemplateEntity>)
    @Insert suspend fun insertMeasurements(m: List<MeasurementEntity>)
    @Insert suspend fun insertProgressions(p: List<ProgressionEntity>)
    @Insert suspend fun insertMachines(m: List<MachineEntity>)
}

/**
 * When each row of a cloud-synced table last changed here, kept by SQLite triggers ([StampTriggers])
 * so no entity needs a timestamp of its own. Two-way sync compares these with the cloud's change
 * times: for each row the newer change wins. A deleted row keeps its stamp, for sending the delete.
 */
@Entity(tableName = "sync_stamps", primaryKeys = ["tableName", "rowId"])
data class SyncStampEntity(val tableName: String, val rowId: Long, val changedAt: Long)

/** Writes for applying cloud changes. Upserts update in place: REPLACE would delete a workout's sets through the cascade. */
@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_stamps WHERE tableName = :table AND rowId IN (:ids)")
    suspend fun stamps(table: String, ids: List<Long>): List<SyncStampEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun setStamps(s: List<SyncStampEntity>)

    @Upsert suspend fun upsertExercises(e: List<ExerciseEntity>)
    @Upsert suspend fun upsertProgressions(p: List<ProgressionEntity>)
    @Upsert suspend fun upsertMachines(m: List<MachineEntity>)
    @Upsert suspend fun upsertWorkouts(w: List<WorkoutEntity>)
    @Upsert suspend fun upsertSets(s: List<SetEntity>)
    @Upsert suspend fun upsertTemplates(t: List<TemplateEntity>)
    @Upsert suspend fun upsertMeasurements(m: List<MeasurementEntity>)

    @Query("DELETE FROM exercises WHERE id IN (:ids)") suspend fun deleteExercises(ids: List<Long>)
    @Query("DELETE FROM progressions WHERE id IN (:ids)") suspend fun deleteProgressions(ids: List<Long>)
    @Query("DELETE FROM machines WHERE id IN (:ids)") suspend fun deleteMachines(ids: List<Long>)
    @Query("DELETE FROM workouts WHERE id IN (:ids)") suspend fun deleteWorkouts(ids: List<Long>)
    @Query("DELETE FROM sets WHERE id IN (:ids)") suspend fun deleteSets(ids: List<Long>)
    @Query("DELETE FROM templates WHERE id IN (:ids)") suspend fun deleteTemplates(ids: List<Long>)
    @Query("DELETE FROM measurements WHERE id IN (:ids)") suspend fun deleteMeasurements(ids: List<Long>)

    @Query("SELECT id FROM workouts WHERE id IN (:ids)") suspend fun workoutIds(ids: List<Long>): List<Long>
    @Query("SELECT * FROM sets WHERE id IN (:ids)") suspend fun sets(ids: List<Long>): List<SetEntity>
    @Query("SELECT * FROM measurements WHERE id IN (:ids)") suspend fun measurements(ids: List<Long>): List<MeasurementEntity>
}

/**
 * Keeps [SyncStampEntity] up to date: after any insert, update or delete in a synced table, the
 * row's stamp becomes now. Created when the database opens, so every write path is covered,
 * Room's and raw SQL alike, cascades included.
 */
object StampTriggers : RoomDatabase.Callback() {
    val tables = listOf("exercises", "progressions", "machines", "workouts", "sets", "templates", "measurements")

    /**
     * Forgets stamps of rows deleted before [before]; their deletes reached the cloud long ago. A
     * statement per table: one for all of them looks through every row again for each stamp.
     */
    suspend fun prune(db: AppDatabase, before: Long) = db.withTransaction {
        for (t in tables) db.openHelper.writableDatabase.execSQL(
            "DELETE FROM sync_stamps WHERE tableName = '$t' AND changedAt < ? AND rowId NOT IN (SELECT id FROM $t)", arrayOf<Any>(before),
        )
    }

    /** Now in epoch milliseconds, in SQLite. */
    const val NOW = "CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)"

    /**
     * Made again on every open, so a change here reaches existing installs. The body deletes then
     * inserts: a trigger's own INSERT OR REPLACE would take the outer statement's conflict rule
     * (ABORT for Room's @Insert and @Update) and fail on a row that already has a stamp.
     */
    override fun onOpen(db: SupportSQLiteDatabase) {
        for (t in tables) for ((event, row) in listOf("INSERT" to "NEW", "UPDATE" to "NEW", "DELETE" to "OLD")) {
            val name = "stamp_${t}_${event.lowercase()}"
            db.execSQL("DROP TRIGGER IF EXISTS $name")
            db.execSQL(
                "CREATE TRIGGER $name AFTER $event ON $t BEGIN " +
                    "DELETE FROM sync_stamps WHERE tableName = '$t' AND rowId = $row.id; " +
                    "INSERT INTO sync_stamps (tableName, rowId, changedAt) VALUES ('$t', $row.id, $NOW); END",
            )
        }
    }
}

@Database(
    entities = [
        ExerciseEntity::class, WorkoutEntity::class, SetEntity::class, TemplateEntity::class, MeasurementEntity::class,
        HealthDayEntity::class, HealthSessionEntity::class, ProgressionEntity::class, SyncStampEntity::class,
        MachineEntity::class,
    ],
    version = 14,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11), AutoMigration(from = 11, to = 12), AutoMigration(from = 12, to = 13), AutoMigration(from = 13, to = 14)],
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun exercises(): ExerciseDao
    abstract fun workouts(): WorkoutDao
    abstract fun templates(): TemplateDao
    abstract fun measurements(): MeasurementDao
    abstract fun maintenance(): MaintenanceDao
    abstract fun health(): HealthDao
    abstract fun progressions(): ProgressionDao
    abstract fun machines(): MachineDao
    abstract fun sync(): SyncDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "stronger.db").addCallback(StampTriggers).build()
    }
}
