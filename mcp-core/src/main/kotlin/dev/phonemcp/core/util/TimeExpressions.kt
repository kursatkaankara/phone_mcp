package dev.phonemcp.core.util

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** Parsing and formatting of the time values exchanged with models. */
object TimeExpressions {
    private val RELATIVE = Regex(
        """^(\d+)\s*(s|secs?|seconds?|m|mins?|minutes?|h|hrs?|hours?|d|days?|w|weeks?)(\s+ago)?$""",
        RegexOption.IGNORE_CASE,
    )

    const val HELP = "Use ISO-8601 (2026-12-10T08:00 or 2026-12-10T08:00:00+03:00), a date (2026-12-10), " +
        "a relative duration (30m, 2h, 3d, 1w), 'today', 'yesterday', 'now' or epoch milliseconds."

    /**
     * Accepts ISO-8601 instants / offset / local date-times, plain dates (start of that day),
     * relative durations meaning "that long ago" (`30m`, `2h`, `3d`, `1w`), `now`, `today`,
     * `yesterday` and epoch seconds / milliseconds. Local values use [zone].
     */
    fun parse(input: String, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Instant {
        val text = input.trim()
        require(text.isNotEmpty()) { "Empty time value. $HELP" }

        if (text.all { it.isDigit() }) {
            val n = text.toLong()
            return if (text.length >= 12) Instant.ofEpochMilli(n) else Instant.ofEpochSecond(n)
        }

        RELATIVE.matchEntire(text)?.let { match ->
            val amount = match.groupValues[1].toLong()
            val unit = match.groupValues[2].lowercase()
            val duration = when {
                unit.startsWith("s") -> Duration.ofSeconds(amount)
                unit.startsWith("m") -> Duration.ofMinutes(amount)
                unit.startsWith("h") -> Duration.ofHours(amount)
                unit.startsWith("d") -> Duration.ofDays(amount)
                else -> Duration.ofDays(amount * 7)
            }
            return now.minus(duration)
        }

        val today = now.atZone(zone).toLocalDate()
        when (text.lowercase()) {
            "now", "şimdi" -> return now
            "today", "bugün" -> return today.atStartOfDay(zone).toInstant()
            "yesterday", "dün" -> return today.minusDays(1).atStartOfDay(zone).toInstant()
        }

        val normalized = text.replace(' ', 'T')
        tryParse { return OffsetDateTime.parse(normalized).toInstant() }
        tryParse { return ZonedDateTime.parse(normalized).toInstant() }
        tryParse { return Instant.parse(normalized) }
        tryParse { return LocalDateTime.parse(normalized).atZone(zone).toInstant() }
        tryParse { return LocalDate.parse(text).atStartOfDay(zone).toInstant() }

        throw IllegalArgumentException("Unrecognized time '$input'. $HELP")
    }

    /** Formats epoch millis as an ISO-8601 offset date-time in [zone], e.g. `2026-12-11T14:03:22+03:00`. */
    fun format(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone).truncatedTo(ChronoUnit.SECONDS)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private inline fun tryParse(block: () -> Unit) {
        try {
            block()
        } catch (_: DateTimeParseException) {
        }
    }
}
