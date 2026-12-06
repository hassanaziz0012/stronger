package app.stronger.data

/** The stages a sleep timeline shows, top row first; light includes unclassified sleep, as in the stage totals. */
enum class SleepStage(val code: Char, val label: String) {
    AWAKE('A', "Awake"), REM('R', "REM"), LIGHT('L', "Light"), DEEP('D', "Deep");

    companion object {
        fun of(code: Char) = entries.firstOrNull { it.code == code }
    }
}

/** One stretch of a night in a single stage, epoch millis. */
data class SleepSegment(val stage: SleepStage, val start: Long, val end: Long) {
    val minutes get() = ((end - start) / 60_000).toInt()
}

/**
 * A night's stages as stored in `health_days.sleep_stages`: comma-separated `<code><start>+<length>`,
 * with the start in epoch seconds and the length in seconds, e.g. `L1764975480+1320,D1764976800+2400`.
 * Codes: A awake, R REM, L light, D deep. Text keeps it readable in the cloud copy.
 */
object SleepTimeline {
    fun encode(segments: List<SleepSegment>): String? =
        segments.filter { it.end > it.start }.sortedBy { it.start }
            .joinToString(",") { "${it.stage.code}${it.start / 1000}+${(it.end - it.start) / 1000}" }
            .ifEmpty { null }

    /** Unreadable parts are skipped, so a malformed row shows what it can rather than failing. */
    fun decode(text: String?): List<SleepSegment> = text.orEmpty().split(',').mapNotNull { part ->
        val stage = part.firstOrNull()?.let(SleepStage::of) ?: return@mapNotNull null
        val (start, length) = part.drop(1).split('+').takeIf { it.size == 2 }?.map { it.toLongOrNull() ?: return@mapNotNull null }
            ?: return@mapNotNull null
        if (length <= 0) null else SleepSegment(stage, start * 1000, (start + length) * 1000)
    }

    /**
     * The main night of a day: the segments within [gapMillis] of the longest session (bedtime
     * [start] to wake [end]), so a nap that afternoon doesn't stretch the chart across the day.
     */
    fun mainNight(segments: List<SleepSegment>, start: Long?, end: Long?, gapMillis: Long = 3 * 3_600_000L): List<SleepSegment> {
        if (start == null || end == null) return segments
        return segments.filter { it.end > start - gapMillis && it.start < end + gapMillis }
    }
}
