package app.stronger.data

import kotlin.random.Random
import kotlinx.serialization.Serializable

/** How many exercises a pool draws when it hasn't been told. */
const val DEFAULT_POOL_DRAW = 6

/**
 * A live workout started from a pool: every exercise in the pool (with its planned sets), when each
 * was last done from this pool, and body parts, so the workout can reshuffle, swap and draw more.
 */
@Serializable
data class PoolState(
    val exercises: List<SessionExercise>,
    val lastDone: Map<Long, Long> = emptyMap(),
    val bodyParts: Map<Long, BodyPart> = emptyMap(),
    val draw: Int = DEFAULT_POOL_DRAW,
    /** A body part skipped lately (see [skippedBodyPart]) that draws should include when the pool has it. */
    val favour: BodyPart? = null,
)

/** Days since last done, capped: anything this stale (or never done) is equally due. */
private const val MAX_DUE_DAYS = 42.0

/** How due an exercise is: 1 when done today, rising by a day's worth up to [MAX_DUE_DAYS]. */
internal fun dueWeight(lastDone: Long?, now: Long): Double =
    if (lastDone == null) MAX_DUE_DAYS else (1.0 + (now - lastDone).coerceAtLeast(0) / DAY.toDouble()).coerceAtMost(MAX_DUE_DAYS)

/**
 * Picks [count] of [candidates] at random, spread over body parts and favouring exercises not done
 * lately: each pick comes from a body part picked least so far (bigger and more overdue body parts
 * more likely), then an exercise within it weighted by [dueWeight]. Returns them in random order.
 * Duplicated exercise ids count once; [alreadyPicked] counts towards the body-part spread. A
 * [favour]ed body part (one skipped lately) gets the first pick when the pool has it and nothing
 * picked is from it yet.
 */
fun drawFromPool(
    candidates: List<SessionExercise>,
    count: Int,
    lastDone: Map<Long, Long>,
    bodyParts: Map<Long, BodyPart>,
    now: Long = System.currentTimeMillis(),
    random: Random = Random.Default,
    alreadyPicked: List<Long> = emptyList(),
    favour: BodyPart? = null,
): List<SessionExercise> {
    val left = candidates.distinctBy { it.exerciseId }.filter { it.exerciseId !in alreadyPicked }.toMutableList()
    val perPart = mutableMapOf<BodyPart?, Int>()
    alreadyPicked.forEach { id -> bodyParts[id].let { perPart[it] = (perPart[it] ?: 0) + 1 } }
    fun <T> weighted(items: List<T>, weight: (T) -> Double): T {
        val weights = items.map(weight)
        var r = random.nextDouble() * weights.sum()
        var i = 0
        while (i < items.lastIndex && r >= weights[i]) { r -= weights[i]; i++ }
        return items[i]
    }
    val picked = mutableListOf<SessionExercise>()
    while (picked.size < count && left.isNotEmpty()) {
        val byPart = left.groupBy { bodyParts[it.exerciseId] }
        val fewest = byPart.keys.minOf { perPart[it] ?: 0 }
        val part = favour?.takeIf { it in byPart && (perPart[it] ?: 0) == 0 }
            ?: weighted(byPart.keys.filter { (perPart[it] ?: 0) == fewest }) { p -> byPart.getValue(p).sumOf { dueWeight(lastDone[it.exerciseId], now) } }
        val ex = weighted(byPart.getValue(part)) { dueWeight(lastDone[it.exerciseId], now) }
        left.remove(ex)
        picked += ex
        perPart[part] = (perPart[part] ?: 0) + 1
    }
    return picked.shuffled(random)
}

/** A live session drawn from a pool template, its supersets dropped since the order is random. */
fun poolSession(
    t: TemplateEntity,
    exercises: List<SessionExercise>,
    count: Int,
    lastDone: Map<Long, Long>,
    bodyParts: Map<Long, BodyPart>,
    now: Long = System.currentTimeMillis(),
    random: Random = Random.Default,
    favour: BodyPart? = null,
): Session {
    val all = exercises.map { it.copy(supersetId = null) }
    val state = PoolState(all, lastDone, bodyParts, count, favour)
    return Session(
        name = t.name, notes = t.notes, templateId = t.id, startedAt = now,
        exercises = drawFromPool(all, count, lastDone, bodyParts, now, random, favour = favour).freshCopy(), pool = state,
    )
}

/** Draws a new subset and order with the same count; only sensible before any set is ticked. */
fun Session.reshuffled(now: Long = System.currentTimeMillis(), random: Random = Random.Default): Session {
    val p = pool ?: return this
    return copy(exercises = drawFromPool(p.exercises, exercises.size.coerceAtLeast(1), p.lastDone, p.bodyParts, now, random, favour = p.favour).freshCopy())
}

/** Pool exercises not in the workout right now. */
val Session.poolLeft: List<SessionExercise>
    get() {
        val p = pool ?: return emptyList()
        val inUse = exercises.map { it.exerciseId }.toSet()
        return p.exercises.filter { it.exerciseId !in inUse }
    }

/** Replaces the exercise [key] with a weighted random one left in the pool; unchanged when none is left. */
fun Session.swapFromPool(key: Long, now: Long = System.currentTimeMillis(), random: Random = Random.Default): Session {
    val p = pool ?: return this
    val others = exercises.filter { it.key != key }.map { it.exerciseId }
    val pick = drawFromPool(poolLeft, 1, p.lastDone, p.bodyParts, now, random, alreadyPicked = others).firstOrNull() ?: return this
    val fresh = listOf(pick).freshCopy().first()
    return copy(exercises = exercises.map { if (it.key == key) fresh.copy(supersetId = it.supersetId) else it })
}

/** Adds one more weighted random exercise from what's left in the pool. */
fun Session.drawAnother(now: Long = System.currentTimeMillis(), random: Random = Random.Default): Session {
    val p = pool ?: return this
    val pick = drawFromPool(poolLeft, 1, p.lastDone, p.bodyParts, now, random, alreadyPicked = exercises.map { it.exerciseId }).firstOrNull() ?: return this
    return copy(exercises = exercises + listOf(pick).freshCopy())
}
