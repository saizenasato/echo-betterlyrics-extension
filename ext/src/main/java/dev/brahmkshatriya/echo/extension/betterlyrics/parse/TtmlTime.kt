package dev.brahmkshatriya.echo.extension.betterlyrics.parse

/**
 * Parses the time expressions used by TTML documents into milliseconds.
 *
 * Supported forms: `12.5` (seconds), `12` (seconds), `0:12.5`, `00:00:12.500`,
 * `12.5s`, `12500ms` and `12.5f`/`00:00:12:15` frame based clocks.
 * Returns null when the value is empty or not valid, so callers can fall back safely.
 */
object TtmlTime {

    private val CLOCK = Regex("^(\\d+):(\\d{1,2})(?::(\\d{1,2}))?(?:[.,](\\d+))?$")
    private val FRAME_CLOCK = Regex("^(\\d+):(\\d{1,2}):(\\d{1,2}):(\\d{1,2})(?:\\.(\\d+))?$")
    private val DECIMAL = Regex("^\\d+(?:[.,]\\d+)?$")

    fun parseMs(raw: String?, frameRate: Double = 30.0): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null

        if (value.endsWith("ms", ignoreCase = true)) {
            val number = value.dropLast(2).trim().toDoubleOrNull() ?: return null
            return (number).toLong().coerceAtLeast(0)
        }
        if (value.endsWith("s", ignoreCase = true)) {
            val number = value.dropLast(1).trim().toDoubleOrNull() ?: return null
            return (number * 1000.0).toLong().coerceAtLeast(0)
        }

        FRAME_CLOCK.matchEntire(value)?.let { match ->
            val (hours, minutes, seconds, frames, fraction) = match.destructured
            val base = ((hours.toLong() * 60 + minutes.toLong()) * 60 + seconds.toLong()) * 1000
            val frameMs = (frames.toLong() * 1000.0 / frameRate).toLong()
            val fractionMs = fraction.toFractionMs()
            return base + (frameMs + fractionMs).coerceAtLeast(0)
        }

        CLOCK.matchEntire(value)?.let { match ->
            val (first, second, third, fraction) = match.destructured
            val base = if (third.isEmpty()) {
                // `m:s` or `m:s.fff`
                (first.toLong() * 60 + second.toLong()) * 1000
            } else {
                // `h:m:s` or `h:m:s.fff`
                ((first.toLong() * 60 + second.toLong()) * 60 + third.toLong()) * 1000
            }
            return (base + fraction.toFractionMs()).coerceAtLeast(0)
        }

        if (DECIMAL.matches(value)) {
            val seconds = value.replace(',', '.').toDoubleOrNull() ?: return null
            return (seconds * 1000.0).toLong().coerceAtLeast(0)
        }

        return null
    }

    private fun String.toFractionMs(): Long {
        if (isEmpty()) return 0
        val asNumber = ("0.$this").toDoubleOrNull() ?: return 0
        return (asNumber * 1000.0).toLong()
    }
}
