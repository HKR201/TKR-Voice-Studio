package com.tkr.voicestudio.core.engine.stt

import java.util.Locale
import kotlin.math.max

data class SttCue(
    val startSec: Double,
    val endSec: Double,
    val text: String
)

/**
 * Zero-dependency SRT parser, serializer & flexible timestamp converter.
 */
object SrtParserEngine {

    private val TIME_ARROW_REGEX = Regex(
        """(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}|\d{1,2}:\d{2}[,.]\d{1,3})\s*-->\s*(\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}|\d{1,2}:\d{2}[,.]\d{1,3})"""
    )

    fun parseSrt(raw: String): List<SttCue> {
        val normalized = raw
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val blocks = normalized.split(Regex("""\n\s*\n"""))
        val result = mutableListOf<SttCue>()

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue

            val timeLineIndex = lines.indexOfFirst { TIME_ARROW_REGEX.containsMatchIn(it) }
            if (timeLineIndex < 0) continue

            val match = TIME_ARROW_REGEX.find(lines[timeLineIndex]) ?: continue
            val start = parseFlexibleTimestamp(match.groupValues[1]) ?: continue
            val end = parseFlexibleTimestamp(match.groupValues[2]) ?: (start + 1.5)
            val text = lines.drop(timeLineIndex + 1).joinToString("\n").trim()
            if (text.isNotEmpty()) {
                result.add(SttCue(startSec = start, endSec = max(start + 0.1, end), text = text))
            }
        }

        return result.sortedBy { it.startSec }
    }

    fun toSrtString(cues: List<SttCue>): String {
        val sorted = cues.filter { it.text.isNotBlank() }.sortedBy { it.startSec }
        val sb = StringBuilder()
        sorted.forEachIndexed { idx, cue ->
            val start = max(0.0, cue.startSec)
            val end = max(start + 0.1, cue.endSec)
            sb.append(idx + 1).append('\n')
            sb.append(formatSrtTimestamp(start))
                .append(" --> ")
                .append(formatSrtTimestamp(end))
                .append('\n')
            sb.append(cue.text.trim()).append("\n\n")
        }
        return sb.toString().trimEnd() + "\n"
    }

    fun formatSrtTimestamp(sec: Double): String {
        val totalMs = max(0L, (sec * 1000.0).toLong())
        val hours = totalMs / 3_600_000L
        val minutes = (totalMs % 3_600_000L) / 60_000L
        val seconds = (totalMs % 60_000L) / 1000L
        val millis = totalMs % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun formatCompactTimestamp(sec: Double): String {
        val totalMs = max(0L, (sec * 1000.0).toLong())
        val minutes = totalMs / 60_000L
        val seconds = (totalMs % 60_000L) / 1000L
        val tenths = (totalMs % 1000L) / 100L
        return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
    }

    fun parseFlexibleTimestamp(raw: Any?): Double? {
        if (raw is Number) return raw.toDouble()
        val str = raw?.toString()?.trim()?.removeSuffix("s") ?: return null
        if (str.isEmpty()) return null

        str.toDoubleOrNull()?.let { return it }

        val parts = str.replace(',', '.').split(':')
        return when (parts.size) {
            2 -> {
                val m = parts[0].toDoubleOrNull() ?: return null
                val s = parts[1].toDoubleOrNull() ?: return null
                m * 60.0 + s
            }
            3 -> {
                val h = parts[0].toDoubleOrNull() ?: return null
                val m = parts[1].toDoubleOrNull() ?: return null
                val s = parts[2].toDoubleOrNull() ?: return null
                h * 3600.0 + m * 60.0 + s
            }
            else -> null
        }
    }
}
