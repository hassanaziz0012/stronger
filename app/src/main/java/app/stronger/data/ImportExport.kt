package app.stronger.data

import androidx.room.withTransaction
import kotlinx.serialization.Serializable

/** The newest backup format this app writes and can restore. */
const val BACKUP_VERSION = 3

@Serializable
data class Backup(
    val version: Int = BACKUP_VERSION,
    val exportedAt: Long = System.currentTimeMillis(),
    val settings: AppSettings,
    val exercises: List<ExerciseEntity>,
    val workouts: List<WorkoutEntity>,
    val sets: List<SetEntity>,
    val templates: List<TemplateEntity>,
    val measurements: List<MeasurementEntity> = emptyList(),
    /** Added in format 3. */
    val progressions: List<ProgressionEntity> = emptyList(),
)

class BackupManager(private val repo: Repository) {
    suspend fun export(): String {
        val db = repo.database
        return AppJson.encodeToString(
            Backup(
                settings = repo.settings.current(),
                exercises = db.exercises().all(),
                workouts = db.workouts().all(),
                sets = db.workouts().allSets(),
                templates = db.templates().all(),
                measurements = db.measurements().all(),
                progressions = db.progressions().all(),
            )
        )
    }

    suspend fun restore(json: String): Backup {
        val backup = AppJson.decodeFromString<Backup>(json)
        require(backup.version <= BACKUP_VERSION) { "This backup is from a newer version of Stronger (format ${backup.version})" }
        val workoutIds = backup.workouts.map { it.id }.toSet()
        require(backup.sets.all { it.workoutId in workoutIds }) { "The backup has sets that belong to no workout" }
        val db = repo.database
        val m = db.maintenance()
        db.withTransaction {
            m.clearSets(); m.clearWorkouts(); m.clearTemplates(); m.clearProgressions(); m.clearExercises(); m.clearMeasurements()
            m.insertExercises(backup.exercises)
            m.insertProgressions(backup.progressions)
            m.insertWorkouts(backup.workouts)
            m.insertSets(backup.sets)
            m.insertTemplates(backup.templates)
            m.insertMeasurements(backup.measurements)
        }
        repo.settings.update { backup.settings }
        // Imported Health Connect ids may not exist on this phone; re-read from scratch.
        repo.settings.setHealthToken(null)
        return backup
    }
}
