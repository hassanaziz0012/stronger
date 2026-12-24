package app.stronger.data

import kotlinx.serialization.Serializable

/**
 * Fills in a new exercise's body part and category from its name, with fixed rules and no network:
 * equipment from obvious words ("Cable", "Dumbbell", "Smith"...), the body part from exercises in
 * the library that share a word with it ("Cable Fly" shares "fly" with "Chest Fly (Dumbbell)", so
 * Chest). Words the user taught it by correcting a guess (see [learnFromCorrection]) come first.
 * Anything it can't tell stays null, and the editor keeps its default.
 */
data class ExerciseGuess(val bodyPart: BodyPart?, val equipment: Equipment?)

/** Marks an [ExerciseHints] key as a whole name rather than a word. */
internal const val PHRASE = "="

/**
 * What corrections taught the guesser: lowercase words, or (for names made only of words the
 * library knows) the whole name after [PHRASE], e.g. "=cable fly", to the body part or category the
 * user picked instead. A whole-name key only ever matches that same name.
 */
@Serializable
data class ExerciseHints(
    val bodyParts: Map<String, BodyPart> = emptyMap(),
    val equipment: Map<String, Equipment> = emptyMap(),
)

/**
 * Lifts whose names hold a cardio or timed word ("Walking Lunge", "Hang Clean"): that word says nothing
 * about how they're logged. A gear word still does ("Hang Clean (Barbell)").
 */
private val LiftPhrases = listOf("walking lunge", "farmer walk", "farmer s walk", "farmer carry", "hang clean", "hang power clean", "hang snatch", "hang power snatch")
    .map { it.split(' ') }

/** Phrases first, so "trap bar" wins over a lone word. */
private val EquipmentWords: List<Pair<List<String>, Equipment>> = listOf(
    listOf("smith machine") to Equipment.MACHINE,
    listOf("trap bar", "hex bar", "ez bar", "ez curl bar", "landmine") to Equipment.BARBELL,
    listOf("resistance band") to Equipment.BAND,
    listOf("jump rope", "rowing machine", "stair climber") to Equipment.CARDIO,
    listOf("barbell", "bb") to Equipment.BARBELL,
    listOf("dumbbell", "db") to Equipment.DUMBBELL,
    listOf("cable", "rope") to Equipment.CABLE,
    listOf("machine", "smith", "hammer strength", "selectorized") to Equipment.MACHINE,
    listOf("kettlebell", "kb") to Equipment.KETTLEBELL,
    listOf("band", "banded") to Equipment.BAND,
    listOf("weighted") to Equipment.WEIGHTED_BODYWEIGHT,
    listOf("assisted") to Equipment.ASSISTED_BODYWEIGHT,
    listOf("plank", "hold", "hang", "wall sit", "isometric") to Equipment.DURATION,
    listOf("treadmill", "run", "running", "jog", "jogging", "walk", "walking", "bike", "cycling", "elliptical", "rower", "erg", "swim", "swimming", "stairmaster", "skipping") to Equipment.CARDIO,
)

/** Muscle names that settle the body part on their own, whatever the library says. */
private val BodyWords: Map<String, BodyPart> = buildMap {
    listOf("chest", "pec", "pectoral").forEach { put(it, BodyPart.CHEST) }
    listOf("back", "lat", "lats", "rhomboid", "trap", "traps").forEach { put(it, BodyPart.BACK) }
    listOf("shoulder", "delt", "deltoid").forEach { put(it, BodyPart.SHOULDERS) }
    listOf("bicep", "tricep", "forearm", "wrist").forEach { put(it, BodyPart.ARMS) }
    listOf("leg", "quad", "hamstring", "glute", "calf", "calve", "adductor", "abductor", "hip").forEach { put(it, BodyPart.LEGS) }
    listOf("ab", "abs", "core", "oblique").forEach { put(it, BodyPart.CORE) }
}

/** Words that say nothing about the exercise. */
private val StopWords = setOf("a", "an", "the", "and", "with", "on", "of", "to", "in", "for", "one", "single", "arm", "alternating", "seated", "standing", "lying", "incline", "decline", "close", "wide", "grip", "bent", "over")

/** Lowercase words with simple plurals folded ("curls" → "curl", "flyes" → "fly"). */
internal fun nameWords(name: String): List<String> =
    name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.map { w ->
        when {
            w == "flyes" || w == "flies" || w == "flys" -> "fly"
            w == "abs" -> w
            w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
            else -> w
        }
    }

private fun List<String>.containsPhrase(phrase: String): Boolean {
    val p = phrase.split(' ')
    return windowed(p.size).any { it == p }
}

/** Words for gear, which say nothing about the body part; "plank" or "run" still do. */
private val SingleEquipmentWords: Set<String> = EquipmentWords.filter { it.second != Equipment.DURATION && it.second != Equipment.CARDIO }
    .flatMap { it.first }.filter { ' ' !in it }.toSet()
private val EquipmentPhrases: List<List<String>> = EquipmentWords.flatMap { it.first }.filter { ' ' in it }.map { it.split(' ') }

/**
 * The name's words that can say something about the body part: no equipment ("cable", or "trap
 * bar" as a phrase, while "curl" on its own stays) or filler words.
 */
internal fun contentWords(words: List<String>): List<String> {
    val covered = BooleanArray(words.size)
    EquipmentPhrases.forEach { p ->
        words.indices.forEach { i -> if (i + p.size <= words.size && words.subList(i, i + p.size) == p) (i until i + p.size).forEach { covered[it] = true } }
    }
    return words.filterIndexed { i, w -> !covered[i] && w !in SingleEquipmentWords && w !in StopWords && w.toIntOrNull() == null }.distinct()
}

/** The equipment an obvious word in [words] names, if any. */
private fun equipmentFromWords(words: List<String>): Equipment? {
    val lift = LiftPhrases.any { p -> words.windowed(p.size).any { it == p } }
    return EquipmentWords.firstNotNullOfOrNull { (phrases, eq) ->
        eq.takeIf { !(lift && (eq == Equipment.CARDIO || eq == Equipment.DURATION)) && phrases.any { words.containsPhrase(it) } }
    }
}

/**
 * Guesses [name]'s body part and category from [library] (the exercises already in the app, the
 * built-in ones included) and what corrections taught it ([hints]). Null fields couldn't be told.
 */
fun guessExercise(name: String, library: List<ExerciseEntity>, hints: ExerciseHints = ExerciseHints()): ExerciseGuess {
    val words = nameWords(name)
    if (words.isEmpty()) return ExerciseGuess(null, null)
    val content = contentWords(words)
    val phrase = PHRASE + content.joinToString(" ")

    val equipment = hints.equipment[phrase]
        ?: content.firstNotNullOfOrNull { hints.equipment[it] }
        ?: equipmentFromWords(words)

    val taught = hints.bodyParts[phrase]
        ?: content.mapNotNull { hints.bodyParts[it] }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    val part = taught
        ?: content.firstNotNullOfOrNull { BodyWords[it] }
        ?: libraryBodyPart(content, library)
        ?: BodyPart.CARDIO.takeIf { equipment == Equipment.CARDIO }
    return ExerciseGuess(part, equipment)
}

/**
 * Library exercises sharing words with [content] vote for their body part, each by how closely the
 * two names match (shared words squared over both names' word counts), so "Cable Fly" goes with
 * "Chest Fly" rather than "Reverse Fly", and "Reverse Cable Fly" the other way. Muscle names in the
 * library's names don't count as words, since [BodyWords] handles those. Null with nothing in
 * common, or on a tie.
 */
private fun libraryBodyPart(content: List<String>, library: List<ExerciseEntity>): BodyPart? {
    val query = content.filter { it !in BodyWords }.toSet()
    if (query.isEmpty()) return null
    val votes = mutableMapOf<BodyPart, Double>()
    library.forEach { e ->
        val words = contentWords(nameWords(e.name)).filter { it !in BodyWords }.toSet()
        val shared = words.count { it in query }
        if (shared == 0) return@forEach
        votes[e.bodyPart] = (votes[e.bodyPart] ?: 0.0) + shared * shared / (words.size * query.size).toDouble()
    }
    val best = votes.maxByOrNull { it.value } ?: return null
    return best.key.takeIf { votes.count { kotlin.math.abs(it.value - best.value) < 1e-9 } == 1 }
}

/**
 * Remembers a correction: the user saved [name] as [part] and [equipment] where the editor showed
 * [shownPart] and [shownEquipment]. Words the [library] doesn't know (like "landmine") learn the
 * pick; a name made only of words it knows learns it as a whole phrase, so correcting "Cable Fly"
 * to Shoulders doesn't teach "fly" that every fly is a shoulder exercise. Unchanged fields teach nothing.
 */
fun ExerciseHints.learnFromCorrection(
    name: String,
    shownPart: BodyPart,
    part: BodyPart,
    shownEquipment: Equipment,
    equipment: Equipment,
    library: List<ExerciseEntity>,
): ExerciseHints {
    val words = nameWords(name)
    val content = contentWords(words)
    if (content.isEmpty()) return this
    val known = library.flatMap { contentWords(nameWords(it.name)) }.toSet() + BodyWords.keys
    val unknown = content.filter { it !in known }
    val keys = unknown.ifEmpty { listOf(PHRASE + content.joinToString(" ")) }
    var out = this
    if (part != shownPart) out = out.copy(bodyParts = out.bodyParts + keys.associateWith { part })
    // A category is only learned from an unfamiliar word: "row" alone says nothing about equipment.
    if (equipment != shownEquipment && equipmentFromWords(words) == null && unknown.isNotEmpty()) {
        out = out.copy(equipment = out.equipment + unknown.associateWith { equipment })
    }
    return out
}
