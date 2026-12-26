package app.stronger.data

import kotlinx.serialization.Serializable

/**
 * A named group of exercises within a template, like "Back" and "Biceps" in a Pull template. A
 * workout started from the template shows the same groups.
 *
 * Sections live in [Session.sections], in order; each exercise names its section by
 * [SessionExercise.sectionKey]. A saved template keeps no list of its own: each exercise carries its
 * section's key and name ([SessionExercise.sectionName]), so the template's JSON column (and with it
 * backups, cloud sync and cloud edits) needs no new column, and [sectionsOf] rebuilds the list on
 * load. That means a section with no exercises isn't kept when the template is saved.
 *
 * Exercises without a section come first, then each section's exercises in section order
 * ([withSectionOrder] keeps it that way after every edit). Supersets never cross sections.
 */
@Serializable
data class SessionSection(val key: Long, val name: String)

/** Sections named by [exercises] (saved template exercises), in the order they first appear. */
fun sectionsOf(exercises: List<SessionExercise>): List<SessionSection> =
    exercises.mapNotNull { ex ->
        val key = ex.sectionKey ?: return@mapNotNull null
        SessionSection(key, ex.sectionName?.takeIf { it.isNotBlank() } ?: "Section")
    }.distinctBy { it.key }

/** A session from saved template [exercises], with their sections. */
fun Session.withTemplateSections(): Session = copy(sections = sectionsOf(exercises)).withSectionOrder()

/**
 * Puts exercises in section order: those without a section first, then each section's in turn,
 * keeping their order within. Forgets sections an exercise names that no longer exist, and takes
 * apart supersets split across sections.
 */
fun Session.withSectionOrder(): Session {
    if (sections.isEmpty() && exercises.none { it.sectionKey != null }) return this
    val known = sections.map { it.key }.toSet()
    val cleaned = exercises.map { if (it.sectionKey != null && it.sectionKey !in known) it.copy(sectionKey = null, sectionName = null) else it }
    val ordered = cleaned.filter { it.sectionKey == null } + sections.flatMap { s -> cleaned.filter { it.sectionKey == s.key } }
    val split = ordered.filter { it.supersetId != null }.groupBy { it.supersetId }
        .filterValues { members -> members.map { it.sectionKey }.distinct().size > 1 }.keys
    val fixed = if (split.isEmpty()) ordered else ordered.map { if (it.supersetId in split) it.copy(supersetId = null) else it }
    return copy(exercises = fixed)
}

/** Whether this session can be organized into sections: templates and workouts, but not pools. */
val Session.canHaveSections: Boolean get() = !isPool && pool == null

/** Adds an empty section called [name] at the end. */
fun Session.addSection(name: String, key: Long = Keys.next()): Session =
    copy(sections = sections + SessionSection(key, name.trim().ifBlank { "Section" }))

fun Session.renameSection(key: Long, name: String): Session =
    copy(sections = sections.map { if (it.key == key) it.copy(name = name.trim().ifBlank { it.name }) else it })

/** Moves section [key] [delta] places up (negative) or down, its exercises with it. */
fun Session.moveSection(key: Long, delta: Int): Session {
    val i = sections.indexOfFirst { it.key == key }
    val j = i + delta
    if (i < 0 || j !in sections.indices) return this
    val list = sections.toMutableList()
    list.add(j, list.removeAt(i))
    return copy(sections = list).withSectionOrder()
}

/** Deletes section [key]. Its exercises are removed too when [withExercises], else they lose their section. */
fun Session.removeSection(key: Long, withExercises: Boolean): Session {
    val rest = copy(sections = sections.filterNot { it.key == key })
    val exercises = if (withExercises) rest.exercises.filterNot { it.sectionKey == key }
    else rest.exercises.map { if (it.sectionKey == key) it.copy(sectionKey = null, sectionName = null) else it }
    return rest.copy(exercises = exercises.dissolveLonelySupersets()).withSectionOrder()
}

/**
 * Moves exercise [exKey] to the end of section [sectionKey] (null: to the exercises without a
 * section). It leaves its superset, since supersets stay within a section.
 */
fun Session.moveToSection(exKey: Long, sectionKey: Long?): Session {
    val ex = exercises.firstOrNull { it.key == exKey } ?: return this
    if (ex.sectionKey == sectionKey) return this
    if (sectionKey != null && sections.none { it.key == sectionKey }) return this
    val moved = ex.copy(sectionKey = sectionKey, sectionName = null, supersetId = null)
    return copy(exercises = (exercises.filterNot { it.key == exKey } + moved).dissolveLonelySupersets()).withSectionOrder()
}

/**
 * Drops exercise [exKey] into section [sectionKey] (null: among those without one) at [index]
 * within that section's other exercises, for drag-and-drop reordering. It leaves its superset when it
 * changes section or ends up away from the others in it.
 */
fun Session.moveExerciseTo(exKey: Long, sectionKey: Long?, index: Int): Session {
    val ex = exercises.firstOrNull { it.key == exKey } ?: return this
    if (sectionKey != null && sections.none { it.key == sectionKey }) return this
    val others = exercises.filterNot { it.key == exKey }
    val inSection = others.filter { it.sectionKey == sectionKey }
    val moved = if (ex.sectionKey == sectionKey) ex else ex.copy(sectionKey = sectionKey, sectionName = null, supersetId = null)
    val anchor = inSection.getOrNull(index.coerceAtLeast(0))
    val list = others.toMutableList()
    list.add(if (anchor == null) list.size else list.indexOf(anchor), moved)
    // In section order first: at the end of its section, it's still at the end of the whole list here.
    val placed = copy(exercises = list).withSectionOrder()
    return placed.copy(exercises = placed.exercises.leaveSupersetIfApart(exKey))
}

/** Lets exercise [key], just moved, go from its superset when it's no longer next to the others in it. */
internal fun List<SessionExercise>.leaveSupersetIfApart(key: Long): List<SessionExercise> {
    val id = firstOrNull { it.key == key }?.supersetId
    val at = indices.filter { id != null && this[it].supersetId == id }
    val together = at.isEmpty() || at.last() - at.first() + 1 == at.size
    return (if (together) this else map { if (it.key == key) it.copy(supersetId = null) else it }).dissolveLonelySupersets()
}

/** Exercises in section [key], or without a section when null. */
fun Session.exercisesIn(key: Long?): List<SessionExercise> = exercises.filter { it.sectionKey == key }

/** The section that new exercises join when no section is chosen: the last one, so they show at the end. */
val Session.lastSectionKey: Long? get() = if (canHaveSections) sections.lastOrNull()?.key else null

/** Fills in each exercise's section name, for saving as a template; drops sections that no longer exist. */
fun Session.namedSections(): Session {
    val names = sections.associate { it.key to it.name }
    return copy(exercises = withSectionOrder().exercises.map { ex ->
        val name = ex.sectionKey?.let { names[it] }
        if (name == null) ex.copy(sectionKey = null, sectionName = null) else ex.copy(sectionName = name)
    })
}

/**
 * Gives a session rebuilt from a finished workout the sections of [template] (saved template
 * exercises), for "Update template with today's sets": each exercise takes the section of the same
 * exercise in the template; one the template doesn't have takes the section of the exercise before it
 * (or after it, at the start).
 */
fun Session.withSectionsFrom(template: List<SessionExercise>): Session {
    val sections = sectionsOf(template)
    if (sections.isEmpty()) return this
    val left = template.toMutableList()
    // null: not in the template. NO_SECTION: in it, without a section.
    val keys: MutableList<Long?> = exercises.map { ex ->
        val i = left.indexOfFirst { it.exerciseId == ex.exerciseId }
        if (i < 0) null else left.removeAt(i).sectionKey ?: NO_SECTION
    }.toMutableList()
    for (i in keys.indices) if (keys[i] == null) keys[i] = keys.take(i).lastOrNull { it != null }
    for (i in keys.indices.reversed()) if (keys[i] == null) keys[i] = keys.drop(i + 1).firstOrNull { it != null }
    return copy(
        sections = sections,
        exercises = exercises.mapIndexed { i, ex -> ex.copy(sectionKey = keys[i]?.takeIf { it != NO_SECTION }, sectionName = null) },
    ).withSectionOrder()
}

/** Marks a matched exercise that had no section, so it isn't taken for one the template lacks. */
private const val NO_SECTION = Long.MIN_VALUE

internal fun List<SessionExercise>.dissolveLonelySupersets(): List<SessionExercise> {
    val counts = mapNotNull { it.supersetId }.groupingBy { it }.eachCount()
    return map { if (it.supersetId != null && counts[it.supersetId] == 1) it.copy(supersetId = null) else it }
}
