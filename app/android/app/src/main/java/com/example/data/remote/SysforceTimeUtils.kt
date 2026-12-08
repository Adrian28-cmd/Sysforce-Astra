package com.example.data.remote

import java.text.SimpleDateFormat
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

object SysforceTimeUtils {
    private val utcZone: TimeZone = TimeZone.getTimeZone("UTC")
    private val compactUtcRegex = Regex("""^(\d{4})(\d{2})(\d{2})(\d{2})$""")

    /**
     * Parses compact UTC meteorological timestamp YYYYMMDDHH (e.g. "2026120617")
     * strictly in UTC (never local timezone). Returns epoch millis or null if invalid.
     */
    fun parseCompactUtcMillis(validAt: String?): Long? {
        val raw = validAt?.trim() ?: return null
        val match = compactUtcRegex.matchEntire(raw) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        val hour = match.groupValues[4].toIntOrNull() ?: return null
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23) return null

        val cal = GregorianCalendar(utcZone, Locale.US).apply {
            isLenient = false
            clear()
            set(year, month - 1, day, hour, 0, 0)
        }
        return runCatching { cal.timeInMillis }.getOrNull()
    }

    fun parseUtcAnyMillis(timestamp: String?): Long? =
        parseCompactUtcMillis(timestamp) ?: parseIso8601UtcMillis(timestamp)

    /**
     * Formats compact UTC YYYYMMDDHH (or ISO 8601 UTC fallback) as explicit UTC hour ("17:00 UTC").
     */
    fun formatCompactUtcShort(validAt: String?): String {
        val millis = parseUtcAnyMillis(validAt) ?: return validAt?.takeIf { it.isNotBlank() } ?: "—"
        val fmt = SimpleDateFormat("HH:mm 'UTC'", Locale.US).apply { timeZone = utcZone }
        return fmt.format(millis)
    }

    fun formatCompactUtcFull(validAt: String?): String {
        val millis = parseUtcAnyMillis(validAt) ?: return validAt?.takeIf { it.isNotBlank() } ?: "—"
        val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm 'UTC'", Locale.US).apply { timeZone = utcZone }
        return fmt.format(millis)
    }

    /**
     * Parses ISO 8601 UTC timestamp (e.g. "2026-12-06T20:15:30Z", "2026-12-06T20:15:30.123Z",
     * or "2026-12-06T20:15:30+00:00") strictly to UTC epoch millis.
     */
    fun parseIso8601UtcMillis(iso: String?): Long? {
        val raw = iso?.trim() ?: return null
        if (raw.isEmpty()) return null
        val normalized = raw
            .replace(Regex("""\.\d+(?=Z|[+-]\d{2}:?\d{2}$)"""), "")
            .let { if (it.endsWith("Z")) it.dropLast(1) + "+0000" else it }
            .replace(Regex("""([+-]\d{2}):(\d{2})$"""), "$1$2")

        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mmZ",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pattern in patterns) {
            val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                isLenient = false
                timeZone = utcZone
            }
            val parsed = runCatching { sdf.parse(normalized)?.time }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    fun isExpired(expiresAtIso: String?, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (expiresAtIso.isNullOrBlank()) return false
        val expMillis = parseIso8601UtcMillis(expiresAtIso) ?: return false
        return nowMillis >= expMillis
    }

    fun formatIsoUtc(iso: String?): String {
        val millis = parseIso8601UtcMillis(iso) ?: return iso?.takeIf { it.isNotBlank() } ?: "—"
        val fmt = SimpleDateFormat("dd/MM HH:mm 'UTC'", Locale.US).apply { timeZone = utcZone }
        return fmt.format(millis)
    }

    fun formatExpiryRemaining(expiresAtIso: String?, nowMillis: Long = System.currentTimeMillis()): String {
        val expMillis = parseIso8601UtcMillis(expiresAtIso) ?: return formatIsoUtc(expiresAtIso)
        val diffMs = expMillis - nowMillis
        if (diffMs <= 0L) return "Vencida (${formatIsoUtc(expiresAtIso)})"
        val totalMinutes = (diffMs / 60_000L).toInt()
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        val timeFormatted = formatIsoUtc(expiresAtIso)
        return if (hours > 0) {
            "Vence en ${hours} h ${mins} min · $timeFormatted"
        } else {
            "Vence en ${mins.coerceAtLeast(1)} min · $timeFormatted"
        }
    }
}
