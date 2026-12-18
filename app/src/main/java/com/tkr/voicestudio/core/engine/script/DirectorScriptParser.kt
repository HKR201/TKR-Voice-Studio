package com.tkr.voicestudio.core.engine.script

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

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

data class ScriptBlockMeta(
    val actNo: Int? = null,
    val actTitle: String = "",
    val estDurationSec: Int = 0,
    val partIndex: Int = 1,
    val partTotal: Int = 1
)

data class ParsedScriptBlock(
    val orderIndex: Int,
    val anchorKey: String,
    val displayText: String,
    val isHeading: Boolean,
    val cues: List<DirectorCueToken>,
    val cuesJson: String,
    val meta: ScriptBlockMeta = ScriptBlockMeta()
)

/**
 * Zero-dependency Teleprompter Script Parser supporting BOTH:
 * 1. Act-based JSON Scripts (auto-detected even if wrapped in ```json ... ``` fences)
 * 2. Classic Markdown (.md) Scripts with [Pause], [Breath], **Emphasis** cues
 *
 * Stores Act metadata + inline cues inside parsedCuesJson with 100% backward compatibility
 * (no Room DB migration required).
 */
object DirectorScriptParser {

    private const val AUTO_GROUP_LINES_PER_CARD = 3
    private val HEADING_REGEX = Regex("""^\s{0,3}(#{1,6})\s+(.+)$""")
    private val ACT_ANCHOR_REGEX = Regex("""^act(\d+)(?:_(\d+))?$""", RegexOption.IGNORE_CASE)
    private val PARA_ANCHOR_REGEX = Regex("""^para_0*(\d+)$""", RegexOption.IGNORE_CASE)
    private val TOKEN_REGEX = Regex(
        """(\[(?i:pause(?:\s+[^\]]+)?)\])|(\[(?i:breath(?:\s+[^\]]+)?)\])|(\*\*(.+?)\*\*)|(\[(?i:emphasis)\s*:\s*([^\]]+)\])"""
    )

    fun parseMarkdown(rawInput: String): List<ParsedScriptBlock> {
        val normalized = rawInput
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()

        if (normalized.isEmpty()) return emptyList()

        // Strip optional ```json ... ``` or ``` ... ``` fence before checking for JSON
        val unfenced = normalized
            .replace(Regex("""^```[a-zA-Z]*\s*\n?"""), "")
            .replace(Regex("""\n?\s*```$"""), "")
            .trim()

        if (unfenced.startsWith("{") || unfenced.startsWith("[")) {
            val jsonBlocks = runCatching { parseActJson(unfenced) }.getOrNull()
            if (!jsonBlocks.isNullOrEmpty()) {
                return jsonBlocks
            }
        }

        return parseClassicMarkdown(unfenced)
    }

    private fun parseActJson(jsonText: String): List<ParsedScriptBlock> {
        val actsArray: JSONArray = when {
            jsonText.startsWith("[") -> JSONArray(jsonText)
            else -> {
                val root = JSONObject(jsonText)
                root.optJSONArray("acts")
                    ?: root.optJSONArray("scenes")
                    ?: root.optJSONArray("sections")
                    ?: return emptyList()
            }
        }

        val blocks = mutableListOf<ParsedScriptBlock>()
        var globalOrder = 0

        for (i in 0 until actsArray.length()) {
            val actObj = actsArray.optJSONObject(i) ?: continue
            val actNo = actObj.optInt("act_no", actObj.optInt("actNo", actObj.optInt("act", i + 1)))
            val actTitle = (actObj.optString("title").ifBlank { actObj.optString("name") }).trim()
            val estRaw = actObj.opt("est_duration_sec")
                ?: actObj.opt("estDurationSec")
                ?: actObj.opt("est_duration")
                ?: actObj.opt("duration_sec")
                ?: actObj.opt("duration")
            val estSec = parseDurationToSeconds(estRaw)

            val paragraphs = extractParagraphsFromAct(actObj)
            if (paragraphs.isEmpty()) continue

            val partTotal = paragraphs.size
            paragraphs.forEachIndexed { pIdx, rawPara ->
                val partIndex = pIdx + 1
                val anchorKey = "act${actNo}_${partIndex}"
                val (displayText, cues) = parseInlineCues(rawPara)
                val meta = ScriptBlockMeta(
                    actNo = actNo,
                    actTitle = actTitle,
                    estDurationSec = estSec,
                    partIndex = partIndex,
                    partTotal = partTotal
                )
                blocks.add(
                    ParsedScriptBlock(
                        orderIndex = globalOrder++,
                        anchorKey = anchorKey,
                        displayText = displayText,
                        isHeading = false,
                        cues = cues,
                        cuesJson = serializeEnvelope(meta, cues),
                        meta = meta
                    )
                )
            }
        }

        return blocks
    }

    private fun extractParagraphsFromAct(actObj: JSONObject): List<String> {
        // 1. Preferred: explicit "paragraphs" array (each item = 1 Teleprompter card)
        val paraArr = actObj.optJSONArray("paragraphs")
        if (paraArr != null && paraArr.length() > 0) {
            return buildList {
                for (i in 0 until paraArr.length()) {
                    val p = paraArr.optString(i).trim()
                    if (p.isNotEmpty()) add(p)
                }
            }
        }

        // 2. Fallback: "lines" array -> auto-group into 3-line readable paragraphs
        val linesArr = actObj.optJSONArray("lines")
        if (linesArr != null && linesArr.length() > 0) {
            val cleanLines = buildList {
                for (i in 0 until linesArr.length()) {
                    val item = linesArr.opt(i)
                    val line = when (item) {
                        is JSONObject -> (item.optString("text").ifBlank { item.optString("line") }).trim()
                        else -> item?.toString()?.trim().orEmpty()
                    }
                    if (line.isNotEmpty()) add(line)
                }
            }
            if (cleanLines.isEmpty()) return emptyList()
            return cleanLines.chunked(AUTO_GROUP_LINES_PER_CARD).map { chunk ->
                chunk.joinToString("\n")
            }
        }

        // 3. Fallback: single "text" / "script" string split by blank lines
        val rawText = (actObj.optString("text").ifBlank { actObj.optString("script") }).trim()
        if (rawText.isNotEmpty()) {
            return rawText
                .split(Regex("""\n\s*\n"""))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }

        return emptyList()
    }

    private fun parseClassicMarkdown(normalized: String): List<ParsedScriptBlock> {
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

    private fun parseDurationToSeconds(raw: Any?): Int {
        if (raw == null || raw == JSONObject.NULL) return 0
        if (raw is Number) return max(0, raw.toDouble().roundToInt())
        val text = raw.toString().trim().lowercase(Locale.US)
        if (text.isEmpty()) return 0

        // Plain numeric string or "18s" / "~18s"
        val cleaned = text.removePrefix("~").trim()
        cleaned.removeSuffix("sec").removeSuffix("s").trim().toDoubleOrNull()?.let {
            return max(0, it.roundToInt())
        }

        // "MM:SS"
        if (cleaned.contains(":")) {
            val parts = cleaned.split(":")
            if (parts.size == 2) {
                val m = parts[0].toIntOrNull() ?: 0
                val s = parts[1].toDoubleOrNull()?.roundToInt() ?: 0
                return max(0, m * 60 + s)
            }
        }

        // "1m 20s"
        val minMatch = Regex("""(\d+)\s*m""").find(cleaned)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val secMatch = Regex("""(\d+)\s*s""").find(cleaned)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return max(0, minMatch * 60 + secMatch)
    }

    private fun serializeEnvelope(meta: ScriptBlockMeta, cues: List<DirectorCueToken>): String {
        val obj = JSONObject()
        if (meta.actNo != null) obj.put("actNo", meta.actNo)
        if (meta.actTitle.isNotEmpty()) obj.put("actTitle", meta.actTitle)
        if (meta.estDurationSec > 0) obj.put("estSec", meta.estDurationSec)
        obj.put("partIndex", meta.partIndex)
        obj.put("partTotal", meta.partTotal)
        obj.put("cues", cuesToJsonArray(cues))
        return obj.toString()
    }

    private fun cuesToJsonArray(cues: List<DirectorCueToken>): JSONArray {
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
        return arr
    }

    fun serializeCues(cues: List<DirectorCueToken>): String = cuesToJsonArray(cues).toString()

    fun deserializeMeta(json: String): ScriptBlockMeta {
        val trimmed = json.trim()
        if (!trimmed.startsWith("{")) return ScriptBlockMeta()
        return runCatching {
            val obj = JSONObject(trimmed)
            ScriptBlockMeta(
                actNo = if (obj.has("actNo")) obj.optInt("actNo") else null,
                actTitle = obj.optString("actTitle", ""),
                estDurationSec = obj.optInt("estSec", 0),
                partIndex = obj.optInt("partIndex", 1),
                partTotal = obj.optInt("partTotal", 1)
            )
        }.getOrDefault(ScriptBlockMeta())
    }

    fun deserializeCues(json: String): List<DirectorCueToken> {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val arr = if (trimmed.startsWith("{")) {
                JSONObject(trimmed).optJSONArray("cues") ?: return emptyList()
            } else {
                JSONArray(trimmed)
            }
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

    fun extractActNumber(anchorKey: String?): Int? {
        if (anchorKey.isNullOrBlank()) return null
        val match = ACT_ANCHOR_REGEX.matchEntire(anchorKey.trim()) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    /**
     * Formats anchor keys cleanly:
     * - "act1_2" -> "ACT 1.2"
     * - "act2_1" -> "ACT 2.1"
     * - "para_004" -> "PARA 4"
     */
    fun formatAnchorBadge(anchorKey: String?): String {
        if (anchorKey.isNullOrBlank()) return ""
        val trimmed = anchorKey.trim()
        ACT_ANCHOR_REGEX.matchEntire(trimmed)?.let { m ->
            val act = m.groupValues[1]
            val part = m.groupValues[2]
            return if (part.isNotEmpty()) "ACT $act.$part" else "ACT $act"
        }
        PARA_ANCHOR_REGEX.matchEntire(trimmed)?.let { m ->
            return "PARA ${m.groupValues[1]}"
        }
        return trimmed.uppercase(Locale.US)
    }

    fun formatDurationShort(sec: Int): String {
        val safe = max(0, sec)
        return if (safe >= 60) {
            val m = safe / 60
            val s = safe % 60
            if (s == 0) "${m}m" else "${m}m ${s}s"
        } else {
            "${safe}s"
        }
    }
}
