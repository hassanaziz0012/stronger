package app.stronger.data

import android.content.Context
import android.util.Log
import androidx.room.InvalidationTracker
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.stronger.BuildConfig
import app.stronger.container
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// ---------------- Pure parts: rows, diffing, batching ----------------

/** Tables mirrored to the cloud, in the order they're sent. */
val CloudTables = listOf("exercises", "progressions", "machines", "workouts", "sets", "templates", "measurements", "health_days", "health_sessions")

private fun Boolean.bit() = if (this) 1 else 0

// Columns for counting plates are left out while unused, so rows without them are sent exactly as before:
// nothing is sent again after the update, and a server from before plates keeps accepting them.

fun ExerciseEntity.cloudRow() = buildJsonObject {
    put("id", id); put("name", name); put("body_part", bodyPart.name); put("equipment", equipment.name)
    put("tracking", tracking.name); put("notes", notes); put("is_custom", isCustom.bit()); put("is_archived", isArchived.bit())
    put("rest_seconds", restSeconds); put("rep_min", repMin); put("rep_max", repMax); put("increment_kg", incrementKg)
    put("focus_metrics", focusMetrics); put("current_progression_id", currentProgressionId)
    if (currentMachineId != null) put("current_machine_id", currentMachineId)
}

fun ProgressionEntity.cloudRow() = buildJsonObject {
    put("id", id); put("exercise_id", exerciseId); put("position", position); put("name", name); put("notes", notes)
    put("start_goal", startGoal); put("advance_goal", advanceGoal); put("is_archived", isArchived.bit())
}

fun MachineEntity.cloudRow() = buildJsonObject {
    put("id", id); put("name", name); put("plate_kg", plateKg); put("is_archived", isArchived.bit())
}

fun WorkoutEntity.cloudRow() = buildJsonObject {
    put("id", id); put("name", name); put("notes", notes); put("started_at", startedAt); put("ended_at", endedAt); put("template_id", templateId)
    put("heart_rate_min", heartRateMin); put("heart_rate_avg", heartRateAvg); put("heart_rate_max", heartRateMax)
    put("paused_ms", pausedMs)
}

fun SetEntity.cloudRow() = buildJsonObject {
    put("id", id); put("workout_id", workoutId); put("exercise_id", exerciseId); put("exercise_index", exerciseIndex)
    put("set_index", setIndex); put("type", type.name); put("weight_kg", weightKg); put("reps", reps); put("seconds", seconds)
    put("distance_km", distanceKm); put("pr_mask", prMask); put("superset_id", supersetId); put("exercise_note", exerciseNote)
    put("rest_seconds", restSeconds); put("rir", rir); put("pause_reps", JsonArray(pauseReps.map(::JsonPrimitive)))
    put("goal", goal); put("goal_kg", goalKg); put("progression_id", progressionId)
    if (machineId != null) put("machine_id", machineId)
    if (plates != null) put("plates", plates)
    if (goalPlates != null) put("goal_plates", goalPlates)
}

/** The exercises column holds the template's JSON as text, so the server stores it as-is. */
fun TemplateEntity.cloudRow() = buildJsonObject {
    put("id", id); put("name", name); put("notes", notes); put("exercises", exercisesJson)
    put("created_at", createdAt); put("last_used_at", lastUsedAt); put("position", position)
    put("is_pool", isPool.bit()); put("pool_draw", poolDraw)
}

fun MeasurementEntity.cloudRow() = buildJsonObject {
    put("id", id); put("kind", kind.name); put("taken_at", takenAt); put("value", value); put("hc_id", hcId)
}

fun HealthDayEntity.cloudRow() = buildJsonObject {
    put("id", id); put("date", date); put("steps", steps); put("resting_heart_rate", restingHeartRate)
    put("sleep_minutes", sleepMinutes); put("sleep_start", sleepStart); put("sleep_end", sleepEnd); put("exercise_minutes", exerciseMinutes)
    put("heart_rate_min", heartRateMin); put("heart_rate_avg", heartRateAvg); put("heart_rate_max", heartRateMax)
    put("spo2", spo2); put("hrv_ms", hrvMs); put("active_kcal", activeKcal); put("distance_m", distanceM)
    put("sleep_deep_minutes", sleepDeepMinutes); put("sleep_light_minutes", sleepLightMinutes)
    put("sleep_rem_minutes", sleepRemMinutes); put("sleep_awake_minutes", sleepAwakeMinutes)
    put("sleep_stages", sleepStages); put("source", source)
}

fun HealthSessionEntity.cloudRow() = buildJsonObject {
    put("id", id); put("hc_id", hcId); put("title", title); put("exercise_type", exerciseType); put("type_label", typeLabel)
    put("started_at", startedAt); put("ended_at", endedAt); put("source", source)
}

/** Every mirrored row, keyed by table then id, each already encoded the way it's sent. */
typealias Snapshot = Map<String, Map<Long, String>>

/** What the cloud last acknowledged: table -> id -> hash of the row it holds. */
typealias Manifest = Map<String, Map<Long, String>>

fun rowHash(json: String): String =
    MessageDigest.getInstance("SHA-256").digest(json.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

data class SyncPlan(
    val upserts: Map<String, List<Pair<Long, String>>>,
    val deletes: Map<String, List<Long>>,
) {
    val rows get() = upserts.values.sumOf { it.size } + deletes.values.sumOf { it.size }
    val isEmpty get() = rows == 0
}

/**
 * Rows that are new or changed since the cloud last saw them, and ids it holds that are gone here.
 * Only [tables] are compared: a table that wasn't read this time is left as the manifest has it.
 */
fun planSync(snapshot: Snapshot, manifest: Manifest, tables: Collection<String> = CloudTables): SyncPlan {
    val upserts = mutableMapOf<String, List<Pair<Long, String>>>()
    val deletes = mutableMapOf<String, List<Long>>()
    for (table in CloudTables.filter { it in tables }) {
        val now = snapshot[table].orEmpty()
        val sent = manifest[table].orEmpty()
        val changed = now.entries.filter { (id, json) -> sent[id] != rowHash(json) }.map { it.key to it.value }
        val gone = sent.keys.filter { it !in now }.sorted()
        if (changed.isNotEmpty()) upserts[table] = changed
        if (gone.isNotEmpty()) deletes[table] = gone
    }
    return SyncPlan(upserts, deletes)
}

/** One request's worth of a plan: at most [maxRows] rows and roughly [maxBytes] of JSON. */
data class SyncBatch(val upserts: Map<String, List<Pair<Long, String>>>, val deletes: Map<String, List<Long>>)

fun SyncPlan.batches(maxRows: Int = 2000, maxBytes: Int = 1_500_000): List<SyncBatch> {
    val out = mutableListOf<SyncBatch>()
    var up = mutableMapOf<String, MutableList<Pair<Long, String>>>()
    var del = mutableMapOf<String, MutableList<Long>>()
    var rows = 0; var bytes = 0
    fun flush() {
        if (rows > 0) out += SyncBatch(up, del)
        up = mutableMapOf(); del = mutableMapOf(); rows = 0; bytes = 0
    }
    for ((table, ids) in deletes) for (id in ids) {
        if (rows >= maxRows) flush()
        del.getOrPut(table) { mutableListOf() } += id
        rows++; bytes += 12
    }
    for ((table, list) in upserts) for (row in list) {
        if (rows >= maxRows || (rows > 0 && bytes + row.second.length > maxBytes)) flush()
        up.getOrPut(table) { mutableListOf() } += row
        rows++; bytes += row.second.length + 1
    }
    flush()
    return out
}

/** Tables both the phone and the cloud may change: their rows carry change times, and the newest change wins. */
val EditableTables = StampTriggers.tables

/**
 * The request body for one batch. Rows of [EditableTables] carry `_t`, when they last changed here
 * ([stamps], else [now]), and deletes go as {id, _t}, so the server keeps whichever change is newer.
 * [throughRev] is the last cloud change pulled, so the server can refuse a reset that would lose newer ones.
 */
fun syncBody(
    batch: SyncBatch?,
    meta: Map<String, String>,
    reset: Boolean,
    verify: Boolean,
    stamps: Map<String, Map<Long, Long>> = emptyMap(),
    throughRev: Long = 0,
    now: Long = System.currentTimeMillis(),
): String = buildString {
    append("{\"reset\":").append(reset).append(",\"verify\":").append(verify).append(",\"through_rev\":").append(throughRev)
    append(",\"meta\":").append(JsonObject(meta.mapValues { JsonPrimitive(it.value) }))
    if (batch != null) {
        append(",\"upserts\":{")
        batch.upserts.entries.forEachIndexed { i, (table, rows) ->
            if (i > 0) append(',')
            append('"').append(table).append("\":[")
            val timed = table in EditableTables
            rows.forEachIndexed { j, (id, json) ->
                if (j > 0) append(',')
                // Rows are objects encoded by cloudRow(): add the time before the closing brace.
                if (timed) append(json, 0, json.length - 1).append(",\"_t\":").append(stamps[table]?.get(id) ?: now).append('}') else append(json)
            }
            append(']')
        }
        append("},\"deletes\":{")
        batch.deletes.entries.forEachIndexed { i, (table, ids) ->
            if (i > 0) append(',')
            append('"').append(table).append("\":")
            if (table in EditableTables) append(ids.joinToString(",", "[", "]") { "{\"id\":$it,\"_t\":${stamps[table]?.get(it) ?: now}}" })
            else append(ids.joinToString(",", "[", "]"))
        }
        append('}')
    }
    append('}')
}

// ---------------- Cloud changes coming down ----------------

private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.double(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
private fun JsonObject.bool(k: String) = int(k) == 1 || (this[k] as? JsonPrimitive)?.booleanOrNull == true

/** A JSON list of whole numbers, sent as an array or as its text. */
private fun JsonObject.ints(k: String): List<Int> {
    val v = this[k] ?: return emptyList()
    val array = (v as? JsonArray) ?: (v as? JsonPrimitive)?.contentOrNull?.let { runCatching { Json.parseToJsonElement(it) as? JsonArray }.getOrNull() }
    return array?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.orEmpty()
}

/** Rows as the Worker stores them, back into entities. Throws on a row the phone can't hold (a missing column, an unknown enum). */
fun exerciseFromCloud(r: JsonObject) = ExerciseEntity(
    id = r.long("id")!!, name = r.text("name")!!, bodyPart = BodyPart.valueOf(r.text("body_part")!!),
    equipment = Equipment.valueOf(r.text("equipment")!!), notes = r.text("notes") ?: "", isCustom = r.bool("is_custom"),
    isArchived = r.bool("is_archived"), restSeconds = r.int("rest_seconds"), repMin = r.int("rep_min"), repMax = r.int("rep_max"),
    incrementKg = r.double("increment_kg"), focusMetrics = r.text("focus_metrics"), currentProgressionId = r.long("current_progression_id"),
    currentMachineId = r.long("current_machine_id"),
)

fun progressionFromCloud(r: JsonObject) = ProgressionEntity(
    id = r.long("id")!!, exerciseId = r.long("exercise_id")!!, position = r.int("position")!!, name = r.text("name")!!,
    notes = r.text("notes") ?: "", startGoal = r.int("start_goal"), advanceGoal = r.int("advance_goal"), isArchived = r.bool("is_archived"),
)

fun machineFromCloud(r: JsonObject) = MachineEntity(
    id = r.long("id")!!, name = r.text("name")!!, plateKg = r.double("plate_kg"), isArchived = r.bool("is_archived"),
)

fun workoutFromCloud(r: JsonObject) = WorkoutEntity(
    id = r.long("id")!!, name = r.text("name")!!, notes = r.text("notes") ?: "", startedAt = r.long("started_at")!!,
    endedAt = r.long("ended_at")!!, templateId = r.long("template_id"), heartRateMin = r.long("heart_rate_min"),
    heartRateAvg = r.long("heart_rate_avg"), heartRateMax = r.long("heart_rate_max"), pausedMs = r.long("paused_ms") ?: 0,
)

fun setFromCloud(r: JsonObject) = SetEntity(
    id = r.long("id")!!, workoutId = r.long("workout_id")!!, exerciseId = r.long("exercise_id")!!, exerciseIndex = r.int("exercise_index")!!,
    setIndex = r.int("set_index")!!, type = SetType.valueOf(r.text("type") ?: "NORMAL"), weightKg = r.double("weight_kg"), reps = r.int("reps"),
    seconds = r.int("seconds"), distanceKm = r.double("distance_km"), prMask = r.int("pr_mask") ?: 0, supersetId = r.int("superset_id"),
    exerciseNote = r.text("exercise_note") ?: "", restSeconds = r.int("rest_seconds"), rir = r.int("rir"), pauseReps = r.ints("pause_reps"),
    goal = r.int("goal"), goalKg = r.double("goal_kg"), progressionId = r.long("progression_id"),
    machineId = r.long("machine_id"), plates = r.double("plates"), goalPlates = r.double("goal_plates"),
)

fun templateFromCloud(r: JsonObject) = TemplateEntity(
    id = r.long("id")!!, name = r.text("name")!!, notes = r.text("notes") ?: "", exercisesJson = r.text("exercises") ?: "[]",
    createdAt = r.long("created_at")!!, lastUsedAt = r.long("last_used_at"), position = r.int("position") ?: 0,
    isPool = r.bool("is_pool"), poolDraw = r.int("pool_draw"),
)

fun measurementFromCloud(r: JsonObject) = MeasurementEntity(
    id = r.long("id")!!, kind = MeasureKind.valueOf(r.text("kind")!!), takenAt = r.long("taken_at")!!, value = r.double("value")!!,
    hcId = r.text("hc_id"),
)

/** What applying cloud changes did, for the follow-up work the app does after its own edits. */
data class CloudApplied(
    /** Rows written or deleted. */
    val rows: Int = 0,
    val tables: Set<String> = emptySet(),
    /** Exercises whose record trophies may have changed. */
    val exerciseIds: Set<Long> = emptySet(),
    /** Workouts added or changed (their sets included), and deleted, for Health Connect. */
    val workoutsSaved: Set<Long> = emptySet(),
    val workoutsDeleted: Set<Long> = emptySet(),
    val measurementsSaved: List<MeasurementEntity> = emptyList(),
    val measurementsDeleted: List<MeasurementEntity> = emptyList(),
    /** The follow-up to an earlier pull was cut short, and which rows it was for isn't known: do it for everything. */
    val unfinished: Boolean = false,
)

/**
 * Applies cloud changes ({table: [{id, t, deleted, row}]}) in one transaction: a change goes in
 * only if it's newer than this row's last change here, and the row's stamp becomes the cloud's
 * time, so the row goes back up unchanged and the server sees it's the same change.
 */
suspend fun applyCloudChanges(db: AppDatabase, changes: JsonObject): CloudApplied = db.withTransaction {
    val dao = db.sync()
    class Incoming(val id: Long, val t: Long, val row: JsonObject?)
    val byTable = EditableTables.associateWith { t ->
        (changes[t] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.long("id") ?: return@mapNotNull null
            val time = o.long("t") ?: return@mapNotNull null
            Incoming(id, time, if ((o["deleted"] as? JsonPrimitive)?.booleanOrNull == true) null else o["row"] as? JsonObject)
        }
    }
    // Only what's newer than the phone's own last change of the row.
    val newer = byTable.mapValues { (table, list) ->
        val local = list.map { it.id }.chunked(500).flatMap { dao.stamps(table, it) }.associate { it.rowId to it.changedAt }
        list.filter { (local[it.id] ?: Long.MIN_VALUE) < it.t }
    }
    var rows = 0
    val tables = mutableSetOf<String>()
    val exerciseIds = mutableSetOf<Long>()
    val workoutsSaved = mutableSetOf<Long>()
    val workoutsDeleted = mutableSetOf<Long>()
    val measurementsSaved = mutableListOf<MeasurementEntity>()
    val measurementsDeleted = mutableListOf<MeasurementEntity>()
    val stamps = mutableListOf<SyncStampEntity>()
    fun done(table: String, c: Incoming) { rows++; tables += table; stamps += SyncStampEntity(table, c.id, c.t) }

    // Adds and changes, parents first.
    for (table in EditableTables) {
        val list = newer.getValue(table).filter { it.row != null }
        if (list.isEmpty()) continue
        val decoded = list.mapNotNull { c -> runCatching { c to c.row!! }.getOrNull() }
        when (table) {
            "exercises" -> decoded.mapNotNull { (c, r) -> runCatching { exerciseFromCloud(r) }.getOrNull()?.let { c to it } }.let { ok ->
                dao.upsertExercises(ok.map { it.second }); ok.forEach { (c, e) -> done(table, c); exerciseIds += e.id }
            }
            "progressions" -> decoded.mapNotNull { (c, r) -> runCatching { progressionFromCloud(r) }.getOrNull()?.let { c to it } }.let { ok ->
                dao.upsertProgressions(ok.map { it.second }); ok.forEach { (c, p) -> done(table, c); exerciseIds += p.exerciseId }
            }
            "machines" -> decoded.mapNotNull { (c, r) -> runCatching { machineFromCloud(r) }.getOrNull()?.let { c to it } }.let { ok ->
                dao.upsertMachines(ok.map { it.second }); ok.forEach { (c, _) -> done(table, c) }
            }
            "workouts" -> decoded.mapNotNull { (c, r) -> runCatching { workoutFromCloud(r) }.getOrNull()?.let { c to it } }.let { ok ->
                dao.upsertWorkouts(ok.map { it.second }); ok.forEach { (c, w) -> done(table, c); workoutsSaved += w.id }
            }
            "sets" -> {
                val ok = decoded.mapNotNull { (c, r) -> runCatching { setFromCloud(r) }.getOrNull()?.let { c to it } }
                // A set needs its workout here (a foreign key); one whose workout is gone waits for the cloud to catch up.
                val workouts = ok.map { it.second.workoutId }.distinct().chunked(500).flatMap { dao.workoutIds(it) }.toSet()
                val fits = ok.filter { it.second.workoutId in workouts }
                val old = fits.map { it.first.id }.chunked(500).flatMap { dao.sets(it) }
                dao.upsertSets(fits.map { it.second })
                fits.forEach { (c, s) -> done(table, c); exerciseIds += s.exerciseId; workoutsSaved += s.workoutId }
                old.forEach { exerciseIds += it.exerciseId; workoutsSaved += it.workoutId }
            }
            "templates" -> decoded.mapNotNull { (c, r) -> runCatching { templateFromCloud(r) }.getOrNull()?.let { c to it } }.let { ok ->
                dao.upsertTemplates(ok.map { it.second }); ok.forEach { (c, _) -> done(table, c) }
            }
            "measurements" -> decoded.mapNotNull { (c, r) -> runCatching { measurementFromCloud(r) }.getOrNull()?.let { c to it } }.let { ok ->
                dao.upsertMeasurements(ok.map { it.second }); ok.forEach { (c, m) -> done(table, c); measurementsSaved += m }
            }
        }
    }

    // Deletes, children first.
    for (table in EditableTables.reversed()) {
        val list = newer.getValue(table).filter { it.row == null }
        if (list.isEmpty()) continue
        val ids = list.map { it.id }
        ids.chunked(500).forEach { part ->
            when (table) {
                "exercises" -> { dao.deleteExercises(part); exerciseIds -= part.toSet() }
                "progressions" -> dao.deleteProgressions(part)
                "machines" -> dao.deleteMachines(part)
                "workouts" -> {
                    // Deleting a workout takes its sets (the cascade); their exercises' records change.
                    db.workouts().let { w -> part.forEach { id -> w.sets(id).forEach { s -> exerciseIds += s.exerciseId } } }
                    val existing = dao.workoutIds(part)
                    dao.deleteWorkouts(part)
                    workoutsDeleted += existing
                    workoutsSaved -= existing.toSet()
                }
                "sets" -> {
                    dao.sets(part).forEach { exerciseIds += it.exerciseId; workoutsSaved += it.workoutId }
                    dao.deleteSets(part)
                }
                "templates" -> dao.deleteTemplates(part)
                "measurements" -> {
                    measurementsDeleted += dao.measurements(part)
                    dao.deleteMeasurements(part)
                }
            }
        }
        list.forEach { done(table, it) }
    }
    // Last, so the triggers' stamps (now) give way to the cloud's times.
    if (stamps.isNotEmpty()) dao.setStamps(stamps)
    CloudApplied(rows, tables, exerciseIds, workoutsSaved - workoutsDeleted, workoutsDeleted, measurementsSaved, measurementsDeleted)
}

// ---------------- The syncing service ----------------

data class CloudConfig(val url: String = "", val token: String = "") {
    val configured get() = url.isNotBlank() && token.isNotBlank()
}

/** Workouts on the server and on this phone, when connecting would replace more than the phone has. */
data class CloudLoss(val cloud: Int, val phone: Int)

data class CloudStatus(
    val config: CloudConfig = CloudConfig(),
    val syncing: Boolean = false,
    val lastSyncAt: Long? = null,
    /** Why the last attempt failed; null after a success. */
    val error: String? = null,
    /** Rows the cloud holds, as of the last check. */
    val rows: Int? = null,
)

/** How one sync ended, for the toast that reports it. */
sealed interface SyncResult {
    /** [sent] rows went up and [received] cloud changes came down; both 0 means the two already matched. */
    data class Done(val sent: Int, val received: Int = 0) : SyncResult
    data class Failed(val message: String?) : SyncResult
}

/** [code] is the HTTP status, or 0 when there was none. */
class CloudException(message: String, val retry: Boolean, val code: Int = 0) : Exception(message)

/** How requests reach the server; a fake stands in for it in tests. Returns the response body or throws [CloudException]/[IOException]. */
fun interface CloudTransport {
    fun send(base: String, token: String, method: String, path: String, body: String?): String
}

/**
 * Keeps a copy of the database in the Stronger cloud (a Cloudflare Worker over D1), both ways.
 * Each sync first pulls changes made in the cloud (by Claude, through /api/edit) and applies
 * those newer than the phone's own change of the row ([applyCloudChanges]), then diffs rows
 * against a manifest of what the cloud last acknowledged (re-reading only the tables written since
 * the last sync, except on verify) and sends only what changed, so a sync after one workout is a
 * few dozen rows. Each row sent carries its change time, and the server keeps the newer change.
 *
 * Syncs run as WorkManager jobs a few seconds after any change, and every few hours as a check
 * that also repairs the copy if it ever drifts (a wiped database re-uploads in full).
 * The token lives in its own preferences, which data_extraction_rules.xml keeps out of Google backups and device transfers.
 */
@OptIn(FlowPreview::class)
class CloudSync(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val transport: CloudTransport = CloudTransport(::httpRequest),
    /** Runs after cloud changes were applied, before the push: records, Health Connect. */
    private val onPulled: suspend (CloudApplied) -> Unit = {},
) {
    private val prefs = context.getSharedPreferences("cloud_sync", Context.MODE_PRIVATE)
    private val manifestFile = File(context.filesDir, "cloud_manifest.json")
    private val mutex = Mutex()

    /**
     * Bumped whenever the connection or the manifest is reset from outside a sync (connect,
     * disconnect, resend). A sync that started under an older value stops writing its results,
     * so it can't record the old server's state against the new one.
     */
    @Volatile private var generation = 0
    private val manifestLock = Any()
    private val work get() = WorkManager.getInstance(context)

    private val _status = MutableStateFlow(
        CloudStatus(
            config = CloudConfig(prefs.getString(K_URL, "") ?: "", prefs.getString(K_TOKEN, "") ?: ""),
            lastSyncAt = prefs.getLong(K_LAST, 0).takeIf { it > 0 },
            error = prefs.getString(K_ERROR, null),
            rows = prefs.getInt(K_ROWS, -1).takeIf { it >= 0 },
        ),
    )
    val status: StateFlow<CloudStatus> = _status.asStateFlow()
    val config get() = status.value.config

    private val _results = MutableSharedFlow<SyncResult>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Each finished sync, as it finishes. Not replayed. */
    val results: SharedFlow<SyncResult> = _results.asSharedFlow()

    /** Watches the database and settings and queues a sync shortly after anything changes. */
    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(
                db.invalidationTracker.createFlow(*CloudTables.toTypedArray()),
                settings.settings.map { it.unit to it.weeklyGoal }.distinctUntilChanged(),
                status.map { it.config }.distinctUntilChanged(),
            ) { _, _, c -> c }
                // A finished workout writes several tables in a row; send them together.
                .debounce(3_000)
                .collect { if (it.configured) requestSync() }
        }
        if (config.configured) schedulePeriodic()
    }

    /** Set when a sync was requested while one was running; that run asks for one more at its end. */
    @Volatile private var running = false
    @Volatile private var changedWhileRunning = false
    @Volatile private var verifyAgain = false

    fun requestSync(verify: Boolean = false) = enqueue(verify, append = false)

    /** A sync the user asked for: it runs right away, even when one that failed is waiting to try again. */
    fun syncNow(verify: Boolean = false) {
        // KEEP would drop this one in favour of the waiting one. While a sync runs, it stays and one more follows it.
        if (running) { verifyAgain = verifyAgain || verify; requestSync(verify) }
        else enqueue(verify, append = false, replace = true)
    }

    /** On opening the app: a sync to pick up cloud changes, unless one ran in the last minute. */
    fun syncOnOpen() {
        val last = status.value.lastSyncAt ?: 0
        if (config.configured && System.currentTimeMillis() - last > 60_000) requestSync()
    }

    private fun enqueue(verify: Boolean, append: Boolean, replace: Boolean = false) {
        if (running && !append) changedWhileRunning = true
        val request = OneTimeWorkRequestBuilder<CloudSyncWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(CloudSyncWorker.VERIFY to verify))
            .build()
        // A job still waiting (e.g. offline) already covers this change, so keep it rather than
        // chaining another. Changes made during a running sync are picked up by one follow-up.
        val policy = if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        work.enqueueUniqueWork(WORK_NOW, policy, request)
    }

    private fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<CloudSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setInputData(workDataOf(CloudSyncWorker.VERIFY to true))
            .build()
        work.enqueueUniquePeriodicWork(WORK_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Checks [url] and [token] can write, without saving them. Returns null when they work, else why not. */
    suspend fun test(url: String, token: String): String? = withContext(Dispatchers.IO) {
        try {
            urlProblem(url)?.let { return@withContext it }
            val body = transport.send(normalize(url), token, "GET", "/api/ping", null)
            if (Json.parseToJsonElement(body).jsonObject["scope"]?.jsonPrimitive?.content == "write") null
            else "That's the read-only token. The phone needs the sync token."
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudException) {
            e.message
        } catch (e: Exception) {
            "Couldn't reach the server: ${e.message ?: e::class.simpleName}"
        }
    }

    /**
     * What connecting to [url] would throw away: the server's workouts and this phone's, when the server
     * has more. Null when it doesn't, so connecting is safe. Throws when the server can't be asked.
     */
    suspend fun wouldLose(url: String, token: String): CloudLoss? = withContext(Dispatchers.IO) {
        val body = transport.send(normalize(url), token, "GET", "/api/overview", null)
        val cloud = Json.parseToJsonElement(body).jsonObject.getValue("totals").jsonObject.getValue("workouts").jsonPrimitive.int
        val phone = db.workouts().count()
        if (cloud > phone) CloudLoss(cloud, phone) else null
    }

    /** Saves the connection and uploads everything; a new server starts from an empty copy. Ask [wouldLose] first. */
    fun connect(url: String, token: String) {
        require(urlProblem(url) == null) { urlProblem(url)!! }
        val c = CloudConfig(normalize(url), token.trim())
        synchronized(manifestLock) {
            generation++
            prefs.edit().putString(K_URL, c.url).putString(K_TOKEN, c.token).remove(K_ERROR).remove(K_ROWS).remove(K_PULLED).apply()
            manifestFile.delete()
        }
        _status.update { it.copy(config = c, error = null, rows = null) }
        schedulePeriodic()
        syncNow()
    }

    /** Stops syncing. The copy in the cloud stays as it is. */
    fun disconnect() {
        work.cancelUniqueWork(WORK_NOW)
        work.cancelUniqueWork(WORK_PERIODIC)
        synchronized(manifestLock) {
            generation++
            prefs.edit().clear().apply()
            manifestFile.delete()
        }
        _status.value = CloudStatus()
    }

    /** Throws away what the phone thinks the cloud holds, so the next sync re-sends everything. */
    fun resendEverything() {
        synchronized(manifestLock) {
            generation++
            manifestFile.delete()
            // Pull every cloud change again first, so the re-send can't undo one.
            prefs.edit().remove(K_PULLED).apply()
        }
        syncNow()
    }

    /** One sync. [verify] asks the server for its row counts even when nothing changed. */
    suspend fun sync(verify: Boolean = false): Int = mutex.withLock {
        val c = config
        if (!c.configured) return 0
        val gen = generation
        _status.update { it.copy(syncing = true) }
        running = true
        changedWhileRunning = false
        try {
            val sent = withContext(Dispatchers.IO) { syncLocked(c, verify, gen) }
            val received = lastReceived
            if (changedWhileRunning || pullAgain) {
                val check = verifyAgain
                changedWhileRunning = false; pullAgain = false; verifyAgain = false
                enqueue(check, append = true)
            }
            if (gen != generation) return sent
            val now = System.currentTimeMillis()
            prefs.edit().putLong(K_LAST, now).remove(K_ERROR).apply()
            _status.update { it.copy(lastSyncAt = now, error = null) }
            _results.tryEmit(SyncResult.Done(sent, received))
            sent
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = when (e) {
                is CloudException -> e.message
                is IOException -> "No connection to the server"
                else -> e.message ?: e::class.simpleName
            }
            if (gen == generation) {
                prefs.edit().putString(K_ERROR, message).apply()
                _status.update { it.copy(error = message) }
                _results.tryEmit(SyncResult.Failed(message))
            }
            throw e
        } finally {
            running = false
            _status.update { it.copy(syncing = false) }
        }
    }

    /** What one pass of [sendPass] sent, and the row counts the server reported (null when it wasn't asked). */
    private class Pass(val sent: Int, val counts: Map<String, Int>?)

    /** Tables written since the last snapshot took them; only meaningful once [tracking] is on. Guarded by itself. */
    private val dirty = mutableSetOf<String>()
    private var tracking = false
    private val observer = object : InvalidationTracker.Observer(CloudTables.toTypedArray()) {
        override fun onInvalidated(tables: Set<String>) { synchronized(dirty) { dirty += tables.map { it.lowercase() } } }
    }

    /** The tables the last [snapshot] read, for tests. */
    internal var lastRead: Set<String> = emptySet()
        private set

    /**
     * The tables to read for this pass, and take them off the dirty list. A routine sync re-reads
     * only tables written since the last one; the first sync after launch (writes before that
     * weren't watched), a verify, and a sync with no manifest read everything.
     */
    private fun takeTables(full: Boolean): Set<String> {
        val tracker = db.invalidationTracker
        if (!tracking) {
            tracker.addObserver(observer)
            tracker.refreshVersionsSync() // makes sure the write triggers exist before the snapshot is read
            tracking = true
            return CloudTables.toSet()
        }
        // The tracker reports writes shortly after they commit. Routine syncs start seconds after the
        // last write (they're debounced), and the manual sync button verifies, which reads everything.
        tracker.refreshVersionsSync()
        val taken = synchronized(dirty) { dirty.toSet().also { dirty.clear() } }
        return if (full) CloudTables.toSet() else taken
    }

    /** Cloud changes the last [syncLocked] applied. */
    internal var lastReceived = 0
        private set

    /** The server kept a newer cloud change over something this sync sent: pull again soon. */
    @Volatile private var pullAgain = false

    /** Pulls, then pushes. Returns the rows sent; [lastReceived] has the cloud changes applied. */
    internal suspend fun syncLocked(c: CloudConfig, verify: Boolean, gen: Int): Int {
        lastReceived = 0
        pull(c, gen)
        val manifest = readManifest()
        val tables = takeTables(full = verify || manifest == null)
        try {
            if (verify) StampTriggers.prune(db, System.currentTimeMillis() - 30L * 86_400_000)
            return try {
                syncTables(c, verify, gen, tables, manifest)
            } catch (e: CloudException) {
                // The server refuses a reset while cloud changes wait that weren't pulled (made since
                // the pull above): pull them, then send again.
                if (e.code != 409) throw e
                pull(c, gen)
                syncTables(c, verify, gen, CloudTables.toSet(), null)
            }
        } catch (e: Throwable) {
            // Whatever wasn't finished must be looked at again next time.
            synchronized(dirty) { dirty += tables }
            throw e
        }
    }

    /**
     * Applies cloud changes made since the last pull. A server from before two-way sync has no
     * /api/changes; that's not an error. Rows it changed are marked for sending back, so the
     * manifest catches up with what the cloud holds.
     */
    private suspend fun pull(c: CloudConfig, gen: Int) {
        val since = prefs.getLong(K_PULLED, 0)
        val body = try {
            transport.send(c.url, c.token, "GET", "/api/changes?since=$since", null)
        } catch (e: CloudException) {
            if (e.code == 404) return else throw e
        }
        val json = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return
        val rev = json.long("rev") ?: return
        val changes = json["changes"] as? JsonObject ?: return
        val unfinished = prefs.getBoolean(K_FOLLOW_UP, false)
        // Written to disk before anything is applied: being killed halfway must leave a trace.
        if (changes.isNotEmpty() && !unfinished) prefs.edit().putBoolean(K_FOLLOW_UP, true).commit()
        val applied = applyCloudChanges(db, changes)
        synchronized(manifestLock) {
            if (gen != generation) return
            prefs.edit().putLong(K_PULLED, rev).apply()
        }
        synchronized(dirty) { dirty += applied.tables }
        lastReceived += applied.rows
        if (applied.rows > 0 || unfinished) {
            // Now, not after the push: if the push fails, the next pull won't bring these changes again.
            try {
                onPulled(applied.copy(unfinished = unfinished))
                prefs.edit().remove(K_FOLLOW_UP).apply()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("CloudSync", "Follow-up after cloud changes failed; the next sync does it again", e)
            }
        } else if (changes.isNotEmpty()) prefs.edit().remove(K_FOLLOW_UP).apply()
    }

    /** The last cloud change applied here; sent with each push. */
    private val pulledRev get() = prefs.getLong(K_PULLED, 0)

    private suspend fun syncTables(c: CloudConfig, verify: Boolean, gen: Int, tables: Set<String>, first: Manifest?): Int {
        var manifest = first
        val snapshot = snapshot(tables)
        lastRead = tables
        val meta = meta()
        var sent = 0
        for (attempt in 0..1) {
            val pass = sendPass(c, snapshot, tables, meta, manifest, verify, gen)
            sent += pass.sent
            val held = pass.counts ?: return sent
            recordRowCount(held.values.sum(), gen)
            // The copy should now match this phone exactly. If it doesn't (wiped, restored, edited by
            // hand), start over from an empty copy, once.
            if (matchesSnapshot(held, snapshot) || attempt == 1) return sent
            manifest = null
        }
        return sent
    }

    /**
     * Sends what [manifest] says the server lacks, in batches, saving the manifest after each so an
     * interrupted sync resumes where it stopped. No manifest means the server's contents are unknown:
     * the first request empties it and everything is sent.
     */
    private suspend fun sendPass(c: CloudConfig, snapshot: Snapshot, tables: Set<String>, meta: Map<String, String>, manifest: Manifest?, verify: Boolean, gen: Int): Pass {
        val reset = manifest == null
        val acked = manifest.orEmpty().mapValues { it.value.toMutableMap() }.toMutableMap()
        val batches = planSync(snapshot, acked, tables).batches()
        if (batches.isEmpty() && !verify && !reset) return Pass(0, null)
        // The reset request empties the server; if its response is lost, the old manifest must not survive to claim the server is full.
        if (reset) synchronized(manifestLock) { if (gen == generation) manifestFile.delete() }
        val requests: List<SyncBatch?> = batches.ifEmpty { listOf(null) }
        var sent = 0
        var counts: Map<String, Int>? = null
        for ((i, batch) in requests.withIndex()) {
            val last = i == requests.lastIndex
            val body = syncBody(batch, meta, reset = reset && i == 0, verify = last && (verify || reset), stamps = stampsFor(batch), throughRev = pulledRev)
            val response = transport.send(c.url, c.token, "POST", "/api/sync", body)
            val answer = runCatching { Json.parseToJsonElement(response).jsonObject }.getOrNull()
            if ((answer?.long("skipped") ?: 0) > 0) pullAgain = true
            if (batch != null) {
                for ((table, ids) in batch.deletes) ids.forEach { acked[table]?.remove(it) }
                for ((table, rows) in batch.upserts) rows.forEach { (id, json) -> acked.getOrPut(table) { mutableMapOf() }[id] = rowHash(json) }
                sent += batch.upserts.values.sumOf { it.size } + batch.deletes.values.sumOf { it.size }
            }
            if (!writeManifest(acked, gen)) return Pass(sent, null)
            if (last) counts = answer?.get("counts")
                ?.let { it as? JsonObject }?.mapValues { (_, v) -> v.jsonPrimitive.int }
        }
        return Pass(sent, counts)
    }

    /** When each row in [batch] last changed here. */
    private suspend fun stampsFor(batch: SyncBatch?): Map<String, Map<Long, Long>> {
        if (batch == null) return emptyMap()
        val ids = (batch.upserts.mapValues { (_, rows) -> rows.map { it.first } }.entries + batch.deletes.entries)
            .filter { it.key in EditableTables }.groupBy({ it.key }, { it.value }).mapValues { it.value.flatten() }
        return ids.mapValues { (table, list) -> list.chunked(500).flatMap { db.sync().stamps(table, it) }.associate { it.rowId to it.changedAt } }
    }

    private fun recordRowCount(rows: Int, gen: Int) {
        if (gen != generation) return
        prefs.edit().putInt(K_ROWS, rows).apply()
        _status.update { it.copy(rows = rows) }
    }

    private fun matchesSnapshot(held: Map<String, Int>, snapshot: Snapshot) =
        CloudTables.all { (held[it] ?: 0) == snapshot[it].orEmpty().size }

    /** Every row of [tables], encoded; tables not asked for are absent. */
    private suspend fun snapshot(tables: Set<String>): Snapshot {
        // Read in one transaction, then do the encoding off the main thread.
        val rows: Map<String, List<Pair<Long, () -> String>>> = db.withTransaction {
            buildMap {
                if ("exercises" in tables) put("exercises", db.exercises().all().map { it.id to { it.cloudRow().toString() } })
                if ("progressions" in tables) put("progressions", db.progressions().all().map { it.id to { it.cloudRow().toString() } })
                if ("machines" in tables) put("machines", db.machines().all().map { it.id to { it.cloudRow().toString() } })
                if ("workouts" in tables) put("workouts", db.workouts().all().map { it.id to { it.cloudRow().toString() } })
                if ("sets" in tables) put("sets", db.workouts().allSets().map { it.id to { it.cloudRow().toString() } })
                if ("templates" in tables) put("templates", db.templates().all().map { it.id to { it.cloudRow().toString() } })
                if ("measurements" in tables) put("measurements", db.measurements().all().map { it.id to { it.cloudRow().toString() } })
                if ("health_days" in tables) put("health_days", db.health().allDays().map { it.id to { it.cloudRow().toString() } })
                if ("health_sessions" in tables) put("health_sessions", db.health().allSessions().map { it.id to { it.cloudRow().toString() } })
            }
        }
        return withContext(Dispatchers.Default) { rows.mapValues { (_, l) -> l.associate { (id, enc) -> id to enc() } } }
    }

    /** Settings that help make sense of the data, and the wallpaper colour so the web app matches the phone. */
    private suspend fun meta(): Map<String, String> {
        val s = settings.current()
        val accent = context.getColor(android.R.color.system_accent1_500) and 0xFFFFFF
        return mapOf(
            "unit" to s.unit.name,
            "weekly_goal" to s.weeklyGoal.toString(),
            "seed_color" to "#%06x".format(accent),
            "timezone" to ZoneId.systemDefault().id,
            "first_day_of_week" to firstDayOfWeek.value.toString(), // 1 Monday to 7 Sunday
            "app_version" to (runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""),
        )
    }

    private fun readManifest(): Manifest? = runCatching {
        if (!manifestFile.exists()) return null
        Json.decodeFromString<Map<String, Map<Long, String>>>(manifestFile.readText())
    }.getOrNull()

    /** Saves [m] unless the connection was reset since the sync under [gen] began; returns whether it did. */
    private fun writeManifest(m: Map<String, Map<Long, String>>, gen: Int): Boolean = synchronized(manifestLock) {
        if (gen != generation) return false
        val tmp = File(manifestFile.path + ".tmp")
        tmp.writeText(Json.encodeToString(m))
        tmp.renameTo(manifestFile)
        true
    }

    companion object {
        private const val K_URL = "url"
        private const val K_TOKEN = "token"
        private const val K_LAST = "last_sync_at"
        private const val K_ERROR = "error"
        private const val K_ROWS = "rows"
        /** The server's rev as of the last cloud changes applied here. */
        private const val K_PULLED = "pulled_rev"
        /** Set while cloud changes were applied but records and Health Connect haven't followed. */
        private const val K_FOLLOW_UP = "follow_up"
        private const val WORK_NOW = "cloud-sync"
        private const val WORK_PERIODIC = "cloud-sync-periodic"

        /**
         * Why [url] can't be used, or null. Android blocks cleartext traffic, so plain http would only
         * fail with an obscure error. The e2e build is the one exception: it may talk to the emulator's
         * host alias, which the build's network security config allows.
         */
        fun urlProblem(url: String): String? {
            val trimmed = url.trim()
            if (!trimmed.startsWith("http://", ignoreCase = true)) return null
            if (BuildConfig.ALLOW_LOCAL_HTTP) {
                // Parsing the host keeps look-alikes out, such as http://10.0.2.2.evil.com or http://10.0.2.2@evil.com.
                val host = runCatching { URI(trimmed).host }.getOrNull()
                if (host == "10.0.2.2") return null
            }
            return "Use an https:// address; Android blocks plain http."
        }

        fun normalize(url: String): String {
            val u = url.trim().trimEnd('/')
            return if (u.isEmpty() || u.startsWith("http://") || u.startsWith("https://")) u else "https://$u"
        }
    }
}

/** The real transport: one HTTPS request. */
private fun httpRequest(base: String, token: String, method: String, path: String, body: String?): String {
    val conn = URI(base + path).toURL().openConnection() as HttpURLConnection
    try {
        conn.requestMethod = method
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code in 200..299) return text
        val error = runCatching { Json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
        throw when (code) {
            // A server from before a feature doesn't know its table; everything waits here until it's updated.
            400 if error?.startsWith("unknown table") == true ->
                CloudException("Your Stronger server needs an update before it can take this ($error). Nothing is lost: it syncs once the server is updated.", retry = false, code)
            401 -> CloudException("The server didn't accept the token", retry = false, code)
            403 -> CloudException("That token can't sync. The phone needs the sync token.", retry = false, code)
            404 -> CloudException("No Stronger server at that address", retry = false, code)
            // Cloud changes arrived between this sync's pull and its push; the next try pulls them.
            409 -> CloudException("The cloud has new changes; syncing again", retry = true, code)
            429 -> CloudException("The database hit today's free limit; it resets at midnight UTC", retry = true, code)
            else -> CloudException("Server error ($code)${error?.let { ": $it" } ?: ""}", retry = code >= 500, code)
        }
    } finally {
        conn.disconnect()
    }
}

class CloudSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val verify = inputData.getBoolean(VERIFY, false)
        // The periodic check also brings in the day's steps and sleep, so they arrive even if the
        // app isn't opened. Needs Health Connect's background-read permission; skipped without it.
        if (verify) try { applicationContext.container.health.collectDaily() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
        applicationContext.container.cloud.sync(verify = verify)
        Result.success()
    } catch (e: CloudException) {
        if (e.retry && runAttemptCount < 8) Result.retry() else Result.failure()
    } catch (e: IOException) {
        if (runAttemptCount < 8) Result.retry() else Result.failure()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }

    companion object {
        const val VERIFY = "verify"
    }
}
