package app.stronger.data

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The four auto-detecting features: workout names, exercise guesses, the balance watch and lift timing. */
class AutoDetectTest {
    private val day = 86_400_000L
    private val zone = ZoneId.of("Asia/Karachi")
    private val library = SeedExercises

    // ---- Workouts named by what you trained ----

    @Test fun nameListsTheMainBodyPartsMostSetsFirst() {
        assertEquals("Back & Arms", trainedName(List(9) { BodyPart.BACK } + List(6) { BodyPart.ARMS }))
        assertEquals("Chest, Shoulders & Arms", trainedName(List(8) { BodyPart.CHEST } + List(4) { BodyPart.SHOULDERS } + List(4) { BodyPart.ARMS }))
        assertEquals("Legs", trainedName(List(12) { BodyPart.LEGS }))
        val six = listOf(BodyPart.CHEST, BodyPart.BACK, BodyPart.SHOULDERS, BodyPart.ARMS, BodyPart.LEGS, BodyPart.CORE)
        assertEquals("no part has a fifth", "Full Body", trainedName(six.flatMap { p -> List(3) { p } }))
    }

    @Test fun aStrayExerciseDoesntMakeTheName() {
        // 2 core sets out of 14 is under a fifth.
        assertEquals("Legs", trainedName(List(12) { BodyPart.LEGS } + List(2) { BodyPart.CORE }))
    }

    @Test fun upperBodyFullBodyAndCardio() {
        val upper = listOf(BodyPart.CHEST, BodyPart.BACK, BodyPart.SHOULDERS, BodyPart.ARMS).flatMap { p -> List(3) { p } }
        assertEquals("Upper Body", trainedName(upper))
        assertEquals("Full Body", trainedName(upper + List(3) { BodyPart.LEGS }))
        assertEquals("Cardio", trainedName(List(2) { BodyPart.CARDIO }))
        assertEquals("Legs", trainedName(List(6) { BodyPart.LEGS } + List(4) { BodyPart.CARDIO }))
        assertNull(trainedName(emptyList()))
    }

    private fun session(name: String, vararg exercises: Pair<Long, List<SessionSet>>) =
        Session(name = name, exercises = exercises.map { (id, sets) -> SessionExercise(key = Keys.next(), exerciseId = id, sets = sets) })

    private fun done(n: Int, type: SetType = SetType.NORMAL) = List(n) { SessionSet(key = Keys.next(), type = type, weightKg = 50.0, reps = 8, done = true) }

    @Test fun aDefaultNameIsReplacedAndARealOneKept() {
        val parts = mapOf(1L to BodyPart.BACK, 2L to BodyPart.ARMS, 3L to BodyPart.LEGS)
        val s = session("Evening Workout", 1L to done(4), 2L to done(3), 3L to done(5, SetType.WARMUP))
        assertEquals("Back & Arms", s.namedByTraining { parts[it] }.name)
        assertEquals("Back & Arms", s.copy(name = "  ").namedByTraining { parts[it] }.name)
        assertEquals("Pull day", s.copy(name = "Pull day").namedByTraining { parts[it] }.name)
        assertEquals("Evening Workout", s.copy(templateId = 7).namedByTraining { parts[it] }.name)
        // Unticked sets don't count, and nothing ticked keeps the name.
        val untouched = session("Morning Workout", 1L to List(3) { SessionSet(key = Keys.next(), weightKg = 50.0, reps = 8) })
        assertEquals("Morning Workout", untouched.namedByTraining { parts[it] }.name)
    }

    // ---- Custom exercises fill themselves in ----

    @Test fun equipmentComesFromObviousWordsAndBodyPartFromTheLibrary() {
        assertEquals(ExerciseGuess(BodyPart.CHEST, Equipment.CABLE), guessExercise("Cable Fly", library))
        assertEquals(BodyPart.SHOULDERS, guessExercise("Reverse Cable Fly", library).bodyPart)
        assertEquals(BodyPart.BACK, guessExercise("Meadows Row", library).bodyPart)
        assertEquals(ExerciseGuess(BodyPart.ARMS, Equipment.DUMBBELL), guessExercise("Dumbbell Hammer Curls", library))
        assertEquals(Equipment.MACHINE, guessExercise("Smith Machine Squat", library).equipment)
        assertEquals(BodyPart.LEGS, guessExercise("Smith Machine Squat", library).bodyPart)
        assertEquals(ExerciseGuess(BodyPart.LEGS, Equipment.BAND), guessExercise("Banded Glute Kickback", library))
        assertEquals(Equipment.BARBELL, guessExercise("Trap bar carry", library).equipment)
    }

    @Test fun nothingToGoOnLeavesTheDefaults() {
        assertEquals(ExerciseGuess(null, null), guessExercise("Zorblax", library))
        assertEquals(ExerciseGuess(null, null), guessExercise("  ", library))
    }

    @Test fun aCorrectionIsRememberedForNextTime() {
        // "curl" makes it look like arms, and nothing names the category.
        val first = guessExercise("Jefferson Curl", library)
        assertEquals(ExerciseGuess(BodyPart.ARMS, null), first)
        val hints = ExerciseHints().learnFromCorrection("Jefferson Curl", BodyPart.ARMS, BodyPart.BACK, Equipment.BARBELL, Equipment.KETTLEBELL, library)
        // "jefferson" is a word the library doesn't know, so it carries both picks; "curl" learns nothing.
        assertEquals(mapOf("jefferson" to BodyPart.BACK), hints.bodyParts)
        assertEquals(mapOf("jefferson" to Equipment.KETTLEBELL), hints.equipment)
        assertEquals(ExerciseGuess(BodyPart.BACK, Equipment.KETTLEBELL), guessExercise("Jefferson Curls", library, hints))
        assertEquals(BodyPart.ARMS, guessExercise("Hammer Curl", library, hints).bodyPart)
    }

    @Test fun correctingAFamiliarNameOnlyTeachesThatName() {
        val hints = ExerciseHints().learnFromCorrection("Cable Fly", BodyPart.CHEST, BodyPart.SHOULDERS, Equipment.CABLE, Equipment.CABLE, library)
        assertEquals(mapOf("=fly" to BodyPart.SHOULDERS), hints.bodyParts)
        assertEquals(BodyPart.SHOULDERS, guessExercise("Cable Fly", library, hints).bodyPart)
        assertEquals(BodyPart.CHEST, guessExercise("Machine Chest Fly", library, hints).bodyPart)
        assertTrue("equipment came from a word, so nothing to learn", hints.equipment.isEmpty())
    }

    @Test fun hintsSurviveTheSettingsJson() {
        val hints = ExerciseHints(mapOf("meadows" to BodyPart.BACK), mapOf("meadows" to Equipment.OTHER))
        assertEquals(hints, AppJson.decodeFromString<ExerciseHints>(AppJson.encodeToString(hints)))
    }

    // ---- Muscle balance watch ----

    private fun at(dayOfMonth: Int, hour: Int = 18) = ZonedDateTime.of(2026, 11, dayOfMonth, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun sets(workoutId: Long, exerciseId: Long, n: Int, w: Double = 60.0, reps: Int = 8) =
        List(n) { SetEntity(workoutId = workoutId, exerciseId = exerciseId, exerciseIndex = 0, setIndex = it, weightKg = w, reps = reps) }

    @Test fun aBodyPartSkippedWhileTrainingTheRestIsCalledOut() {
        val parts = mapOf(1L to BodyPart.CHEST, 2L to BodyPart.LEGS, 3L to BodyPart.BACK)
        val startedAt = mapOf(1L to at(1), 2L to at(3), 3L to at(5), 4L to at(8), 5L to at(10))
        val history = sets(1, 2, 4) + sets(2, 1, 4) + sets(3, 3, 4) + sets(4, 1, 4) + sets(5, 3, 4) +
            listOf(SetEntity(workoutId = 5, exerciseId = 2, exerciseIndex = 1, setIndex = 0, type = SetType.WARMUP, weightKg = 40.0, reps = 5))
        val skipped = skippedBodyPart(history, startedAt, parts, zone, now = at(12, 9))!!
        assertEquals(BodyPart.LEGS, skipped.part)
        assertEquals(11, skipped.days)
        assertEquals(at(1), skipped.lastTrained)
        val loads = muscleBalance(history, startedAt, parts, now = at(12, 9)).associate { it.part to it.sets }
        assertEquals(8, loads[BodyPart.CHEST])
        assertEquals(4, loads[BodyPart.LEGS])
        assertEquals(0, loads[BodyPart.CORE])
    }

    @Test fun aBreakFromTrainingIsntSkipping() {
        val parts = mapOf(1L to BodyPart.CHEST, 2L to BodyPart.LEGS)
        val startedAt = mapOf(1L to at(1), 2L to at(2))
        // Two weeks off: legs haven't been trained, but neither has anything else.
        assertNull(skippedBodyPart(sets(1, 2, 4) + sets(2, 1, 4), startedAt, parts, zone, now = at(16)))
        // Never-trained body parts aren't nagged about.
        assertNull(skippedBodyPart(sets(1, 1, 4) + sets(2, 1, 4), startedAt, parts, zone, now = at(16)))
    }

    @Test fun poolsDrawTheSkippedBodyPartFirst() {
        val pool = (1L..6L).map { SessionExercise(key = it, exerciseId = it) }
        val parts = (1L..5L).associateWith { BodyPart.CHEST } + (6L to BodyPart.LEGS)
        repeat(50) { seed ->
            val picked = drawFromPool(pool, 2, emptyMap(), parts, random = Random(seed), favour = BodyPart.LEGS)
            assertTrue(picked.any { it.exerciseId == 6L })
        }
        // Without legs in the pool, nothing changes.
        assertEquals(2, drawFromPool(pool.take(5), 2, emptyMap(), parts, random = Random(1), favour = BodyPart.LEGS).size)
    }

    // ---- When you lift best ----

    private fun strength(i: Int, ratio: Double, sleep: Int?, time: DayTime) =
        SessionStrength(i.toLong(), i * 3 * day, ratio, sleep, time)

    @Test fun sleepAndTimeOfDayLinesNeedEnoughSessionsAndAClearGap() {
        val list = (0 until 30).map { i ->
            val rested = i % 2 == 0
            strength(i, if (rested) 1.05 else 0.97, if (rested) 480 else 360, if (i % 3 == 0) DayTime.MORNING else DayTime.EVENING)
        }
        val lines = liftTimingLines(list)
        assertTrue(lines.first(), lines.first().startsWith("Your best sessions follow 7h+ sleep: about 8% stronger"))
        // Too few sessions, or too short a history, says nothing.
        assertTrue(liftTimingLines(list.take(10)).isEmpty())
        assertTrue(liftTimingLines(list.map { it.copy(startedAt = it.workoutId * day / 2) }).isEmpty())
        // No real difference says nothing either.
        assertTrue(liftTimingLines(list.map { it.copy(ratio = 1.0) }).isEmpty())
    }

    @Test fun timeOfDayLine() {
        val list = (0 until 30).map { i -> strength(i, if (i % 2 == 0) 1.06 else 0.98, null, if (i % 2 == 0) DayTime.EVENING else DayTime.MORNING) }
        assertEquals(listOf("You lift strongest in the evening: about 8% above your other sessions."), liftTimingLines(list))
    }

    @Test fun sessionStrengthGoesAgainstEachExercisesMedianWithTheNightBefore() {
        val start = ZonedDateTime.of(2026, 9, 1, 7, 0, 0, 0, zone)
        val workouts = (0 until 5).map { i ->
            val t = start.plusDays(i * 4L).plusHours(if (i == 4) 12 else 0).toInstant().toEpochMilli()
            WorkoutEntity(id = i + 1L, name = "W", startedAt = t, endedAt = t + 3_600_000)
        }
        val weights = listOf(100.0, 100.0, 100.0, 110.0, 90.0)
        val history = workouts.flatMapIndexed { i, w -> sets(w.id, 1, 3, weights[i], 5) } + sets(1, 2, 3) // exercise 2 once: ignored
        val sleep = mapOf(start.toLocalDate().toEpochDay() to 450)
        val s = sessionStrengths(workouts, history, mapOf(1L to TrackingType.WEIGHT_REPS, 2L to TrackingType.WEIGHT_REPS), sleep, zone, now = workouts.last().startedAt + day)
        assertEquals(5, s.size)
        assertEquals(1.0, s[0].ratio, 1e-9)
        assertEquals(1.1, s[3].ratio, 1e-9)
        assertEquals(450, s[0].sleepMinutes)
        assertNull(s[1].sleepMinutes)
        assertEquals(DayTime.MORNING, s[0].dayTime)
        assertEquals(DayTime.EVENING, s[4].dayTime)
    }

    @Test fun aLiftNamedAfterACardioOrTimedWordIsNotOne() {
        for (name in listOf("Walking Lunge", "Walking Lunges", "Farmer Walk", "Farmer's Walk", "Hang Clean", "Hang Power Snatch")) assertEquals(name, null, guessExercise(name, emptyList()).equipment)
        assertEquals(Equipment.BARBELL, guessExercise("Hang Clean (Barbell)", emptyList()).equipment)
        assertEquals(Equipment.CARDIO, guessExercise("Walking", emptyList()).equipment)
        assertEquals(Equipment.DURATION, guessExercise("Dead Hang", emptyList()).equipment)
    }
}
