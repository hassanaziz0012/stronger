package app.stronger.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.kilograms
import androidx.health.connect.client.units.percent
import app.stronger.data.AppDatabase
import app.stronger.data.Equipment
import app.stronger.data.HealthDayEntity
import app.stronger.data.HealthSessionEntity
import app.stronger.data.MeasureKind
import app.stronger.data.MeasurementEntity
import app.stronger.data.SettingsStore
import app.stronger.data.SleepSegment
import app.stronger.data.SleepStage
import app.stronger.data.SleepTimeline
import app.stronger.data.WorkoutEntity
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A workout another app (a watch, a running app) recorded. */
data class ExternalSession(val title: String, val startedAt: Long, val minutes: Int)

/** The last week of other apps' cardio from Health Connect. */
data class HealthActivity(val cardio: List<ExternalSession>)

data class SyncResult(val workouts: Int, val imported: Int)

/** Heart rate over a day or a workout, bpm. */
data class HeartDay(val min: Long, val avg: Long, val max: Long)

/**
 * Two-way sync with Health Connect. Finished workouts and body measurements are written out
 * (keyed by our own ids, so edits replace and deletes remove them); weight and body fat from
 * scales and other apps come in; cardio, steps, resting heart rate and sleep are read for the
 * profile. Nothing here ever throws to the caller's UI flow: a failed sync just tries again later.
 */
class HealthSync(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    val available: Boolean get() = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
    private val client by lazy { HealthConnectClient.getOrCreate(context) }
    private val zone get() = ZoneId.systemDefault()
    private val own get() = context.packageName

    val permissions: Set<String> by lazy {
        buildSet {
            listOf(ExerciseSessionRecord::class, WeightRecord::class, BodyFatRecord::class).forEach {
                add(HealthPermission.getReadPermission(it))
                add(HealthPermission.getWritePermission(it))
            }
            listOf(
                StepsRecord::class, RestingHeartRateRecord::class, SleepSessionRecord::class, HeartRateRecord::class,
                OxygenSaturationRecord::class, HeartRateVariabilityRmssdRecord::class, ActiveCaloriesBurnedRecord::class, DistanceRecord::class,
            ).forEach {
                add(HealthPermission.getReadPermission(it))
            }
            val history = runCatching {
                client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) ==
                    HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
            }.getOrDefault(false)
            if (history) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
            // Lets the periodic cloud sync pick up steps and sleep while the app is closed.
            val background = runCatching {
                client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
                    HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
            }.getOrDefault(false)
            if (background) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
        }
    }

    private val _granted = MutableStateFlow<Set<String>>(emptySet())
    val granted: StateFlow<Set<String>> = _granted.asStateFlow()

    suspend fun refreshGranted(): Set<String> {
        if (!available) return emptySet()
        return runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
            .also { _granted.value = it }
    }

    private suspend fun allowed(permission: String): Boolean =
        available && settings.current().healthConnect && permission in (_granted.value.ifEmpty { refreshGranted() })

    private suspend fun canWrite(type: KClass<out Record>) = allowed(HealthPermission.getWritePermission(type))
    private suspend fun canRead(type: KClass<out Record>) = allowed(HealthPermission.getReadPermission(type))

    private fun background(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }

    private val writeLock = Mutex()

    /**
     * Writes a change to Health Connect in the background. [K_UNWRITTEN] is set until it's in, so one
     * that fails, or is cut off by the app being killed, is made up for by [writeAll] on the next open.
     */
    private fun write(block: suspend () -> Unit) = background {
        writeLock.withLock {
            val behind = dailyPrefs.getBoolean(K_UNWRITTEN, false)
            dailyPrefs.edit().putBoolean(K_UNWRITTEN, true).apply()
            block()
            if (!behind) dailyPrefs.edit().remove(K_UNWRITTEN).apply()
        }
    }

    /** Brings Health Connect in line with everything here, for when what changed isn't known. */
    fun writeAgain() {
        dailyPrefs.edit().putBoolean(K_UNWRITTEN, true).apply()
        background { writeAll() }
    }

    // ---- Workouts out ----

    fun workoutSaved(id: Long) = write {
        if (!canWrite(ExerciseSessionRecord::class)) return@write
        val w = db.workouts().get(id) ?: return@write
        client.insertRecords(listOf(sessionRecord(w)))
    }

    fun workoutDeleted(id: Long) = write {
        if (!canWrite(ExerciseSessionRecord::class)) return@write
        client.deleteRecords(ExerciseSessionRecord::class, emptyList(), listOf(workoutKey(id)))
    }

    private fun workoutKey(id: Long) = "workout-$id"
    private fun measurementKey(id: Long) = "measurement-$id"

    private suspend fun sessionRecord(w: WorkoutEntity): ExerciseSessionRecord {
        val sets = db.workouts().sets(w.id)
        val exercises = sets.map { it.exerciseId }.distinct().mapNotNull { db.exercises().get(it) }
        val start = Instant.ofEpochMilli(w.startedAt)
        // Health Connect rejects sessions that end where they start.
        val end = Instant.ofEpochMilli(maxOf(w.endedAt, w.startedAt + 60_000))
        val summary = exercises.joinToString("\n") { e -> "${e.name}: ${sets.count { it.exerciseId == e.id }} sets" }
        return ExerciseSessionRecord(
            startTime = start, startZoneOffset = zone.rules.getOffset(start),
            endTime = end, endZoneOffset = zone.rules.getOffset(end),
            metadata = Metadata.manualEntry(clientRecordId = workoutKey(w.id), clientRecordVersion = System.currentTimeMillis()),
            exerciseType = exerciseType(exercises.map { it.name to it.equipment }),
            title = w.name,
            notes = listOf(w.notes, summary).filter { it.isNotBlank() }.joinToString("\n\n").take(1000),
        )
    }

    // ---- Measurements out ----

    fun measurementSaved(m: MeasurementEntity) = write {
        if (m.hcId != null) return@write // Came from Health Connect; the source app owns it.
        val record = measurementRecord(m) ?: return@write
        if (!canWrite(record::class)) return@write
        client.insertRecords(listOf(record))
    }

    fun measurementDeleted(m: MeasurementEntity) = write {
        if (m.hcId != null) return@write
        val type = recordType(m.kind) ?: return@write
        if (!canWrite(type)) return@write
        client.deleteRecords(type, emptyList(), listOf(measurementKey(m.id)))
    }

    private fun recordType(kind: MeasureKind): KClass<out Record>? = when (kind) {
        MeasureKind.WEIGHT -> WeightRecord::class
        MeasureKind.BODY_FAT -> BodyFatRecord::class
        else -> null // Health Connect has no tape measurements.
    }

    private fun kindOf(type: KClass<out Record>) = if (type == WeightRecord::class) MeasureKind.WEIGHT else MeasureKind.BODY_FAT

    /** [m] for Health Connect, or null when it can't hold it: a tape measurement, or a value it refuses (body fat over 100%). */
    private fun measurementRecord(m: MeasurementEntity): Record? {
        val time = Instant.ofEpochMilli(m.takenAt)
        val metadata = Metadata.manualEntry(clientRecordId = measurementKey(m.id), clientRecordVersion = System.currentTimeMillis())
        return runCatching {
            when (m.kind) {
                MeasureKind.WEIGHT -> WeightRecord(time, zone.rules.getOffset(time), m.value.kilograms, metadata)
                MeasureKind.BODY_FAT -> BodyFatRecord(time, zone.rules.getOffset(time), m.value.percent, metadata)
                else -> null
            }
        }.getOrNull()
    }

    // ---- Full sync ----

    fun syncInBackground() = background { syncAll() }

    private var lastImport = 0L

    /** Picks up new scale readings when the app opens, at most every few minutes. */
    fun onForeground() {
        val now = System.currentTimeMillis()
        if (now - lastImport < 5 * 60_000) return
        lastImport = now
        background {
            refreshGranted()
            if (dailyPrefs.getBoolean(K_UNWRITTEN, false)) runCatching { writeAll() }
            importBody()
            collectDaily()
        }
    }

    /**
     * Writes every workout and measurement (replacing earlier copies), removes copies of ones
     * deleted here, then pulls in body measurements from other apps.
     */
    suspend fun syncAll(): SyncResult {
        val written = writeAll()
        val imported = importBody()
        runCatching { collectDaily(full = true) }
        return SyncResult(written, imported)
    }

    /** The writing half of [syncAll]. Returns the workouts written. */
    private suspend fun writeAll(): Int = writeLock.withLock {
        var written = 0
        if (canWrite(ExerciseSessionRecord::class)) {
            val workouts = db.workouts().all()
            workouts.chunked(200).forEach { chunk -> client.insertRecords(chunk.map { sessionRecord(it) }); written += chunk.size }
            removeOrphans(ExerciseSessionRecord::class, workouts.map { workoutKey(it.id) }.toSet())
        }
        val mine = db.measurements().all().filter { it.hcId == null }
        for (type in listOf(WeightRecord::class, BodyFatRecord::class)) {
            if (!canWrite(type)) continue
            val records = mine.mapNotNull { measurementRecord(it) }.filter { it::class == type }
            records.chunked(500).forEach { client.insertRecords(it) }
            removeOrphans(type, mine.map { measurementKey(it.id) }.toSet())
        }
        dailyPrefs.edit().remove(K_UNWRITTEN).apply()
        written
    }

    /** Reads the last [BACKFILL_DAYS] again, say for a new preferred source. Carries on if the screen that asked is closed. */
    fun recollect() = background { collectDaily(full = true) }

    private suspend fun <T : Record> removeOrphans(type: KClass<T>, keep: Set<String>) {
        val stale = readAll(type, TimeRangeFilter.after(Instant.EPOCH), setOf(DataOrigin(own)))
            .mapNotNull { it.metadata.clientRecordId }.filter { it !in keep }
        stale.chunked(500).forEach { client.deleteRecords(type, emptyList(), it) }
    }

    private suspend fun <T : Record> readAll(type: KClass<T>, range: TimeRangeFilter, origins: Set<DataOrigin> = emptySet()): List<T> {
        val out = mutableListOf<T>()
        var page: String? = null
        do {
            val response = client.readRecords(ReadRecordsRequest(type, range, origins, pageToken = page))
            out += response.records
            page = response.pageToken
        } while (page != null)
        return out
    }

    // ---- Body measurements in ----

    /**
     * Brings in weight and body fat logged by other apps (smart scales, Fit). The first run reads
     * everything; after that only changes, including deletions, using a changes token.
     */
    suspend fun importBody(): Int = syncLock.withLock {
        val types = listOf(WeightRecord::class, BodyFatRecord::class).filter { canRead(it) }
        if (types.isEmpty()) return@withLock 0
        val dao = db.measurements()
        var count = 0
        val seen = mutableSetOf<String>()
        suspend fun upsert(r: Record) {
            seen += r.metadata.id
            if (r.metadata.dataOrigin.packageName == own) return
            val m = when (r) {
                is WeightRecord -> MeasurementEntity(kind = MeasureKind.WEIGHT, takenAt = r.time.toEpochMilli(), value = r.weight.inKilograms, hcId = r.metadata.id)
                is BodyFatRecord -> MeasurementEntity(kind = MeasureKind.BODY_FAT, takenAt = r.time.toEpochMilli(), value = r.percentage.value, hcId = r.metadata.id)
                else -> return
            }
            val existing = dao.byHcId(r.metadata.id)
            if (existing == null) { dao.insert(m); count++ } else dao.update(m.copy(id = existing.id))
        }

        // A token only covers the types granted when it was made, so a type granted later needs a fresh one.
        val typeSet = types.map { it.simpleName.orEmpty() }.sorted().joinToString(",")
        var token = settings.healthToken()
        var expired = false
        if (dailyPrefs.getString(K_TOKEN_TYPES, null) != typeSet) token = null
        if (token != null) {
            while (true) {
                val response = client.getChanges(token!!)
                if (response.changesTokenExpired) { token = null; expired = true; break }
                response.changes.forEach { change ->
                    when (change) {
                        is UpsertionChange -> upsert(change.record)
                        is DeletionChange -> dao.deleteByHcId(change.recordId)
                    }
                }
                token = response.nextChangesToken
                if (!response.hasMore) break
            }
        }
        if (token == null) {
            // Take the token first so nothing written during the full read is missed.
            token = client.getChangesToken(ChangesTokenRequest(types.toSet()))
            seen.clear()
            types.forEach { type -> readAll(type, TimeRangeFilter.after(Instant.EPOCH)).forEach { upsert(it) } }
            // Deletions made while the old token was expired never arrived as changes, so drop what Health Connect no longer has.
            // Not on a first read: a new phone's Health Connect never had the readings a backup brought back.
            if (expired) staleReadings(dao.imported(), seen, types.map(::kindOf).toSet(), System.currentTimeMillis()).forEach { dao.deleteByHcId(it) }
        }
        settings.setHealthToken(token)
        dailyPrefs.edit().putString(K_TOKEN_TYPES, typeSet).apply()
        count
    }

    // ---- Daily activity and recovery, stored ----

    private val dailyPrefs by lazy { context.getSharedPreferences("health_daily", Context.MODE_PRIVATE) }

    /**
     * Stores a per-day summary (steps, resting heart rate, sleep, other apps' workouts) and the
     * workouts other apps recorded, so they sync to the cloud with everything else. The first run
     * reads back [BACKFILL_DAYS] (Health Connect itself may hold less); later runs re-read the last
     * [RECENT_DAYS], since today's steps keep growing and watches upload late. Only rows that
     * changed are written. Returns how many rows changed.
     */
    suspend fun collectDaily(full: Boolean = !dailyPrefs.getBoolean(K_BACKFILLED, false)): Int = syncLock.withLock {
        if (!available || !settings.current().healthConnect) return@withLock 0
        refreshGranted()
        val readSteps = canRead(StepsRecord::class)
        val readHeart = canRead(RestingHeartRateRecord::class)
        val readSleep = canRead(SleepSessionRecord::class)
        val readSessions = canRead(ExerciseSessionRecord::class)
        val readHr = canRead(HeartRateRecord::class)
        val readSpo2 = canRead(OxygenSaturationRecord::class)
        val readHrv = canRead(HeartRateVariabilityRmssdRecord::class)
        val readKcal = canRead(ActiveCaloriesBurnedRecord::class)
        val readDistance = canRead(DistanceRecord::class)
        if (!readSteps && !readHeart && !readSleep && !readSessions && !readHr && !readSpo2 && !readHrv && !readKcal && !readDistance) return@withLock 0
        val pref = preferredOrigins()

        val z = zone
        val today = LocalDate.now(z)
        val first = today.minusDays(if (full) BACKFILL_DAYS else RECENT_DAYS)
        val from = first.atStartOfDay()
        val to = today.plusDays(1).atStartOfDay()
        val fromInstant = from.atZone(z).toInstant()
        val toInstant = to.atZone(z).toInstant()

        val stepsDaily = if (readSteps) preferredDaily(setOf(StepsRecord.COUNT_TOTAL), StepsRecord.COUNT_TOTAL, from, to, pref) else emptyMap()
        val steps = stepsDaily.mapNotNull { (d, r) -> r[StepsRecord.COUNT_TOTAL]?.let { d to it } }.toMap()
        val heart = if (readHeart) preferredDaily(setOf(RestingHeartRateRecord.BPM_AVG), RestingHeartRateRecord.BPM_AVG, from, to, pref)
            .mapNotNull { (d, r) -> r[RestingHeartRateRecord.BPM_AVG]?.let { d to it } }.toMap() else emptyMap()
        val hr = if (readHr) preferredDaily(setOf(HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MAX), HeartRateRecord.BPM_AVG, from, to, pref)
            .mapNotNull { (d, r) -> r[HeartRateRecord.BPM_AVG]?.let { d to HeartDay(r[HeartRateRecord.BPM_MIN] ?: it, it, r[HeartRateRecord.BPM_MAX] ?: it) } }.toMap()
            else emptyMap()
        val kcal = if (readKcal) preferredDaily(setOf(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL), ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL, from, to, pref)
            .mapNotNull { (d, r) -> r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.let { d to it.inKilocalories } }.toMap() else emptyMap()
        val distance = if (readDistance) preferredDaily(setOf(DistanceRecord.DISTANCE_TOTAL), DistanceRecord.DISTANCE_TOTAL, from, to, pref)
            .mapNotNull { (d, r) -> r[DistanceRecord.DISTANCE_TOTAL]?.let { d to it.inMeters } }.toMap() else emptyMap()
        val range = TimeRangeFilter.between(fromInstant, toInstant)
        val spo2 = if (readSpo2) dailyAverage(readAll(OxygenSaturationRecord::class, range), pref, { it.time }) { it.percentage.value } else emptyMap()
        val hrv = if (readHrv) dailyAverage(readAll(HeartRateVariabilityRmssdRecord::class, range), pref, { it.time }) { it.heartRateVariabilityMillis } else emptyMap()
        val stepSources = stepsDaily.mapValues { (_, r) -> r.dataOrigins.joinToString(",") { it.packageName } }
        // A night that ends on the first day started the evening before.
        val nights = if (readSleep) preferNights(
            readAll(SleepSessionRecord::class, TimeRangeFilter.between(fromInstant.minusSeconds(86_400), toInstant)).map(::toNight),
            pref.map { it.packageName }.toSet(), z,
        ) else emptyList()
        val sessions = if (readSessions) readAll(ExerciseSessionRecord::class, TimeRangeFilter.between(fromInstant, toInstant))
            .filter { it.metadata.dataOrigin.packageName != own }
            .map(::toSession) else emptyList()

        val computed = dailySummaries(first, today, z, steps, heart, nights, onePerTime(sessions, pref.map { it.packageName }.toSet()), Extras(hr, spo2, hrv, kcal, distance, stepSources))
        // A metric we can't read (permission revoked) comes back empty; keep what's stored for it instead of erasing it.
        val kept = Readable(readSteps, readHeart, readSleep, readSessions, readHr, readSpo2, readHrv, readKcal, readDistance)
        val recent = today.minusDays(RECENT_DAYS)
        val days = keepStored(computed, db.health().days(first.toEpochDay(), today.toEpochDay()), kept, recent.toEpochDay())
        val oldSessions = db.health().sessionsFrom(fromInstant.toEpochMilli())
        val storedSessions = if (readSessions) keepOlder(sessions, oldSessions, recent.atStartOfDay(z).toInstant().toEpochMilli()) else oldSessions
        val changed = db.health().replaceFrom(first.toEpochDay(), today.toEpochDay(), days, fromInstant.toEpochMilli(), storedSessions)
        if (full) dailyPrefs.edit().putBoolean(K_BACKFILLED, true).apply()
        val measured = if (readHr) {
            val n = storeWorkoutHeartRate(fromInstant.toEpochMilli(), all = full || !dailyPrefs.getBoolean(K_WORKOUT_HR, false))
            dailyPrefs.edit().putBoolean(K_WORKOUT_HR, true).apply()
            n
        } else 0
        changed + measured
    }

    /**
     * Stores each workout's heart rate (so it reaches the cloud): those that started since [from]
     * are measured again (a band uploads late), and with [all] also every older one still without
     * a figure. Returns how many workouts changed.
     */
    private suspend fun storeWorkoutHeartRate(from: Long, all: Boolean): Int {
        var changed = 0
        for (w in db.workouts().forHeartRate(from, all)) {
            val h = heartRateDuring(w.startedAt, w.endedAt) ?: continue
            if (h.min == w.heartRateMin && h.avg == w.heartRateAvg && h.max == w.heartRateMax) continue
            db.workouts().setHeartRate(w.id, h.min, h.avg, h.max)
            changed++
        }
        return changed
    }

    /** The apps to prefer: wearables' by default, the one picked in settings, or none for Health Connect's merged figures. */
    private suspend fun preferredOrigins(): Set<DataOrigin> = when (val source = settings.current().healthSource) {
        "" -> WEARABLE_APPS.map(::DataOrigin).toSet()
        "*" -> emptySet()
        else -> setOf(DataOrigin(source))
    }

    private suspend fun grouped(metrics: Set<AggregateMetric<*>>, from: LocalDateTime, to: LocalDateTime, origins: Set<DataOrigin>): Map<LocalDate, AggregationResult> {
        val out = mutableMapOf<LocalDate, AggregationResult>()
        var start = from
        while (start < to) {
            val end = minOf(start.plusDays(90), to)
            client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(metrics, TimeRangeFilter.between(start, end), Period.ofDays(1), origins))
                .forEach { g -> out[g.startTime.toLocalDate()] = g.result }
            start = end
        }
        return out
    }

    /** Per-day aggregates, taking the preferred apps' figures on days they have [key], and everyone's merged otherwise. */
    private suspend fun preferredDaily(
        metrics: Set<AggregateMetric<*>>, key: AggregateMetric<*>, from: LocalDateTime, to: LocalDateTime, pref: Set<DataOrigin>,
    ): Map<LocalDate, AggregationResult> {
        val all = grouped(metrics, from, to, emptySet()).filterValues { key in it }
        if (pref.isEmpty()) return all
        return all + grouped(metrics, from, to, pref).filterValues { key in it }
    }

    /** Daily means of point samples, from the preferred apps when they have any that day. */
    private fun <T : Record> dailyAverage(records: List<T>, pref: Set<DataOrigin>, time: (T) -> Instant, value: (T) -> Double): Map<LocalDate, Double> =
        records.groupBy { time(it).atZone(zone).toLocalDate() }.mapValues { (_, l) ->
            l.filter { it.metadata.dataOrigin in pref }.ifEmpty { l }.map(value).average()
        }

    /**
     * Heart rate between [start] and [end] (a workout), preferring a wearable's samples; null without data.
     * Reads the samples rather than aggregating: bands (Gadgetbridge) write hours-long records, and
     * Health Connect's aggregate finds nothing in a window that only covers part of one.
     * Reads start a day early because they only return records starting inside the window.
     * [collectDaily] re-measures the last [RECENT_DAYS] days' workouts each run (a band uploads late),
     * and older workouts without a figure once.
     */
    suspend fun heartRateDuring(start: Long, end: Long): HeartDay? {
        if (!available || !settings.current().healthConnect || !canRead(HeartRateRecord::class)) return null
        val from = Instant.ofEpochMilli(start)
        val to = Instant.ofEpochMilli(maxOf(end, start + 60_000))
        // Reading only returns records that start inside the window, so start a day early to catch one already running.
        val records = runCatching { readAll(HeartRateRecord::class, TimeRangeFilter.between(from.minusSeconds(86_400), to)) }.getOrNull() ?: return null
        val pref = preferredOrigins()
        val inside = records.map { r -> r.metadata.dataOrigin to r.samples.filter { it.time >= from && it.time < to } }
            .filter { it.second.isNotEmpty() }
        val chosen = inside.filter { it.first in pref }.ifEmpty { inside }.flatMap { it.second }.map { it.beatsPerMinute }
        if (chosen.isEmpty()) return null
        return HeartDay(chosen.min(), Math.round(chosen.average()), chosen.max())
    }

    /** Apps (other than this one) that wrote steps, sleep or heart rate in the last month, for picking a preferred source. */
    suspend fun recentSources(): List<String> {
        if (!available || !settings.current().healthConnect) return emptyList()
        val range = TimeRangeFilter.after(Instant.now().minusSeconds(30 * 86_400L))
        val out = linkedSetOf<String>()
        suspend fun <T : Record> origins(type: KClass<T>) {
            if (!canRead(type)) return
            // Newest first and every page: a phone writes thousands of these, and a new band only a few.
            runCatching {
                var page: String? = null
                do {
                    val response = client.readRecords(ReadRecordsRequest(type, range, ascendingOrder = false, pageSize = 5000, pageToken = page))
                    response.records.forEach { out += it.metadata.dataOrigin.packageName }
                    page = response.pageToken
                } while (page != null)
            }
        }
        origins(StepsRecord::class)
        origins(SleepSessionRecord::class)
        origins(HeartRateRecord::class)
        return (out - own).toList()
    }

    // ---- Activity and recovery ----

    suspend fun activity(now: Instant = Instant.now()): HealthActivity? {
        if (!available || !settings.current().healthConnect) return null
        refreshGranted()
        val weekAgo = now.minusSeconds(7 * 86_400L)
        val cardio = if (canRead(ExerciseSessionRecord::class)) runCatching {
            val sessions = readAll(ExerciseSessionRecord::class, TimeRangeFilter.between(weekAgo, now))
                .filter { it.metadata.dataOrigin.packageName != own && it.exerciseType !in nonCardio }.map(::toSession)
            onePerTime(sessions, preferredOrigins().map { it.packageName }.toSet())
                .map { ExternalSession(it.title, it.startedAt, ((it.endedAt - it.startedAt) / 60_000).toInt()) }
                .sortedByDescending { it.startedAt }
        }.getOrDefault(emptyList()) else emptyList()

        return HealthActivity(cardio)
    }

    companion object {
        /** One import or collection at a time, whichever of the app, Sync now or the cloud job asks first. */
        private val syncLock = Mutex()

        /** v2 re-read history once for heart rate, SpO2, HRV, calories, distance and sleep stages; v3 for each stage's times. */
        private const val K_TOKEN_TYPES = "hc_token_types"
        private const val K_BACKFILLED = "backfilled_v3"

        /** Set while a change hasn't reached Health Connect. */
        private const val K_UNWRITTEN = "unwritten"

        /** Set once every past workout has been checked for heart rate. */
        private const val K_WORKOUT_HR = "workout_hr_v2"

        /** Companion apps of bands and watches, whose figures beat a phone's guesses. */
        val WEARABLE_APPS = listOf(
            "nodomain.freeyourgadget.gadgetbridge", "nodomain.freeyourgadget.gadgetbridge.nightly",
            "nodomain.freeyourgadget.gadgetbridge.banglejs", "com.huawei.health", "nl.appyhapps.healthsync",
            "com.mc.amazfit1", "com.xiaomi.wearable", "com.mi.health", "com.samsung.android.wear.shealth",
            "com.garmin.android.apps.connectmobile", "com.fitbit.FitbitMobile", "com.google.android.apps.fitness",
        )
        const val BACKFILL_DAYS = 730L
        const val RECENT_DAYS = 14L

        /** How far back Health Connect always lets an app read, even without the history permission. */
        private const val READABLE_DAYS = 30L

        /**
         * Imported readings to drop after a full read that found only [seen]: of the [kinds] it read, and
         * recent enough that Health Connect would have returned them. Older ones may just be out of its reach.
         */
        internal fun staleReadings(stored: List<MeasurementEntity>, seen: Set<String>, kinds: Set<MeasureKind>, now: Long): List<String> =
            stored.filter { it.kind in kinds && it.takenAt > now - READABLE_DAYS * 86_400_000 }.mapNotNull { it.hcId }.filter { it !in seen }

        private val awakeStages = setOf(
            SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
        )

        private fun stageOf(stage: Int): SleepStage? = when (stage) {
            in awakeStages -> SleepStage.AWAKE
            SleepSessionRecord.STAGE_TYPE_REM -> SleepStage.REM
            SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_SLEEPING -> SleepStage.LIGHT
            SleepSessionRecord.STAGE_TYPE_DEEP -> SleepStage.DEEP
            else -> null
        }

        private fun toSession(r: ExerciseSessionRecord) = HealthSessionEntity(
            hcId = r.metadata.id, title = r.title ?: typeLabel(r.exerciseType), exerciseType = r.exerciseType,
            typeLabel = typeLabel(r.exerciseType), startedAt = r.startTime.toEpochMilli(), endedAt = r.endTime.toEpochMilli(),
            source = r.metadata.dataOrigin.packageName,
        )

        private fun toNight(r: SleepSessionRecord): Night {
            fun minutes(stages: Set<Int>) = (r.stages.filter { it.stage in stages }.sumOf { it.endTime.epochSecond - it.startTime.epochSecond } / 60).toInt()
            val awake = r.stages.filter { it.stage in awakeStages }.sumOf { it.endTime.epochSecond - it.startTime.epochSecond }
            return Night(
                r.startTime.toEpochMilli(), r.endTime.toEpochMilli(), ((r.endTime.epochSecond - r.startTime.epochSecond - awake) / 60).toInt(),
                origin = r.metadata.dataOrigin.packageName,
                deep = minutes(setOf(SleepSessionRecord.STAGE_TYPE_DEEP)),
                light = minutes(setOf(SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_SLEEPING)),
                rem = minutes(setOf(SleepSessionRecord.STAGE_TYPE_REM)),
                awake = (awake / 60).toInt(),
                stages = r.stages.mapNotNull { s ->
                    stageOf(s.stage)?.let { SleepSegment(it, s.startTime.toEpochMilli(), s.endTime.toEpochMilli()) }
                },
            )
        }

        /**
         * Per wake-up day, only the preferred apps' nights when there are any, so a phone's guess doesn't
         * double a band's night. Of recordings that still overlap (two preferred apps, or no preference)
         * the longest counts; naps at other times are kept.
         */
        internal fun preferNights(nights: List<Night>, preferred: Set<String>, zone: ZoneId): List<Night> =
            nights.groupBy { Instant.ofEpochMilli(it.end).atZone(zone).toLocalDate() }.values.flatMap { day ->
                day.filter { it.origin in preferred }.ifEmpty { day }
            }.withoutOverlaps(preferred)

        private fun List<Night>.withoutOverlaps(preferred: Set<String>): List<Night> = firstOfOverlaps(
            compareByDescending<Night> { it.asleepMinutes > 0 }.thenByDescending { it.origin in preferred }.thenByDescending { it.end - it.start },
            { it.start }, { it.end },
        )

        /** Of recordings that overlap in time only the first in [order], by start time. */
        private fun <T> List<T>.firstOfOverlaps(order: Comparator<T>, start: (T) -> Long, end: (T) -> Long): List<T> {
            val kept = mutableListOf<T>()
            sortedWith(order).forEach { n -> if (kept.none { start(n) < end(it) && start(it) < end(n) }) kept += n }
            return kept.sortedBy(start)
        }

        /** Two apps that recorded the same run count it once: a [preferred] app's, else the longest. */
        internal fun onePerTime(sessions: List<HealthSessionEntity>, preferred: Set<String>): List<HealthSessionEntity> = sessions.firstOfOverlaps(
            compareByDescending<HealthSessionEntity> { it.source in preferred }.thenByDescending { it.endedAt - it.startedAt }, { it.startedAt }, { it.endedAt },
        )

        /**
         * [fresh] sessions, and the [stored] ones Health Connect no longer has from before [recent]: it
         * may hold less history than we do (a new phone, an app that keeps a month), which doesn't mean
         * they were deleted. One the same app recorded again under a new id isn't kept twice.
         */
        internal fun keepOlder(fresh: List<HealthSessionEntity>, stored: List<HealthSessionEntity>, recent: Long): List<HealthSessionEntity> {
            val ids = fresh.map { it.hcId }.toSet()
            return fresh + stored.filter { o ->
                o.startedAt < recent && o.hcId !in ids && fresh.none { it.source == o.source && it.startedAt < o.endedAt && o.startedAt < it.endedAt }
            }
        }

        /** A sleep session: when it started and ended, and the minutes actually asleep. */
        data class Night(
            val start: Long, val end: Long, val asleepMinutes: Int,
            val origin: String = "", val deep: Int = 0, val light: Int = 0, val rem: Int = 0, val awake: Int = 0,
            val stages: List<SleepSegment> = emptyList(),
        )

        /** Which daily metrics can be read right now. */
        internal data class Readable(
            val steps: Boolean, val heart: Boolean, val sleep: Boolean, val sessions: Boolean, val hr: Boolean,
            val spo2: Boolean, val hrv: Boolean, val kcal: Boolean, val distance: Boolean,
        ) {
            /** These, less the ones [day] has no value for. */
            fun onlyWhereIn(day: HealthDayEntity) = Readable(
                steps && day.steps != null, heart && day.restingHeartRate != null, sleep && day.sleepMinutes != null,
                sessions && day.exerciseMinutes != null, hr && day.heartRateAvg != null, spo2 && day.spo2 != null,
                hrv && day.hrvMs != null, kcal && day.activeKcal != null, distance && day.distanceM != null,
            )
        }

        /**
         * [fresh] rows, with the stored values of every metric that [readable] says couldn't be read. On
         * days before [recent] a stored value also stays when Health Connect has none: it may hold less
         * history than we do (see [keepOlder]).
         */
        internal fun keepStored(fresh: List<HealthDayEntity>, old: List<HealthDayEntity>, readable: Readable, recent: Long): List<HealthDayEntity> {
            val newById = fresh.associateBy { it.id }
            val oldById = old.associateBy { it.id }
            return (newById.keys + old.map { it.id }).sorted().mapNotNull { id ->
                val o = oldById[id]
                val n = newById[id] ?: HealthDayEntity(id = id, date = o!!.date)
                if (o == null) return@mapNotNull n
                val r = if (id >= recent) readable else readable.onlyWhereIn(n)
                val row = n.copy(
                    steps = if (r.steps) n.steps else o.steps,
                    restingHeartRate = if (r.heart) n.restingHeartRate else o.restingHeartRate,
                    sleepMinutes = if (r.sleep) n.sleepMinutes else o.sleepMinutes,
                    sleepStart = if (r.sleep) n.sleepStart else o.sleepStart,
                    sleepEnd = if (r.sleep) n.sleepEnd else o.sleepEnd,
                    sleepDeepMinutes = if (r.sleep) n.sleepDeepMinutes else o.sleepDeepMinutes,
                    sleepLightMinutes = if (r.sleep) n.sleepLightMinutes else o.sleepLightMinutes,
                    sleepRemMinutes = if (r.sleep) n.sleepRemMinutes else o.sleepRemMinutes,
                    sleepAwakeMinutes = if (r.sleep) n.sleepAwakeMinutes else o.sleepAwakeMinutes,
                    sleepStages = if (r.sleep) n.sleepStages else o.sleepStages,
                    exerciseMinutes = if (r.sessions) n.exerciseMinutes else o.exerciseMinutes,
                    heartRateMin = if (r.hr) n.heartRateMin else o.heartRateMin,
                    heartRateAvg = if (r.hr) n.heartRateAvg else o.heartRateAvg,
                    heartRateMax = if (r.hr) n.heartRateMax else o.heartRateMax,
                    spo2 = if (r.spo2) n.spo2 else o.spo2,
                    hrvMs = if (r.hrv) n.hrvMs else o.hrvMs,
                    activeKcal = if (r.kcal) n.activeKcal else o.activeKcal,
                    distanceM = if (r.distance) n.distanceM else o.distanceM,
                    source = if (r.steps && r.sleep) n.source else o.source ?: n.source,
                )
                val hasData = listOf(
                    row.steps, row.restingHeartRate, row.sleepMinutes, row.exerciseMinutes, row.heartRateAvg, row.spo2, row.hrvMs, row.activeKcal, row.distanceM,
                ).any { it != null }
                row.takeIf { hasData }
            }
        }

        /** The day's per-sample figures beyond steps, resting heart rate and sleep. */
        data class Extras(
            val heart: Map<LocalDate, HeartDay> = emptyMap(),
            val spo2: Map<LocalDate, Double> = emptyMap(),
            val hrv: Map<LocalDate, Double> = emptyMap(),
            val kcal: Map<LocalDate, Double> = emptyMap(),
            val distance: Map<LocalDate, Double> = emptyMap(),
            /** Apps whose steps were used that day, comma-separated. */
            val sources: Map<LocalDate, String> = emptyMap(),
        )

        /**
         * One row per day from [first] to [last] that has anything. Sleep goes to the day it ended
         * on (the morning you woke up), other apps' workouts to the day they started.
         */
        internal fun dailySummaries(
            first: LocalDate,
            last: LocalDate,
            zone: ZoneId,
            steps: Map<LocalDate, Long>,
            heart: Map<LocalDate, Long>,
            nights: List<Night>,
            sessions: List<HealthSessionEntity>,
            extras: Extras = Extras(),
        ): List<HealthDayEntity> {
            fun day(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
            val sleep = nights.filter { it.asleepMinutes > 0 }.groupBy { day(it.end) }
            val exercise = sessions.groupBy { day(it.startedAt) }
                .mapValues { (_, l) -> l.sumOf { ((it.endedAt - it.startedAt) / 60_000).toInt() } }
            val out = mutableListOf<HealthDayEntity>()
            var d = first
            while (!d.isAfter(last)) {
                val n = sleep[d]
                val longest = n?.maxBy { it.end - it.start }
                val row = HealthDayEntity(
                    id = d.toEpochDay(), date = d.toString(),
                    steps = steps[d]?.takeIf { it > 0 },
                    restingHeartRate = heart[d],
                    sleepMinutes = n?.sumOf { it.asleepMinutes },
                    sleepStart = longest?.start, sleepEnd = longest?.end,
                    exerciseMinutes = exercise[d]?.takeIf { it > 0 },
                    heartRateMin = extras.heart[d]?.min, heartRateAvg = extras.heart[d]?.avg, heartRateMax = extras.heart[d]?.max,
                    spo2 = extras.spo2[d]?.let { Math.round(it * 10) / 10.0 },
                    hrvMs = extras.hrv[d]?.let { Math.round(it * 10) / 10.0 },
                    activeKcal = extras.kcal[d]?.takeIf { it > 0 }?.let { Math.round(it).toDouble() },
                    distanceM = extras.distance[d]?.takeIf { it > 0 }?.let { Math.round(it).toDouble() },
                    sleepDeepMinutes = n?.sumOf { it.deep }?.takeIf { it > 0 },
                    sleepLightMinutes = n?.sumOf { it.light }?.takeIf { it > 0 },
                    sleepRemMinutes = n?.sumOf { it.rem }?.takeIf { it > 0 },
                    sleepAwakeMinutes = n?.sumOf { it.awake }?.takeIf { it > 0 },
                    sleepStages = n?.let { SleepTimeline.encode(it.flatMap(Night::stages)) },
                    source = (listOfNotNull(extras.sources[d]) + n.orEmpty().map { it.origin }).flatMap { it.split(',') }
                        .filter { it.isNotBlank() }.distinct().joinToString(",").ifEmpty { null },
                )
                val hasData = listOf(
                    row.steps, row.restingHeartRate, row.sleepMinutes, row.exerciseMinutes, row.heartRateAvg, row.spo2, row.hrvMs, row.activeKcal, row.distanceM,
                ).any { it != null }
                if (hasData) out += row
                d = d.plusDays(1)
            }
            return out
        }

        private val nonCardio = setOf(
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
            ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS, ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING,
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA, ExerciseSessionRecord.EXERCISE_TYPE_PILATES,
            ExerciseSessionRecord.EXERCISE_TYPE_GUIDED_BREATHING,
        )

        private val bodyweight = setOf(
            Equipment.REPS_ONLY, Equipment.DURATION, Equipment.WEIGHTED_BODYWEIGHT, Equipment.ASSISTED_BODYWEIGHT,
        )

        /** Strength by default; calisthenics when it's all bodyweight; a cardio type for a lone cardio exercise, and "other" for several. */
        internal fun exerciseType(exercises: List<Pair<String, Equipment>>): Int {
            val (name, equipment) = exercises.singleOrNull() ?: ("" to null)
            if (equipment == Equipment.CARDIO) {
                val n = name.lowercase()
                return when {
                    "treadmill" in n -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
                    "run" in n -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
                    "indoor" in n || "stationary" in n -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY
                    "cycl" in n || "bike" in n -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
                    "row" in n -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE
                    "elliptical" in n -> ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL
                    "stair" in n -> ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE
                    "walk" in n -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
                    "swim" in n -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
                    "hik" in n -> ExerciseSessionRecord.EXERCISE_TYPE_HIKING
                    else -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
                }
            }
            if (exercises.isNotEmpty() && exercises.all { it.second == Equipment.CARDIO }) return ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
            return if (exercises.isNotEmpty() && exercises.all { it.second in bodyweight }) ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS
            else ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        }

        fun typeLabel(type: Int): String = when (type) {
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Run"
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walk"
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "Hike"
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Ride"
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swim"
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING, ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "Row"
            ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "Elliptical"
            ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING, ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE -> "Stairs"
            ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
            ExerciseSessionRecord.EXERCISE_TYPE_BOXING, ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS -> "Combat"
            ExerciseSessionRecord.EXERCISE_TYPE_SOCCER, ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL,
            ExerciseSessionRecord.EXERCISE_TYPE_TENNIS, ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON,
            ExerciseSessionRecord.EXERCISE_TYPE_SQUASH, ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL -> "Sport"
            else -> "Workout"
        }
    }
}
