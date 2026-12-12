package app.stronger.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

private val Context.dataStore by preferencesDataStore("settings")

@Serializable
data class AppSettings(
    val unit: WeightUnit = WeightUnit.KG,
    val defaultRestSeconds: Int = 120,
    val timerVibrate: Boolean = true,
    val timerSound: Boolean = true,
    /** Seconds to get into position before a set timer starts counting; 0 starts it at once. */
    val setCountdownSeconds: Int = 3,
    /** Seconds past a timed set's goal that still log just the goal, to allow for reaching Done; 0 logs the exact time. */
    val goalGraceSeconds: Int = 5,
    val keepScreenOn: Boolean = true,
    val barWeightKg: Double = 20.0,
    /** Plate sizes in the user's unit, heaviest first. */
    val plates: List<Double> = DefaultKgPlates,
    /** The plate list for the unit that isn't selected, restored when switching back; null means that unit's defaults. */
    val otherPlates: List<Double>? = null,
    val weeklyGoal: Int = 3,
    /** Sync workouts and body measurements with Health Connect. */
    val healthConnect: Boolean = false,
    /** Ask for reps in reserve after each working set. */
    val trackEffort: Boolean = true,
    /** When the deload suggestion was last dismissed. */
    val deloadDismissedAt: Long = 0,
    /** The month ("2026-10") whose recap card was last dismissed. */
    val recapDismissed: String = "",
    /**
     * Which app's steps, sleep, heart rate and the rest to use when several write the same thing:
     * "" prefers a wearable's app (Gadgetbridge, Huawei Health…) on days it has data, "*" takes
     * Health Connect's merged figures, anything else is a package to prefer.
     */
    val healthSource: String = "",
    /** The skipped body part card last dismissed, as "LEGS@<when it was last trained>", so it returns only for a new gap. */
    val balanceDismissed: String = "",
    /** What corrections to new exercises' guessed body part and category taught (see [guessExercise]). */
    val exerciseHints: ExerciseHints = ExerciseHints(),
)

val DefaultKgPlates = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)
val DefaultLbPlates = listOf(45.0, 35.0, 25.0, 10.0, 5.0, 2.5)
private const val BAR_KG = 20.0
private const val BAR_LB = 45.0

/**
 * Switches the weight unit. Each unit keeps its own plate list, and a bar that was the standard
 * one (20 kg or 45 lb) becomes the standard bar of the new unit.
 */
fun AppSettings.withUnit(u: WeightUnit): AppSettings {
    if (u == unit) return this
    val bar = when {
        u == WeightUnit.LB && kotlin.math.abs(barWeightKg - BAR_KG) < 0.05 -> BAR_LB / WeightUnit.LB.perKg
        u == WeightUnit.KG && kotlin.math.abs(barWeightKg * WeightUnit.LB.perKg - BAR_LB) < 0.05 -> BAR_KG
        else -> barWeightKg
    }
    val restored = otherPlates ?: if (u == WeightUnit.KG) DefaultKgPlates else DefaultLbPlates
    return copy(unit = u, barWeightKg = bar, plates = restored, otherPlates = plates)
}

class SettingsStore(private val context: Context) {
    private object K {
        val unit = stringPreferencesKey("unit")
        val rest = intPreferencesKey("rest")
        val vibrate = booleanPreferencesKey("vibrate")
        val sound = booleanPreferencesKey("sound")
        val setCountdown = intPreferencesKey("set_countdown")
        val goalGrace = intPreferencesKey("goal_grace")
        val screenOn = booleanPreferencesKey("screen_on")
        val bar = doublePreferencesKey("bar")
        val plates = stringPreferencesKey("plates")
        val otherPlates = stringPreferencesKey("plates_other")
        val goal = intPreferencesKey("goal")
        val health = booleanPreferencesKey("health_connect")
        val effort = booleanPreferencesKey("track_effort")
        val deloadDismissed = longPreferencesKey("deload_dismissed")
        val recapDismissed = stringPreferencesKey("recap_dismissed")
        val healthSource = stringPreferencesKey("health_source")
        val balanceDismissed = stringPreferencesKey("balance_dismissed")
        val exerciseHints = stringPreferencesKey("exercise_hints")
        val nudgedOn = stringPreferencesKey("nudged_on")
        val seeded = booleanPreferencesKey("seeded")
        val seedVersion = intPreferencesKey("seed_version")
        val recordsVersion = intPreferencesKey("records_version")
        val hcToken = stringPreferencesKey("hc_changes_token")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    private fun Preferences.toSettings(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            unit = this[K.unit]?.let { runCatching { WeightUnit.valueOf(it) }.getOrNull() } ?: d.unit,
            defaultRestSeconds = this[K.rest] ?: d.defaultRestSeconds,
            timerVibrate = this[K.vibrate] ?: d.timerVibrate,
            timerSound = this[K.sound] ?: d.timerSound,
            setCountdownSeconds = this[K.setCountdown] ?: d.setCountdownSeconds,
            goalGraceSeconds = this[K.goalGrace] ?: d.goalGraceSeconds,
            keepScreenOn = this[K.screenOn] ?: d.keepScreenOn,
            barWeightKg = this[K.bar] ?: d.barWeightKg,
            plates = this[K.plates]?.split(',')?.mapNotNull { it.toDoubleOrNull() } ?: d.plates,
            otherPlates = this[K.otherPlates]?.split(',')?.mapNotNull { it.toDoubleOrNull() },
            weeklyGoal = this[K.goal] ?: d.weeklyGoal,
            healthConnect = this[K.health] ?: d.healthConnect,
            trackEffort = this[K.effort] ?: d.trackEffort,
            deloadDismissedAt = this[K.deloadDismissed] ?: d.deloadDismissedAt,
            recapDismissed = this[K.recapDismissed] ?: d.recapDismissed,
            healthSource = this[K.healthSource] ?: d.healthSource,
            balanceDismissed = this[K.balanceDismissed] ?: d.balanceDismissed,
            exerciseHints = this[K.exerciseHints]?.let { runCatching { AppJson.decodeFromString<ExerciseHints>(it) }.getOrNull() } ?: d.exerciseHints,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val s = transform(p.toSettings())
            p[K.unit] = s.unit.name
            p[K.rest] = s.defaultRestSeconds
            p[K.vibrate] = s.timerVibrate
            p[K.sound] = s.timerSound
            p[K.setCountdown] = s.setCountdownSeconds
            p[K.goalGrace] = s.goalGraceSeconds
            p[K.screenOn] = s.keepScreenOn
            p[K.bar] = s.barWeightKg
            p[K.plates] = s.plates.joinToString(",")
            s.otherPlates?.let { p[K.otherPlates] = it.joinToString(",") } ?: p.remove(K.otherPlates)
            p[K.goal] = s.weeklyGoal
            p[K.health] = s.healthConnect
            p[K.effort] = s.trackEffort
            p[K.deloadDismissed] = s.deloadDismissedAt
            p[K.recapDismissed] = s.recapDismissed
            p[K.healthSource] = s.healthSource
            p[K.balanceDismissed] = s.balanceDismissed
            p[K.exerciseHints] = AppJson.encodeToString(s.exerciseHints)
        }
    }

    /** 0 when never seeded; installs from before versions existed count as version 1 (the `seeded` flag). */
    suspend fun seedVersion(): Int = context.dataStore.data.first().let { it[K.seedVersion] ?: if (it[K.seeded] == true) 1 else 0 }
    suspend fun setSeedVersion(v: Int) { context.dataStore.edit { it[K.seedVersion] = v; it[K.seeded] = true } }

    /** Which revision of the record rules saved trophies were last recalculated with. */
    suspend fun recordsVersion(): Int = context.dataStore.data.first()[K.recordsVersion] ?: 0
    suspend fun setRecordsVersion(v: Int) { context.dataStore.edit { it[K.recordsVersion] = v } }

    /** The day ("2026-10-30") the last weekly-goal reminder went out, so there's one a day at most. */
    suspend fun nudgedOn(): String? = context.dataStore.data.first()[K.nudgedOn]
    suspend fun setNudgedOn(day: String) { context.dataStore.edit { it[K.nudgedOn] = day } }

    /**
     * Health Connect changes token for incremental body-measurement imports. It's per device, so it
     * lives in health_daily.xml (left out of backups, see data_extraction_rules.xml) rather than the
     * backed-up DataStore; the old DataStore copy is dropped on the next write.
     */
    private val hcPrefs get() = context.getSharedPreferences("health_daily", Context.MODE_PRIVATE)
    fun healthToken(): String? = hcPrefs.getString("hc_changes_token", null)
    suspend fun setHealthToken(token: String?) {
        hcPrefs.edit().apply { if (token == null) remove("hc_changes_token") else putString("hc_changes_token", token) }.apply()
        context.dataStore.edit { it.remove(K.hcToken) }
    }
}
