package me.ash.reader.infrastructure.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.ash.reader.infrastructure.aisummary.AiSummaryService
import me.ash.reader.infrastructure.di.IODispatcher
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Typed parsed answer from OpenRouter's Decisions API (`POST /api/alpha/decisions`)
 * for TypeSafe's Jev model (`~typesafe/jev-latest`).
 */
sealed interface JevAnswer {
    /** Binary yes/no probability (`0.0..1.0`). */
    data class Noul(val probability: Double) : JevAnswer

    /** Continuous probability-weighted rubric position (`0.0..(levels-1)`). */
    data class Score(val score: Double) : JevAnswer

    /** Selected option key + probability distribution over options. */
    data class Choice(
        val choice: String,
        val probabilities: Map<String, Double>,
    ) : JevAnswer
}

/** Result of a Jev `/api/alpha/decisions` call. */
sealed interface DecisionOutcome {
    data class Success(
        val id: String,
        val model: String,
        val answers: Map<String, JevAnswer>,
        val rawAnswers: JsonObject,
        val usage: AiCallUsage,
        val latencyMs: Long,
    ) : DecisionOutcome

    data class Failure(
        val httpCode: Int,
        val message: String,
        /** True for HTTP 401/402 (revoked/invalid key or out of credit); never falls back. */
        val isAuthOrCreditError: Boolean = httpCode == 401 || httpCode == 402,
    ) : DecisionOutcome
}

/** Result of a structured-JSON `/chat/completions` fallback call. */
sealed interface StructuredChatOutcome {
    data class Success(
        val id: String,
        val model: String,
        val content: String,
        val usage: AiCallUsage,
        val latencyMs: Long,
    ) : StructuredChatOutcome

    data class Failure(
        val httpCode: Int,
        val message: String,
        val isAuthOrCreditError: Boolean = httpCode == 401 || httpCode == 402,
    ) : StructuredChatOutcome
}

/**
 * T2/T3 (SPEC-TRIAGE-v1) — shared transport for OpenRouter's Jev Decisions API
 * (`POST /api/alpha/decisions`) and structured-JSON chat fallback
 * (`POST .../chat/completions`).
 *
 * Uses the app's platform-TLS [OkHttpClient] (certificate + hostname
 * verification ON; never `trustAllCerts`), enforces HTTPS for public hosts and
 * allows plain `http://` ONLY for loopback / RFC1918 / `.local` hosts
 * ([AiSummaryService.isLocalHost]). The API key is never logged or surfaced
 * in error messages.
 */
@Singleton
class OpenRouterDecisionsClient @Inject constructor(
    okHttpClient: OkHttpClient,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {

    private val client: OkHttpClient =
        okHttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT_SECS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECS, TimeUnit.SECONDS)
            .build()

    /**
     * Invokes OpenRouter's Decisions API (`POST <origin>/api/alpha/decisions`)
     * for [model] (default [JEV_MODEL]).
     */
    suspend fun decide(
        baseUrl: String,
        apiKey: String,
        state: JsonObject,
        questions: JsonObject,
        model: String = JEV_MODEL,
    ): DecisionOutcome =
        withContext(ioDispatcher) {
            val endpoint =
                try {
                    deriveDecisionsEndpoint(baseUrl)
                } catch (e: IllegalArgumentException) {
                    return@withContext DecisionOutcome.Failure(
                        httpCode = 0,
                        message = e.message ?: "Invalid base URL",
                    )
                }
            if (endpoint.startsWith("https://") && apiKey.isBlank()) {
                return@withContext DecisionOutcome.Failure(
                    httpCode = 401,
                    message = "An API key is required for HTTPS endpoints",
                    isAuthOrCreditError = true,
                )
            }
            val body =
                buildJsonObject {
                    put("model", model)
                    put("state", state)
                    put("questions", questions)
                }.toString()
            val startedAt = System.nanoTime()
            try {
                execute(endpoint, apiKey, body, includeOpenRouterHeaders = true).use { response ->
                    val latencyMs = (System.nanoTime() - startedAt) / 1_000_000L
                    val raw =
                        try {
                            response.body.string()
                        } catch (_: Exception) {
                            ""
                        }
                    parseDecisionResponse(raw, response.code, model, latencyMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                DecisionOutcome.Failure(
                    httpCode = 0,
                    message = "Network error: ${e.message ?: e.javaClass.simpleName}",
                )
            } catch (e: Exception) {
                DecisionOutcome.Failure(
                    httpCode = 0,
                    message = "Unexpected error: ${e.javaClass.simpleName}",
                )
            }
        }

    /**
     * Minimal 1-question Jev probe for Settings → AI to verify the OpenRouter
     * key works with `/api/alpha/decisions`.
     */
    suspend fun testJevConnection(
        baseUrl: String,
        apiKey: String,
        model: String = JEV_MODEL,
    ): DecisionOutcome {
        val state = buildJsonObject {
            put("title", "FeedBucket connection check")
            put("excerpt", "A brief technical release note confirming RSS connectivity.")
        }
        val questions = buildJsonObject {
            put(
                "ok",
                buildJsonObject {
                    put("type", "noul")
                    put("instructions", "Is this a technical connectivity test?")
                    put(
                        "criteria",
                        buildJsonObject {
                            put("true", "Yes, it is a technical connectivity test")
                            put("false", "No")
                        },
                    )
                },
            )
        }
        return decide(
            baseUrl = baseUrl,
            apiKey = apiKey,
            state = state,
            questions = questions,
            model = model,
        )
    }

    /**
     * Structured-JSON `/chat/completions` fallback for non-OpenRouter endpoints
     * (OpenAI, LAN Ollama) or Jev alpha outages.
     */
    suspend fun postStructuredChat(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userMessage: String,
        maxTokens: Int = 300,
        jsonSchema: JsonObject? = null,
        disableReasoning: Boolean = true,
    ): StructuredChatOutcome =
        withContext(ioDispatcher) {
            val endpoint =
                try {
                    AiSummaryService.normalizeEndpoint(baseUrl)
                } catch (e: IllegalArgumentException) {
                    return@withContext StructuredChatOutcome.Failure(
                        httpCode = 0,
                        message = e.message ?: "Invalid base URL",
                    )
                }
            if (model.isBlank()) {
                return@withContext StructuredChatOutcome.Failure(
                    httpCode = 0,
                    message = "No fallback chat model configured",
                )
            }
            if (endpoint.startsWith("https://") && apiKey.isBlank()) {
                return@withContext StructuredChatOutcome.Failure(
                    httpCode = 401,
                    message = "An API key is required for HTTPS endpoints",
                    isAuthOrCreditError = true,
                )
            }
            val openRouter = isOpenRouterBaseUrl(baseUrl)
            val body =
                buildStructuredChatBody(
                    model = model,
                    systemPrompt = systemPrompt,
                    userMessage = userMessage,
                    maxTokens = maxTokens,
                    jsonSchema = jsonSchema,
                    includeReasoningOff = openRouter && disableReasoning,
                )
            val startedAt = System.nanoTime()
            try {
                execute(endpoint, apiKey, body, includeOpenRouterHeaders = openRouter).use { response ->
                    val latencyMs = (System.nanoTime() - startedAt) / 1_000_000L
                    val raw =
                        try {
                            response.body.string()
                        } catch (_: Exception) {
                            ""
                        }
                    parseChatResponse(raw, response.code, model, latencyMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                StructuredChatOutcome.Failure(
                    httpCode = 0,
                    message = "Network error: ${e.message ?: e.javaClass.simpleName}",
                )
            } catch (e: Exception) {
                StructuredChatOutcome.Failure(
                    httpCode = 0,
                    message = "Unexpected error: ${e.javaClass.simpleName}",
                )
            }
        }

    private suspend fun execute(
        endpoint: String,
        apiKey: String,
        body: String,
        includeOpenRouterHeaders: Boolean,
    ): Response =
        suspendCancellableCoroutine { cont ->
            val request =
                Request.Builder()
                    .url(endpoint)
                    .header("Content-Type", "application/json")
                    .apply {
                        if (apiKey.isNotBlank()) {
                            header("Authorization", "Bearer $apiKey")
                        }
                        if (includeOpenRouterHeaders) {
                            header("HTTP-Referer", OPENROUTER_REFERER)
                            header("X-Title", OPENROUTER_TITLE)
                        }
                    }
                    .post(body.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (cont.isActive) {
                            cont.resume(response)
                        } else {
                            response.close()
                        }
                    }
                }
            )
        }

    companion object {
        const val JEV_MODEL = "~typesafe/jev-latest"
        const val OPENROUTER_REFERER = "https://github.com/jcrabapple/feedbucket-android"
        const val OPENROUTER_TITLE = "FeedBucket"

        const val CONNECT_TIMEOUT_SECS = 15L
        const val READ_TIMEOUT_SECS = 45L
        const val CALL_TIMEOUT_SECS = 60L

        private val JSON_MEDIA_TYPE = "application/json".toMediaType()

        /** True when [baseUrl] points at OpenRouter (`openrouter.ai`). */
        fun isOpenRouterBaseUrl(baseUrl: String): Boolean {
            val uri =
                try {
                    URI(baseUrl.trim())
                } catch (_: Exception) {
                    return false
                }
            val host = uri.host?.lowercase() ?: return false
            return host == "openrouter.ai" || host.endsWith(".openrouter.ai")
        }

        /**
         * Derives `<scheme>://<host>[:port]/api/alpha/decisions` from any
         * OpenRouter base URL (e.g. `https://openrouter.ai/api/v1`) or loopback
         * test URL while enforcing the HTTPS / local-host policy (T3).
         */
        fun deriveDecisionsEndpoint(baseUrl: String): String {
            val trimmed = baseUrl.trim()
            if (trimmed.isEmpty()) throw IllegalArgumentException("Base URL is empty")
            val uri =
                try {
                    URI(trimmed.trimEnd('/'))
                } catch (_: Exception) {
                    throw IllegalArgumentException("Base URL is not a valid URL")
                }
            val scheme =
                uri.scheme?.lowercase()
                    ?: throw IllegalArgumentException("Base URL must start with http:// or https://")
            if (scheme != "http" && scheme != "https") {
                throw IllegalArgumentException("Only http and https endpoints are supported")
            }
            val host = uri.host ?: throw IllegalArgumentException("Base URL has no host")
            if (scheme == "http" && !AiSummaryService.isLocalHost(host)) {
                throw IllegalArgumentException(
                    "http:// is only allowed for loopback, LAN or .local hosts; use https:// for public endpoints"
                )
            }
            val portSuffix = if (uri.port != -1) ":${uri.port}" else ""
            return "$scheme://$host$portSuffix/api/alpha/decisions"
        }

        internal fun buildStructuredChatBody(
            model: String,
            systemPrompt: String,
            userMessage: String,
            maxTokens: Int,
            jsonSchema: JsonObject?,
            includeReasoningOff: Boolean,
        ): String =
            buildJsonObject {
                put("model", model)
                put("temperature", 0.0)
                put("max_tokens", maxTokens)
                if (includeReasoningOff) {
                    put("reasoning", buildJsonObject { put("enabled", false) })
                }
                if (jsonSchema != null) {
                    put(
                        "response_format",
                        buildJsonObject {
                            put("type", "json_schema")
                            put("json_schema", jsonSchema)
                        },
                    )
                }
                put(
                    "messages",
                    buildJsonArray {
                        addJsonObject {
                            put("role", "system")
                            put("content", systemPrompt)
                        }
                        addJsonObject {
                            put("role", "user")
                            put("content", userMessage)
                        }
                    },
                )
            }.toString()

        internal fun parseUsage(root: JsonObject): AiCallUsage {
            val raw = root["usage"] as? JsonObject ?: return AiCallUsage()
            val tokensIn =
                (raw["prompt_tokens"] as? JsonPrimitive)?.intOrNull
                    ?: (raw["input_tokens"] as? JsonPrimitive)?.intOrNull
                    ?: 0
            val tokensOut =
                (raw["completion_tokens"] as? JsonPrimitive)?.intOrNull
                    ?: (raw["output_tokens"] as? JsonPrimitive)?.intOrNull
                    ?: 0
            val costUsd =
                (raw["cost"] as? JsonPrimitive)?.doubleOrNull
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                    ?: 0.0
            return AiCallUsage(
                tokensIn = tokensIn.coerceAtLeast(0),
                tokensOut = tokensOut.coerceAtLeast(0),
                costUsd = costUsd,
            )
        }

        private fun JsonElement?.stringOrNull(): String? =
            (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

        private fun extractErrorMessage(root: JsonObject): String? {
            val err = root["error"] ?: return null
            return if (err is JsonObject) err["message"].stringOrNull() else err.stringOrNull()
        }

        internal fun parseDecisionResponse(
            raw: String,
            httpCode: Int,
            requestModel: String,
            latencyMs: Long,
        ): DecisionOutcome {
            val root =
                try {
                    Json.parseToJsonElement(raw).jsonObject
                } catch (_: Exception) {
                    return DecisionOutcome.Failure(
                        httpCode = httpCode,
                        message =
                            if (httpCode in 200..299) {
                                "Unparseable response from Jev"
                            } else {
                                "HTTP $httpCode"
                            },
                    )
                }
            extractErrorMessage(root)?.let { err ->
                return DecisionOutcome.Failure(
                    httpCode = httpCode,
                    message = if (httpCode in 200..299) err else "HTTP $httpCode: $err",
                )
            }
            if (httpCode !in 200..299) {
                return DecisionOutcome.Failure(httpCode = httpCode, message = "HTTP $httpCode")
            }
            val rawAnswers = (root["answers"] as? JsonObject) ?: JsonObject(emptyMap())
            val parsed = parseAnswersMap(rawAnswers)
            val id = root["id"].stringOrNull()?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val model = root["model"].stringOrNull()?.takeIf { it.isNotBlank() } ?: requestModel
            return DecisionOutcome.Success(
                id = id,
                model = model,
                answers = parsed,
                rawAnswers = rawAnswers,
                usage = parseUsage(root),
                latencyMs = latencyMs,
            )
        }

        internal fun parseAnswersMap(rawAnswers: JsonObject): Map<String, JevAnswer> {
            val out = LinkedHashMap<String, JevAnswer>()
            for ((key, value) in rawAnswers) {
                val obj = value as? JsonObject ?: continue
                val noul = (obj["noul"] as? JsonPrimitive)?.doubleOrNull
                if (noul != null && noul.isFinite()) {
                    out[key] = JevAnswer.Noul(noul.coerceIn(0.0, 1.0))
                    continue
                }
                val score = (obj["score"] as? JsonPrimitive)?.doubleOrNull
                if (score != null && score.isFinite()) {
                    out[key] = JevAnswer.Score(score)
                    continue
                }
                val choice = obj["choice"].stringOrNull()
                if (!choice.isNullOrBlank()) {
                    val probs = LinkedHashMap<String, Double>()
                    (obj["probabilities"] as? JsonObject)?.forEach { (k, v) ->
                        val p = (v as? JsonPrimitive)?.doubleOrNull
                        if (p != null && p.isFinite()) {
                            probs[k] = p.coerceIn(0.0, 1.0)
                        }
                    }
                    out[key] = JevAnswer.Choice(choice, probs)
                }
            }
            return out
        }

        internal fun parseChatResponse(
            raw: String,
            httpCode: Int,
            requestModel: String,
            latencyMs: Long,
        ): StructuredChatOutcome {
            val root =
                try {
                    Json.parseToJsonElement(raw).jsonObject
                } catch (_: Exception) {
                    return StructuredChatOutcome.Failure(
                        httpCode = httpCode,
                        message =
                            if (httpCode in 200..299) {
                                "Unparseable response from server"
                            } else {
                                "HTTP $httpCode"
                            },
                    )
                }
            extractErrorMessage(root)?.let { err ->
                return StructuredChatOutcome.Failure(
                    httpCode = httpCode,
                    message = if (httpCode in 200..299) err else "HTTP $httpCode: $err",
                )
            }
            if (httpCode !in 200..299) {
                return StructuredChatOutcome.Failure(httpCode = httpCode, message = "HTTP $httpCode")
            }
            val message =
                (root["choices"] as? JsonArray)
                    ?.firstOrNull()
                    ?.let { (it as? JsonObject)?.get("message") as? JsonObject }
            val content: String? =
                when (val element = message?.get("content")) {
                    null, JsonNull -> null
                    is JsonPrimitive -> element.stringOrNull() ?: element.toString()
                    is JsonArray ->
                        element
                            .mapNotNull { part ->
                                val obj = part as? JsonObject ?: return@mapNotNull null
                                val type = obj["type"].stringOrNull()
                                if (type == null || type == "text") obj["text"].stringOrNull() else null
                            }
                            .joinToString("")
                            .ifBlank { null }
                    is JsonObject -> element["text"].stringOrNull()
                }
            if (content.isNullOrBlank()) {
                return StructuredChatOutcome.Failure(
                    httpCode = httpCode,
                    message = "Model returned an empty response",
                )
            }
            val id = root["id"].stringOrNull()?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val model = root["model"].stringOrNull()?.takeIf { it.isNotBlank() } ?: requestModel
            return StructuredChatOutcome.Success(
                id = id,
                model = model,
                content = content.trim(),
                usage = parseUsage(root),
                latencyMs = latencyMs,
            )
        }
    }
}
