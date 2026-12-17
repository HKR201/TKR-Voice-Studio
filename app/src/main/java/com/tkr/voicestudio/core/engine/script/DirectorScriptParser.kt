package com.tkr.voicestudio.core.engine.script

import org.json.JSONArray
import org.json.JSONObject

enum class DirectorCueType {
    PAUSE,
    BREATH,
    EMPHASIS,
    HEADING
}

data class DirectorCueToken(
    val type: DirectorCueType,
    val label: String,
    val startIndex: Int,
    val endIndex: Int
)

data class ParsedScriptBlock(
    val orderIndex: Int,
    val anchorKey: String,
    val displayText: String,
    val isHeading: Boolean,
    val cues: List<DirectorCueToken>,
    val cuesJson: String
)

/**
 * Zero-dependency Markdown Director-Cue Teleprompter parser.
 * Parses:
 * - Headings (# / ## / ###)
 * - [Pause], [Pause 1s], [Pause 2s] -> Amber Pause Cue
 * - [Breath], [Breath In] -> Cyan Breath Cue
 * - **Bold Emphasis** or [Emphasis: ...] -> Strong Emphasis Span
 * Produces stable paragraph Anchor IDs (para_001, para_002, ...) for Two-Way Take Sync & Retake.
 */
object DirectorScriptParser {

    private val HEADING_REGEX = Regex("""^\s{0,3}(#{1,6})\s+(.+)$""")
    private val TOKEN_REGEX = Regex(
        """(\[(?i:pause(?:\s+[^\]]+)?)\])|(\[(?i:breath(?:\s+[^\]]+)?)\])|(\*\*(.+?)\*\*)|(\[(?i:emphasis)\s*:\s*([^\]]+)\])"""
    )

    fun parseMarkdown(rawMarkdown: String): List<ParsedScriptBlock> {
        val normalized = rawMarkdown
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()

        if (normalized.isEmpty()) return emptyList()

        // Split into logical blocks by blank lines, while also separating standalone headings
        val rawParagraphs = mutableListOf<String>()
        val currentParagraph = StringBuilder()

        for (line in normalized.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                if (currentParagraph.isNotEmpty()) {
                    rawParagraphs.add(currentParagraph.toString().trim())
                    currentParagraph.clear()
                }
            } else if (HEADING_REGEX.matches(trimmed)) {
                if (currentParagraph.isNotEmpty()) {
                    rawParagraphs.add(currentParagraph.toString().trim())
                    currentParagraph.clear()
                }
                rawParagraphs.add(trimmed)
            } else {
                if (currentParagraph.isNotEmpty()) currentParagraph.append("\n")
                currentParagraph.append(trimmed)
            }
        }
        if (currentParagraph.isNotEmpty()) {
            rawParagraphs.add(currentParagraph.toString().trim())
        }

        return rawParagraphs.mapIndexed { index, rawBlock ->
            val anchorKey = "para_${(index + 1).toString().padStart(3, '0')}"
            val headingMatch = HEADING_REGEX.matchEntire(rawBlock)
            if (headingMatch != null) {
                val headingText = headingMatch.groupValues[2].trim()
                val cue = DirectorCueToken(
                    type = DirectorCueType.HEADING,
                    label = headingText,
                    startIndex = 0,
                    endIndex = headingText.length
                )
                ParsedScriptBlock(
                    orderIndex = index,
                    anchorKey = anchorKey,
                    displayText = headingText,
                    isHeading = true,
                    cues = listOf(cue),
                    cuesJson = serializeCues(listOf(cue))
                )
            } else {
                val (displayText, cues) = parseInlineCues(rawBlock)
                ParsedScriptBlock(
                    orderIndex = index,
                    anchorKey = anchorKey,
                    displayText = displayText,
                    isHeading = false,
                    cues = cues,
                    cuesJson = serializeCues(cues)
                )
            }
        }
    }

    private fun parseInlineCues(rawText: String): Pair<String, List<DirectorCueToken>> {
        val outText = StringBuilder()
        val cues = mutableListOf<DirectorCueToken>()
        var cursor = 0

        for (match in TOKEN_REGEX.findAll(rawText)) {
            if (match.range.first > cursor) {
                outText.append(rawText.substring(cursor, match.range.first))
            }

            val startPos = outText.length
            val pauseGroup = match.groups[1]?.value
            val breathGroup = match.groups[2]?.value
            val boldInner = match.groups[4]?.value
            val emphasisTagInner = match.groups[6]?.value

            when {
                pauseGroup != null -> {
                    val label = pauseGroup.trim()
                    outText.append(label)
                    cues.add(DirectorCueToken(DirectorCueType.PAUSE, label, startPos, outText.length))
                }
                breathGroup != null -> {
                    val label = breathGroup.trim()
                    outText.append(label)
                    cues.add(DirectorCueToken(DirectorCueType.BREATH, label, startPos, outText.length))
                }
                boldInner != null -> {
                    outText.append(boldInner)
                    cues.add(DirectorCueToken(DirectorCueType.EMPHASIS, boldInner, startPos, outText.length))
                }
                emphasisTagInner != null -> {
                    val clean = emphasisTagInner.trim()
                    outText.append(clean)
                    cues.add(DirectorCueToken(DirectorCueType.EMPHASIS, clean, startPos, outText.length))
                }
            }

            cursor = match.range.last + 1
        }

        if (cursor < rawText.length) {
            outText.append(rawText.substring(cursor))
        }

        return outText.toString() to cues
    }

    fun serializeCues(cues: List<DirectorCueToken>): String {
        val arr = JSONArray()
        for (cue in cues) {
            arr.put(
                JSONObject().apply {
                    put("type", cue.type.name)
                    put("label", cue.label)
                    put("start", cue.startIndex)
                    put("end", cue.endIndex)
                }
            )
        }
        return arr.toString()
    }

    fun deserializeCues(json: String): List<DirectorCueToken> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val type = runCatching {
                        DirectorCueType.valueOf(obj.optString("type"))
                    }.getOrNull() ?: continue
                    add(
                        DirectorCueToken(
                            type = type,
                            label = obj.optString("label"),
                            startIndex = obj.optInt("start", 0),
                            endIndex = obj.optInt("end", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
