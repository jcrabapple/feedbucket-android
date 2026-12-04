package me.ash.reader.domain.model.triage

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant

/** One recent liked/disliked item injected into Jev `state.taste_examples` (T18). */
data class TasteExample(
    val title: String,
    val source: String,
    val verdict: String, // "liked" | "disliked"
    val why: String? = null,
)

/** Normalized input passed to Jev or the structured-JSON chat fallback (T7). */
data class TriageInput(
    val title: String,
    val source: String,
    val publishedAtMs: Long,
    /** Plain-text excerpt, capped to [TriagePrompts.GATE_TEXT_CHARS]. */
    val excerpt: String,
    val interests: List<String>,
    val tasteExamples: List<TasteExample> = emptyList(),
    val checks: List<UserCheck> = emptyList(),
)

/** Built structured-JSON chat fallback request payload. */
data class TriageChatPrompt(
    val systemPrompt: String,
    val userMessage: String,
    val jsonSchema: JsonObject,
    val maxTokens: Int,
)

/**
 * T7/T21 (SPEC-TRIAGE-v1) — Hotaru-parity triage prompt & JSON schema builder
 * for both TypeSafe Jev (`/api/alpha/decisions`) and structured-JSON chat
 * fallback (`/chat/completions`).
 */
object TriagePrompts {

    const val GATE_TEXT_CHARS = 2_400
    const val MIN_GATE_TEXT_CHARS = 50

    private const val WORTH_INSTRUCTIONS =
        "Is the item in `title` and `excerpt` worth the attention of a reader whose interests are listed in `reader_interests`? `taste_examples` lists items the reader liked or disliked."
    private const val WORTH_TRUE =
        "Substance the reader would want to see: an article, essay, tutorial, review, analysis, news report or creative work about one of their interests"
    private const val WORTH_FALSE =
        "Filler: an empty or teaser post, a bare link, an ad or sponsor read, a meme or clip with nothing in it, clickbait, a rumor, or off topic for the reader"

    private const val HYPE_INSTRUCTIONS =
        "How much of the item in `title` and `excerpt` (the page text) is hype: largely baseless, overhyped, overrated, not driven by true value, exaggerated, heavy opinion or investment bias, or far more popular than its substance? Use `section_keywords.hype` and the reader's `taste_examples` as hints."
    val HYPE_CRITERIA = listOf("No hype", "Some promotional tone", "Mostly hype", "Pure hype")

    private const val FACTS_INSTRUCTIONS =
        "How checkable are the claims in `excerpt`, judged from what the text itself shows? A primary source (the maker's own announcement, release notes, a changelog, documentation, code, a paper) or specific, checkable details (versions, numbers, dates, named sources) score high. Claims with no source score low. Score the evidence the text shows, not whether you checked it yourself. Use `section_keywords.facts` as hints."
    val FACTS_CRITERIA =
        listOf(
            "No source for its claims",
            "Reported secondhand",
            "Primary source or specific, checkable details",
            "Primary source with code, numbers or a release",
        )

    private const val SIGNAL_INSTRUCTIONS =
        "How useful, valuable and specifically actionable is the item in `title` and `excerpt` for a reader whose interests are listed in `reader_interests`: something they can learn, use, do or decide because of it? Use `section_keywords.signal` as hints."
    val SIGNAL_CRITERIA =
        listOf("Not actionable", "Background only", "Useful soon", "Act on it now")

    private const val APPLIES_TRUE =
        "The item is about something the question asks about, so it has an answer"
    private const val APPLIES_FALSE =
        "The question doesn't fit the item: it's about something else, so any answer would be a guess"

    fun checkKey(index: Int): String = "check_${index + 1}"
    fun optionKey(index: Int): String = "o${index + 1}"

    /** Builds scale criteria labels from [check.lowLabel], [check.highLabel], and [check.levels]. */
    fun scaleLevels(check: UserCheck): List<String> {
        val levels = (check.levels ?: 5).coerceIn(2, 10)
        val low = check.lowLabel?.takeIf { it.isNotBlank() } ?: "Low"
        val high = check.highLabel?.takeIf { it.isNotBlank() } ?: "High"
        return when (levels) {
            2 -> listOf(low, high)
            3 -> listOf(low, "Neutral / mixed", high)
            5 -> listOf("Strongly $low", "Mostly $low", "Neutral / mixed", "Mostly $high", "Strongly $high")
            else ->
                List(levels) { i ->
                    when (i) {
                        0 -> low
                        levels - 1 -> high
                        else -> "Level ${i + 1} of $levels ($low to $high)"
                    }
                }
        }
    }

    /** Parses a choice check's JSON array of options cleanly. */
    fun parseCheckOptions(check: UserCheck): List<String> {
        val raw = check.optionsJson?.takeIf { it.isNotBlank() } ?: return emptyList()
        return try {
            Json.parseToJsonElement(raw).jsonArray.mapNotNull {
                it.jsonPrimitive.content.trim().takeIf { s -> s.isNotEmpty() }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Builds Jev's `state` object for one triage call. */
    fun buildJevState(input: TriageInput): JsonObject =
        buildJsonObject {
            put("title", input.title)
            put("source", input.source)
            put("published_at", Instant.ofEpochMilli(input.publishedAtMs).toString())
            put("excerpt", input.excerpt.take(GATE_TEXT_CHARS))
            put(
                "reader_interests",
                buildJsonArray { input.interests.forEach { add(it) } },
            )
            put(
                "section_keywords",
                buildJsonObject {
                    put("hype", JsonArray(emptyList()))
                    put("facts", JsonArray(emptyList()))
                    put("signal", JsonArray(emptyList()))
                },
            )
            put(
                "taste_examples",
                buildJsonArray {
                    input.tasteExamples.forEach { ex ->
                        addJsonObject {
                            put("title", ex.title)
                            put("source", ex.source)
                            put("verdict", ex.verdict)
                            if (!ex.why.isNullOrBlank()) put("why", ex.why)
                        }
                    }
                },
            )
        }

    /** Builds Jev's `questions` map: `worth`, `hype`, `facts`, `signal`, plus enabled user checks. */
    fun buildJevQuestions(checks: List<UserCheck> = emptyList()): JsonObject =
        buildJsonObject {
            put(
                "worth",
                buildJsonObject {
                    put("type", "noul")
                    put("instructions", WORTH_INSTRUCTIONS)
                    put(
                        "criteria",
                        buildJsonObject {
                            put("true", WORTH_TRUE)
                            put("false", WORTH_FALSE)
                        },
                    )
                },
            )
            put("hype", scoreQuestion(HYPE_INSTRUCTIONS, HYPE_CRITERIA))
            put("facts", scoreQuestion(FACTS_INSTRUCTIONS, FACTS_CRITERIA))
            put("signal", scoreQuestion(SIGNAL_INSTRUCTIONS, SIGNAL_CRITERIA))

            checks.forEachIndexed { idx, check ->
                val key = checkKey(idx)
                if (check.kind != UserCheck.KIND_YESNO) {
                    put(
                        "${key}_applies",
                        buildJsonObject {
                            put("type", "noul")
                            put(
                                "instructions",
                                "Does this question make sense for the item in `title` and `excerpt`: \"${check.question}\"?",
                            )
                            put(
                                "criteria",
                                buildJsonObject {
                                    put("true", APPLIES_TRUE)
                                    put("false", APPLIES_FALSE)
                                },
                            )
                        },
                    )
                }
                val ask = "For the item in `title` and `excerpt`: ${check.question}"
                when (check.kind) {
                    UserCheck.KIND_YESNO ->
                        put(
                            key,
                            buildJsonObject {
                                put("type", "noul")
                                put("instructions", ask)
                                put(
                                    "criteria",
                                    buildJsonObject {
                                        put("true", check.highLabel?.ifBlank { null } ?: "Yes")
                                        put("false", check.lowLabel?.ifBlank { null } ?: "No")
                                    },
                                )
                            },
                        )
                    UserCheck.KIND_SCALE ->
                        put(key, scoreQuestion(ask, scaleLevels(check)))
                    UserCheck.KIND_CHOICE -> {
                        val options = parseCheckOptions(check)
                        put(
                            key,
                            buildJsonObject {
                                put("type", "choice")
                                put("instructions", ask)
                                put(
                                    "criteria",
                                    buildJsonObject {
                                        options.forEachIndexed { optIdx, label ->
                                            put(optionKey(optIdx), label)
                                        }
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }

    private fun scoreQuestion(instructions: String, criteria: List<String>): JsonObject =
        buildJsonObject {
            put("type", "score")
            put("instructions", instructions)
            put("criteria", buildJsonArray { criteria.forEach { add(it) } })
        }

    private fun stripJevHints(text: String): String =
        text.replace(Regex(" Use `section_keywords.*$"), "").replace("`", "")

    /** Builds the matching structured-JSON chat fallback prompt + JSON schema. */
    fun buildChatFallbackPrompt(input: TriageInput): TriageChatPrompt {
        val interests =
            if (input.interests.isNotEmpty()) input.interests.joinToString(", ") else "not stated"
        val lines = mutableListOf<String>()
        lines += "You judge one news item for a reader whose interests are: $interests. Return JSON only."
        lines += "- worth (boolean): ${stripJevHints(WORTH_INSTRUCTIONS)} true = $WORTH_TRUE. false = $WORTH_FALSE."
        lines += "- hype (integer 0..3): ${stripJevHints(HYPE_INSTRUCTIONS)} Levels: ${formatLevels(HYPE_CRITERIA)}."
        lines += "- facts (integer 0..3): ${stripJevHints(FACTS_INSTRUCTIONS)} Levels: ${formatLevels(FACTS_CRITERIA)}."
        lines += "- signal (integer 0..3): ${stripJevHints(SIGNAL_INSTRUCTIONS)} Levels: ${formatLevels(SIGNAL_CRITERIA)}."
        if (input.tasteExamples.isNotEmpty()) {
            lines += "Items the reader liked or disliked, as hints:"
            input.tasteExamples.forEach { ex ->
                val suffix = ex.why?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
                lines += "- ${ex.verdict}: \"${ex.title}\" (${ex.source})$suffix"
            }
        }
        val checkPropKeys = mutableListOf<String>()
        if (input.checks.isNotEmpty()) {
            lines += "The reader's own checks:"
            input.checks.forEachIndexed { idx, check ->
                val key = checkKey(idx)
                if (check.kind != UserCheck.KIND_YESNO) {
                    checkPropKeys += "${key}_applies"
                    lines += "- ${key}_applies (boolean): Does this question make sense for the item: \"${check.question}\"?"
                }
                checkPropKeys += key
                when (check.kind) {
                    UserCheck.KIND_YESNO ->
                        lines +=
                            "- $key (boolean): ${check.question} true = ${check.highLabel ?: "Yes"}, false = ${check.lowLabel ?: "No"}."
                    UserCheck.KIND_SCALE ->
                        lines +=
                            "- $key (integer level): ${check.question} Levels: ${formatLevels(scaleLevels(check))}."
                    UserCheck.KIND_CHOICE -> {
                        val opts =
                            parseCheckOptions(check)
                                .mapIndexed { i, label -> "${optionKey(i)} = $label" }
                                .joinToString("; ")
                        lines += "- $key (one option key): ${check.question} Options: $opts."
                    }
                }
            }
        }

        val scoreProp =
            buildJsonObject {
                put("type", "integer")
                put("minimum", 0)
                put("maximum", 3)
            }
        val requiredKeys = listOf("worth", "hype", "facts", "signal") + checkPropKeys
        val schema =
            buildJsonObject {
                put("name", "item_triage")
                put("strict", true)
                put(
                    "schema",
                    buildJsonObject {
                        put("type", "object")
                        put("additionalProperties", false)
                        put("required", buildJsonArray { requiredKeys.forEach { add(it) } })
                        put(
                            "properties",
                            buildJsonObject {
                                put("worth", buildJsonObject { put("type", "boolean") })
                                put("hype", scoreProp)
                                put("facts", scoreProp)
                                put("signal", scoreProp)
                                input.checks.forEachIndexed { idx, check ->
                                    val key = checkKey(idx)
                                    if (check.kind != UserCheck.KIND_YESNO) {
                                        put("${key}_applies", buildJsonObject { put("type", "boolean") })
                                    }
                                    when (check.kind) {
                                        UserCheck.KIND_YESNO ->
                                            put(key, buildJsonObject { put("type", "boolean") })
                                        UserCheck.KIND_SCALE ->
                                            put(
                                                key,
                                                buildJsonObject {
                                                    put("type", "integer")
                                                    put("minimum", 0)
                                                    put("maximum", (check.levels ?: 5).coerceIn(2, 10) - 1)
                                                },
                                            )
                                        UserCheck.KIND_CHOICE -> {
                                            val options = parseCheckOptions(check)
                                            put(
                                                key,
                                                buildJsonObject {
                                                    put("type", "string")
                                                    put(
                                                        "enum",
                                                        buildJsonArray {
                                                            options.indices.forEach { add(optionKey(it)) }
                                                        },
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            },
                        )
                    },
                )
            }

        val excerpt = input.excerpt.take(GATE_TEXT_CHARS).ifBlank { "(no content)" }
        val userMessage = "Source: ${input.source}\nTitle: ${input.title}\n\n$excerpt"
        return TriageChatPrompt(
            systemPrompt = lines.joinToString("\n"),
            userMessage = userMessage,
            jsonSchema = schema,
            maxTokens = 200 + 40 * input.checks.size,
        )
    }

    private fun formatLevels(criteria: List<String>): String =
        criteria.mapIndexed { i, c -> "$i = $c" }.joinToString("; ")
}
