package app.stronger.data

import androidx.room.withTransaction
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** The newest backup format this app writes and can restore. */
const val BACKUP_VERSION = 5

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Backup(
    // Always written, though it's the default: an older app must see it can't hold everything in here.
    @EncodeDefault val version: Int = BACKUP_VERSION,
    val exportedAt: Long = System.currentTimeMillis(),
    val settings: AppSettings,
    val exercises: List<ExerciseEntity>,
    val workouts: List<WorkoutEntity>,
    val sets: List<SetEntity>,
    val templates: List<TemplateEntity>,
    val measurements: List<MeasurementEntity> = emptyList(),
    /** Added in format 3. */
    val progressions: List<ProgressionEntity> = emptyList(),
    /** Added in format 4, with the sets' plates. */
    val machines: List<MachineEntity> = emptyList(),
    /** Added in format 5: what Health Connect gave, since it may not keep it as long. Null in older backups. */
    val healthDays: List<HealthDayEntity>? = null,
    val healthSessions: List<HealthSessionEntity>? = null,
)

class BackupManager(private val repo: Repository) {
    suspend fun export(): String {
        val db = repo.database
        val settings = repo.settings.current()
        // In one transaction, so a change halfway can't leave sets without their workout, which restore refuses.
        val backup = db.withTransaction {
            Backup(
                settings = settings,
                exercises = db.exercises().all(),
                workouts = db.workouts().all(),
                sets = db.workouts().allSets(),
                templates = db.templates().all(),
                measurements = db.measurements().all(),
                progressions = db.progressions().all(),
                machines = db.machines().all(),
                healthDays = db.health().allDays(),
                healthSessions = db.health().allSessions(),
            )
        }
        return AppJson.encodeToString(backup)
    }

    suspend fun restore(json: String): Backup {
        val backup = AppJson.decodeFromString<Backup>(json)
        require(backup.version <= BACKUP_VERSION) { "This backup is from a newer version of Stronger (format ${backup.version})" }
        val workoutIds = backup.workouts.map { it.id }.toSet()
        require(backup.sets.all { it.workoutId in workoutIds }) { "The backup has sets that belong to no workout" }
        val db = repo.database
        val m = db.maintenance()
        db.withTransaction {
            m.clearSets(); m.clearWorkouts(); m.clearTemplates(); m.clearProgressions(); m.clearMachines(); m.clearExercises(); m.clearMeasurements()
            m.insertExercises(backup.exercises)
            m.insertProgressions(backup.progressions)
            m.insertMachines(backup.machines)
            m.insertWorkouts(backup.workouts)
            m.insertSets(backup.sets)
            m.insertTemplates(backup.templates)
            m.insertMeasurements(backup.measurements)
            // An older backup says nothing about health history, so what's here stays.
            backup.healthDays?.let { m.clearHealthDays(); db.health().upsertDays(it) }
            backup.healthSessions?.let { m.clearHealthSessions(); db.health().insertSessions(it) }
        }
        repo.settings.update { backup.settings }
        // Imported Health Connect ids may not exist on this phone; re-read from scratch.
        repo.settings.setHealthToken(null)
        return backup
    }
}
