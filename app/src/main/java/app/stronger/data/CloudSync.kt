package app.stronger.data

import android.content.Context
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// ---------------- Pure parts: rows, diffing, batching ----------------

/** Tables mirrored to the cloud, in the order they're sent. */
val CloudTables = listOf("exercises", "workouts", "sets", "templates", "measurements", "health_days", "health_sessions")

private fun Boolean.bit() = if (this) 1 else 0

fun ExerciseEntity.cloudRow() = buildJsonObject {
    put("id", id); put("name", name); put("body_part", bodyPart.name); put("equipment", equipment.name)
    put("tracking", tracking.name); put("notes", notes); put("is_custom", isCustom.bit()); put("is_archived", isArchived.bit())
    put("rest_seconds", restSeconds); put("rep_min", repMin); put("rep_max", repMax); put("increment_kg", incrementKg)
    put("focus_metrics", focusMetrics)
}

fun WorkoutEntity.cloudRow() = buildJsonObject {
    put("id", id); put("name", name); put("notes", notes); put("started_at", startedAt); put("ended_at", endedAt); put("template_id", templateId)
    put("heart_rate_min", heartRateMin); put("heart_rate_avg", heartRateAvg); put("heart_rate_max", heartRateMax)
}

fun SetEntity.cloudRow() = buildJsonObject {
    put("id", id); put("workout_id", workoutId); put("exercise_id", exerciseId); put("exercise_index", exerciseIndex)
    put("set_index", setIndex); put("type", type.name); put("weight_kg", weightKg); put("reps", reps); put("seconds", seconds)
    put("distance_km", distanceKm); put("pr_mask", prMask); put("superset_id", supersetId); put("exercise_note", exerciseNote)
    put("rest_seconds", restSeconds); put("rir", rir); put("pause_reps", JsonArray(pauseReps.map(::JsonPrimitive)))
    put("goal", goal); put("goal_kg", goalKg)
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
    put("sleep_rem_minutes", sleepRemMinutes); put("sleep_awake_minutes", sleepAwakeMinutes); put("source", source)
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

/** Rows that are new or changed since the cloud last saw them, and ids it holds that are gone here. */
fun planSync(snapshot: Snapshot, manifest: Manifest): SyncPlan {
    val upserts = mutableMapOf<String, List<Pair<Long, String>>>()
    val deletes = mutableMapOf<String, List<Long>>()
    for (table in CloudTables) {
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

fun syncBody(batch: SyncBatch?, meta: Map<String, String>, reset: Boolean, verify: Boolean): String = buildString {
    append("{\"reset\":").append(reset).append(",\"verify\":").append(verify)
    append(",\"meta\":").append(JsonObject(meta.mapValues { JsonPrimitive(it.value) }))
    if (batch != null) {
        append(",\"upserts\":{")
        batch.upserts.entries.forEachIndexed { i, (table, rows) ->
            if (i > 0) append(',')
            append('"').append(table).append("\":[")
            rows.forEachIndexed { j, (_, json) -> if (j > 0) append(','); append(json) }
            append(']')
        }
        append("},\"deletes\":{")
        batch.deletes.entries.forEachIndexed { i, (table, ids) ->
            if (i > 0) append(',')
            append('"').append(table).append("\":").append(ids.joinToString(",", "[", "]"))
        }
        append('}')
    }
    append('}')
}

// ---------------- The syncing service ----------------

data class CloudConfig(val url: String = "", val token: String = "") {
    val configured get() = url.isNotBlank() && token.isNotBlank()
}

data class CloudStatus(
    val config: CloudConfig = CloudConfig(),
    val syncing: Boolean = false,
    val lastSyncAt: Long? = null,
    /** Why the last attempt failed; null after a success. */
    val error: String? = null,
    /** Rows the cloud holds, as of the last check. */
    val rows: Int? = null,
)

class CloudException(message: String, val retry: Boolean) : Exception(message)

/**
 * Keeps a copy of the database in the Stronger cloud (a Cloudflare Worker over D1). The phone
 * stays the source of truth: each sync diffs every row against a manifest of what the cloud last
 * acknowledged and sends only what changed, so a sync after one workout is a few dozen rows.
 *
 * Syncs run as WorkManager jobs a few seconds after any change, and every few hours as a check
 * that also repairs the copy if it ever drifts (a wiped database re-uploads in full).
 * The token lives in its own preferences, which data_extraction_rules.xml keeps out of Google backups and device transfers.
 */
@OptIn(FlowPreview::class)
class CloudSync(private val context: Context, private val db: AppDatabase, private val settings: SettingsStore) {
    private val prefs = context.getSharedPreferences("cloud_sync", Context.MODE_PRIVATE)
    private val manifestFile = File(context.filesDir, "cloud_manifest.json")
    private val mutex = Mutex()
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

    fun requestSync(verify: Boolean = false) = enqueue(verify, append = false)

    private fun enqueue(verify: Boolean, append: Boolean) {
        if (running && !append) changedWhileRunning = true
        val request = OneTimeWorkRequestBuilder<CloudSyncWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(CloudSyncWorker.VERIFY to verify))
            .build()
        // A job still waiting (e.g. offline) already covers this change, so keep it rather than
        // chaining another. Changes made during a running sync are picked up by one follow-up.
        work.enqueueUniqueWork(WORK_NOW, if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP, request)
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
            val body = request(normalize(url), token, "GET", "/api/ping", null)
            if (Json.parseToJsonElement(body).jsonObject["scope"]?.jsonPrimitive?.content == "write") null
            else "That's the read-only token. The phone needs the sync token."
        } catch (e: CloudException) {
            e.message
        } catch (e: Exception) {
            "Couldn't reach the server: ${e.message ?: e::class.simpleName}"
        }
    }

    /** Saves the connection and uploads everything; a new server starts from an empty copy. */
    fun connect(url: String, token: String) {
        val c = CloudConfig(normalize(url), token.trim())
        prefs.edit().putString(K_URL, c.url).putString(K_TOKEN, c.token).remove(K_ERROR).remove(K_ROWS).apply()
        manifestFile.delete()
        _status.update { it.copy(config = c, error = null, rows = null) }
        schedulePeriodic()
        requestSync()
    }

    /** Stops syncing. The copy in the cloud stays as it is. */
    fun disconnect() {
        work.cancelUniqueWork(WORK_NOW)
        work.cancelUniqueWork(WORK_PERIODIC)
        prefs.edit().clear().apply()
        manifestFile.delete()
        _status.value = CloudStatus()
    }

    /** Throws away what the phone thinks the cloud holds, so the next sync re-sends everything. */
    fun resendEverything() {
        manifestFile.delete()
        requestSync()
    }

    /** One sync. [verify] asks the server for its row counts even when nothing changed. */
    suspend fun sync(verify: Boolean = false): Int = mutex.withLock {
        val c = config
        if (!c.configured) return 0
        _status.update { it.copy(syncing = true) }
        running = true
        changedWhileRunning = false
        try {
            val sent = withContext(Dispatchers.IO) { syncLocked(c, verify) }
            if (changedWhileRunning) { changedWhileRunning = false; enqueue(false, append = true) }
            val now = System.currentTimeMillis()
            prefs.edit().putLong(K_LAST, now).remove(K_ERROR).apply()
            _status.update { it.copy(lastSyncAt = now, error = null) }
            sent
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = when (e) {
                is CloudException -> e.message
                is IOException -> "No connection to the server"
                else -> e.message ?: e::class.simpleName
            }
            prefs.edit().putString(K_ERROR, message).apply()
            _status.update { it.copy(error = message) }
            throw e
        } finally {
            running = false
            _status.update { it.copy(syncing = false) }
        }
    }

    private suspend fun syncLocked(c: CloudConfig, verify: Boolean): Int {
        val snapshot = snapshot()
        val meta = meta()
        var manifest = readManifest()
        var sent = 0
        for (attempt in 0..1) {
            // No manifest: the cloud's contents are unknown, so empty it and send everything.
            val reset = manifest == null
            val acked = manifest.orEmpty().mapValues { it.value.toMutableMap() }.toMutableMap()
            val batches = planSync(snapshot, acked).batches()
            if (batches.isEmpty() && !verify && !reset) return sent
            val requests: List<SyncBatch?> = batches.ifEmpty { listOf(null) }
            var counts: Map<String, Int>? = null
            requests.forEachIndexed { i, batch ->
                val last = i == requests.lastIndex
                val body = syncBody(batch, meta, reset = reset && i == 0, verify = last && (verify || reset))
                val response = request(c.url, c.token, "POST", "/api/sync", body)
                if (batch != null) {
                    for ((table, ids) in batch.deletes) ids.forEach { acked[table]?.remove(it) }
                    for ((table, rows) in batch.upserts) rows.forEach { (id, json) -> acked.getOrPut(table) { mutableMapOf() }[id] = rowHash(json) }
                    sent += batch.upserts.values.sumOf { it.size } + batch.deletes.values.sumOf { it.size }
                }
                // Saved after every request, so an interrupted sync resumes where it stopped.
                writeManifest(acked)
                if (last) counts = Json.parseToJsonElement(response).jsonObject["counts"]
                    ?.let { it as? JsonObject }?.mapValues { (_, v) -> v.jsonPrimitive.int }
            }
            val held = counts ?: return sent
            prefs.edit().putInt(K_ROWS, held.values.sum()).apply()
            _status.update { it.copy(rows = held.values.sum()) }
            // The copy should now match this phone exactly. If it doesn't (wiped, restored, edited by
            // hand), start over from an empty copy, once.
            val matches = CloudTables.all { (held[it] ?: 0) == snapshot[it].orEmpty().size }
            if (matches || attempt == 1) return sent
            manifest = null
        }
        return sent
    }

    private suspend fun snapshot(): Snapshot {
        // Read in one transaction, then do the encoding off the main thread.
        val rows: Map<String, List<Pair<Long, () -> String>>> = db.withTransaction {
            mapOf(
                "exercises" to db.exercises().all().map { it.id to { it.cloudRow().toString() } },
                "workouts" to db.workouts().all().map { it.id to { it.cloudRow().toString() } },
                "sets" to db.workouts().allSets().map { it.id to { it.cloudRow().toString() } },
                "templates" to db.templates().all().map { it.id to { it.cloudRow().toString() } },
                "measurements" to db.measurements().all().map { it.id to { it.cloudRow().toString() } },
                "health_days" to db.health().allDays().map { it.id to { it.cloudRow().toString() } },
                "health_sessions" to db.health().allSessions().map { it.id to { it.cloudRow().toString() } },
            )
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
            "app_version" to (runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""),
        )
    }

    private fun readManifest(): Manifest? = runCatching {
        if (!manifestFile.exists()) return null
        Json.decodeFromString<Map<String, Map<Long, String>>>(manifestFile.readText())
    }.getOrNull()

    private fun writeManifest(m: Map<String, Map<Long, String>>) {
        val tmp = File(manifestFile.path + ".tmp")
        tmp.writeText(Json.encodeToString(m))
        tmp.renameTo(manifestFile)
    }

    private fun request(base: String, token: String, method: String, path: String, body: String?): String {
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
                401 -> CloudException("The server didn't accept the token", retry = false)
                403 -> CloudException("That token can only read. The phone needs the sync token.", retry = false)
                404 -> CloudException("No Stronger server at that address", retry = false)
                429 -> CloudException("The database hit today's free limit; it resets at midnight UTC", retry = true)
                else -> CloudException("Server error ($code)${error?.let { ": $it" } ?: ""}", retry = code >= 500)
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val K_URL = "url"
        private const val K_TOKEN = "token"
        private const val K_LAST = "last_sync_at"
        private const val K_ERROR = "error"
        private const val K_ROWS = "rows"
        private const val WORK_NOW = "cloud-sync"
        private const val WORK_PERIODIC = "cloud-sync-periodic"

        fun normalize(url: String): String {
            val u = url.trim().trimEnd('/')
            return if (u.isEmpty() || u.startsWith("http://") || u.startsWith("https://")) u else "https://$u"
        }
    }
}

class CloudSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val verify = inputData.getBoolean(VERIFY, false)
        // The periodic check also brings in the day's steps and sleep, so they arrive even if the
        // app isn't opened. Needs Health Connect's background-read permission; skipped without it.
        if (verify) runCatching { applicationContext.container.health.collectDaily() }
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
