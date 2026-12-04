package me.ash.reader.domain.model.triage

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import me.ash.reader.infrastructure.ai.JevAnswer
import kotlin.math.roundToInt

/** Parsed result for one custom [UserCheck] returned in the triage call. */
data class ParsedCheckAnswer(
    val checkId: Long,
    val questionFingerprint: String,
    val applies: Double?,
    val value: Double,
    val choiceIndex: Int?,
)

/** Normalized result of one Jev or chat-fallback triage call (0..1 scores). */
data class ParsedTriage(
    val model: String,
    val engine: String,
    val worth: Double,
    val signal: Double?,
    val facts: Double?,
    val hype: Double?,
    val checks: List<ParsedCheckAnswer> = emptyList(),
)

/**
 * T7/T21 (SPEC-TRIAGE-v1) — parses Jev `/api/alpha/decisions` answers and
 * structured-JSON `/chat/completions` fallback payloads into normalized
 * `[0.0, 1.0]` scores (rounded to 3 decimal places).
 */
object TriageParser {

    /**
     * Parses Jev answers. Throws [IllegalArgumentException] when `worth` is
     * missing so the caller can automatically fall back to the chat model.
     */
    fun parseJev(
        model: String,
        answers: Map<String, JevAnswer>,
        checks: List<UserCheck> = emptyList(),
    ): ParsedTriage {
        val worth = (answers["worth"] as? JevAnswer.Noul)?.probability
            ?: throw IllegalArgumentException("Jev returned no worth probability")
        fun parseScore(key: String): Double? {
            val raw = (answers[key] as? JevAnswer.Score)?.score ?: return null
            return if (raw.isFinite()) clamp3(raw / 3.0) else null
        }
        return ParsedTriage(
            model = model,
            engine = ArticleTriage.ENGINE_JEV,
            worth = clamp3(worth),
            signal = parseScore("signal"),
            facts = parseScore("facts"),
            hype = parseScore("hype"),
            checks = parseChecksFromJev(checks, answers),
        )
    }

    /**
     * Parses structured-JSON chat fallback output. Tolerates markdown ```json
     * fences for OpenAI-compatible/Ollama endpoints that wrap JSON.
     */
    fun parseChatFallback(
        model: String,
        content: String,
        checks: List<UserCheck> = emptyList(),
    ): ParsedTriage {
        val cleaned = stripMarkdownFence(content)
        val obj =
            try {
                Json.parseToJsonElement(cleaned).jsonObject
            } catch (_: Exception) {
                throw IllegalArgumentException("$model returned invalid JSON")
            }
        val worthBool = (obj["worth"] as? JsonPrimitive)?.booleanOrNull
            ?: throw IllegalArgumentException("$model returned no boolean worth")
        fun parseScore(key: String): Double? {
            val v = (obj[key] as? JsonPrimitive)?.doubleOrNull ?: return null
            return if (v.isFinite()) clamp3(v / 3.0) else null
        }
        return ParsedTriage(
            model = model,
            engine = ArticleTriage.ENGINE_FALLBACK,
            worth = if (worthBool) 1.0 else 0.0,
            signal = parseScore("signal"),
            facts = parseScore("facts"),
            hype = parseScore("hype"),
            checks = parseChecksFromChat(checks, obj),
        )
    }

    internal fun parseChecksFromJev(
        checks: List<UserCheck>,
        answers: Map<String, JevAnswer>,
    ): List<ParsedCheckAnswer> =
        checks.mapIndexedNotNull { idx, check ->
            val key = TriagePrompts.checkKey(idx)
            val applies =
                if (check.kind == UserCheck.KIND_YESNO) null
                else (answers["${key}_applies"] as? JevAnswer.Noul)?.probability?.let(::clamp3)
            if (check.kind != UserCheck.KIND_YESNO && applies == null) return@mapIndexedNotNull null
            when (check.kind) {
                UserCheck.KIND_YESNO -> {
                    val p = (answers[key] as? JevAnswer.Noul)?.probability ?: return@mapIndexedNotNull null
                    ParsedCheckAnswer(
                        checkId = check.id,
                        questionFingerprint = check.fingerprint,
                        applies = null,
                        value = clamp3(p),
                        choiceIndex = null,
                    )
                }
                UserCheck.KIND_SCALE -> {
                    val s = (answers[key] as? JevAnswer.Score)?.score ?: return@mapIndexedNotNull null
                    val top = ((check.levels ?: 5).coerceIn(2, 10) - 1).toDouble()
                    ParsedCheckAnswer(
                        checkId = check.id,
                        questionFingerprint = check.fingerprint,
                        applies = applies,
                        value = clamp3(s / top),
                        choiceIndex = null,
                    )
                }
                UserCheck.KIND_CHOICE -> {
                    val c = answers[key] as? JevAnswer.Choice ?: return@mapIndexedNotNull null
                    val options = TriagePrompts.parseCheckOptions(check)
                    val choiceIdx = options.indices.firstOrNull { TriagePrompts.optionKey(it) == c.choice }
                        ?: return@mapIndexedNotNull null
                    val prob = c.probabilities[c.choice]?.let(::clamp3) ?: 1.0
                    ParsedCheckAnswer(
                        checkId = check.id,
                        questionFingerprint = check.fingerprint,
                        applies = applies,
                        value = prob,
                        choiceIndex = choiceIdx,
                    )
                }
                else -> null
            }
        }

    internal fun parseChecksFromChat(
        checks: List<UserCheck>,
        obj: JsonObject,
    ): List<ParsedCheckAnswer> =
        checks.mapIndexedNotNull { idx, check ->
            val key = TriagePrompts.checkKey(idx)
            val applies =
                if (check.kind == UserCheck.KIND_YESNO) null
                else {
                    val b = (obj["${key}_applies"] as? JsonPrimitive)?.booleanOrNull
                        ?: return@mapIndexedNotNull null
                    if (b) 1.0 else 0.0
                }
            when (check.kind) {
                UserCheck.KIND_YESNO -> {
                    val b = (obj[key] as? JsonPrimitive)?.booleanOrNull ?: return@mapIndexedNotNull null
                    ParsedCheckAnswer(
                        checkId = check.id,
                        questionFingerprint = check.fingerprint,
                        applies = null,
                        value = if (b) 1.0 else 0.0,
                        choiceIndex = null,
                    )
                }
                UserCheck.KIND_SCALE -> {
                    val s = (obj[key] as? JsonPrimitive)?.doubleOrNull ?: return@mapIndexedNotNull null
                    val top = ((check.levels ?: 5).coerceIn(2, 10) - 1).toDouble()
                    ParsedCheckAnswer(
                        checkId = check.id,
                        questionFingerprint = check.fingerprint,
                        applies = applies,
                        value = clamp3(s / top),
                        choiceIndex = null,
                    )
                }
                UserCheck.KIND_CHOICE -> {
                    val chosen = (obj[key] as? JsonPrimitive)?.contentOrNull ?: return@mapIndexedNotNull null
                    val options = TriagePrompts.parseCheckOptions(check)
                    val choiceIdx = options.indices.firstOrNull { TriagePrompts.optionKey(it) == chosen }
                        ?: return@mapIndexedNotNull null
                    ParsedCheckAnswer(
                        checkId = check.id,
                        questionFingerprint = check.fingerprint,
                        applies = applies,
                        value = 1.0,
                        choiceIndex = choiceIdx,
                    )
                }
                else -> null
            }
        }

    internal fun stripMarkdownFence(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val afterFirstLine = trimmed.substringAfter('\n', "")
        val endIdx = afterFirstLine.lastIndexOf("```")
        return if (endIdx >= 0) afterFirstLine.substring(0, endIdx).trim() else trimmed
    }

    internal fun clamp3(value: Double): Double =
        (value.coerceIn(0.0, 1.0) * 1000.0).roundToInt() / 1000.0
}
