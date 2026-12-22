package com.tkr.voicestudio.core.engine.stt

import org.json.JSONArray
import java.util.Locale
import kotlin.math.max

data class SttCue(
    val startSec: Double,
    val endSec: Double,
    val text: String
)

/**
 * Zero-dependency universal SRT / WebVTT / exact-timestamp parser & serializer.
 * Supports:
 * - Standard .srt (with or without blank lines between cues, with or without milliseconds)
 * - WebVTT (.vtt) & Unicode arrows (--> / -> / → / – / -)
 * - Single-line timestamped format: "[00:01.250 --> 00:04.500] Text" or "[00:01.25] Text"
 * - JSON array format: [{"start": 0.0, "end": 2.4, "text": "..."}]
 */
object SrtParserEngine {

    private const val TS_ATOM = """\d{1,2}:\d{2}(?::\d{2})?(?:[,.]\d{1,3})?"""

    private val RANGE_LINE_REGEX = Regex(
        """^\s*[\[\(]?\s*($TS_ATOM)\s*(?:-->|->|→|—|–|-)\s*($TS_ATOM)\s*[\]\)]?\s*(.*)$"""
    )

    private val SINGLE_TS_LINE_REGEX = Regex(
        """^\s*[\[\(]?\s*($TS_ATOM)\s*[\]\)]?\s*[:\-–—]?\s+(.+)$"""
    )

    private val PURE_INDEX_REGEX = Regex("""^\d+$""")

    fun parseSrt(raw: String): List<SttCue> {
        val normalized = raw
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        // Strip optional markdown code fences (```srt ... ```)
        val unfenced = normalized
            .replace(Regex("""^```[a-zA-Z]*\s*\n?"""), "")
            .replace(Regex("""\n?\s*```$"""), "")
            .trim()

        // 1. Try JSON array if pasted directly
        if (unfenced.startsWith("[")) {
            val jsonCues = runCatching { parseJsonArrayCues(unfenced) }.getOrNull()
            if (!jsonCues.isNullOrEmpty()) return jsonCues
        }

        // 2. Line-by-line state machine for SRT / WebVTT / inline-range timestamps
        val lines = unfenced.lines()
        val result = mutableListOf<SttCue>()

        var currentStart: Double? = null
        var currentEnd: Double? = null
        val textLines = mutableListOf<String>()

        fun flushCurrent(stripTrailingIndex: Boolean) {
            val s = currentStart ?: return
            val e = currentEnd ?: (s + 1.5)
            while (textLines.isNotEmpty() && textLines.last().isBlank()) {
                textLines.removeAt(textLines.lastIndex)
            }
            if (stripTrailingIndex && textLines.size >= 2 && PURE_INDEX_REGEX.matches(textLines.last())) {
                textLines.removeAt(textLines.lastIndex)
            }
            val joined = textLines
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            if (joined.isNotEmpty()) {
                result.add(SttCue(startSec = max(0.0, s), endSec = max(s + 0.05, e), text = joined))
            }
            currentStart = null
            currentEnd = null
            textLines.clear()
        }

        for (rawLine in lines) {
            val trimmed = rawLine.trim()

            // Skip WebVTT header before first cue
            if (currentStart == null && (trimmed.equals("WEBVTT", ignoreCase = true) || trimmed.startsWith("NOTE"))) {
                continue
            }

            val rangeMatch = RANGE_LINE_REGEX.matchEntire(trimmed)
            if (rangeMatch != null) {
                val start = parseFlexibleTimestamp(rangeMatch.groupValues[1])
                val end = parseFlexibleTimestamp(rangeMatch.groupValues[2])
                if (start != null) {
                    flushCurrent(stripTrailingIndex = true)
                    currentStart = start
                    currentEnd = if (end != null && end > start) end else start + 1.5
                    val inlineText = rangeMatch.groupValues[3].trim()
                    if (inlineText.isNotEmpty()) {
                        textLines.add(inlineText)
                    }
                    continue
                }
            }

            if (currentStart != null) {
                if (trimmed.isEmpty()) {
                    // Blank line separates cues cleanly; keep marker only if needed
                    if (textLines.isNotEmpty() && textLines.last().isNotEmpty()) {
                        textLines.add("")
                    }
                } else {
                    textLines.add(trimmed)
                }
            }
        }
        flushCurrent(stripTrailingIndex = false)

        if (result.isNotEmpty()) {
            return result.sortedBy { it.startSec }
        }

        // 3. Fallback: single-timestamp lines ("[00:01.20] Text")
        val singleStarts = mutableListOf<Pair<Double, String>>()
        for (rawLine in lines) {
            val m = SINGLE_TS_LINE_REGEX.matchEntire(rawLine.trim()) ?: continue
            val ts = parseFlexibleTimestamp(m.groupValues[1]) ?: continue
            val txt = m.groupValues[2].trim()
            if (txt.isNotEmpty()) {
                singleStarts.add(ts to txt)
            }
        }
        if (singleStarts.isNotEmpty()) {
            val sorted = singleStarts.sortedBy { it.first }
            return sorted.mapIndexed { idx, (start, txt) ->
                val nextStart = sorted.getOrNull(idx + 1)?.first
                val end = if (nextStart != null && nextStart > start + 0.1) nextStart else start + 2.5
                SttCue(startSec = max(0.0, start), endSec = end, text = txt)
            }
        }

        return emptyList()
    }

    private fun parseJsonArrayCues(jsonStr: String): List<SttCue> {
        val arr = JSONArray(jsonStr)
        val out = mutableListOf<SttCue>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val text = item.optString("text").trim()
            if (text.isEmpty()) continue
            val startVal = item.opt("start") ?: item.opt("start_sec")
            val endVal = item.opt("end") ?: item.opt("end_sec")
            val start = parseFlexibleTimestamp(startVal) ?: continue
            val end = parseFlexibleTimestamp(endVal)
            val safeEnd = if (end != null && end > start) end else start + 1.5
            out.add(SttCue(startSec = max(0.0, start), endSec = safeEnd, text = text))
        }
        return out.sortedBy { it.startSec }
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

    fun formatExactTimestamp(sec: Double): String {
        val totalMs = max(0L, (sec * 1000.0).toLong())
        val hours = totalMs / 3_600_000L
        val minutes = (totalMs % 3_600_000L) / 60_000L
        val seconds = (totalMs % 60_000L) / 1000L
        val millis = totalMs % 1000L
        return if (hours > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
        } else {
            String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
        }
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
