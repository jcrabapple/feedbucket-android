package me.ash.reader.infrastructure.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * T2/T3/T30 (SPEC-TRIAGE-v1) — JVM suite for [OpenRouterDecisionsClient].
 * Uses a zero-dependency loopback [ServerSocket] stub (same pattern as
 * `AiSummaryServiceTest`) to exercise real OkHttp requests/responses for both
 * Jev `/api/alpha/decisions` and structured-JSON `/chat/completions`.
 */
class OpenRouterDecisionsClientTest {

    private class StubHttpServer : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val thread = Thread { acceptLoop() }

        @Volatile var lastPath: String? = null
        @Volatile var lastAuth: String? = null
        @Volatile var lastReferer: String? = null
        @Volatile var lastTitle: String? = null
        @Volatile var lastBody: String? = null
        @Volatile var responseCode: Int = 200
        @Volatile var responseBody: String = "{}"

        val port: Int get() = server.localPort

        init {
            thread.isDaemon = true
            thread.start()
        }

        private fun acceptLoop() {
            while (!server.isClosed) {
                val socket =
                    try {
                        server.accept()
                    } catch (_: Exception) {
                        return
                    }
                try {
                    handle(socket)
                } catch (_: Exception) {
                } finally {
                    try {
                        socket.close()
                    } catch (_: Exception) {
                    }
                }
            }
        }

        private fun handle(socket: Socket) {
            val input = socket.getInputStream()
            val headerBlock = readHeaderBlock(input)
            val lines = headerBlock.split("\r\n").filter { it.isNotEmpty() }
            if (lines.isEmpty()) return
            lastPath = lines[0].split(" ").getOrNull(1)
            lastAuth = null
            lastReferer = null
            lastTitle = null
            var contentLength = 0
            for (line in lines.drop(1)) {
                val idx = line.indexOf(':')
                if (idx <= 0) continue
                val name = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                when {
                    name.equals("Authorization", ignoreCase = true) -> lastAuth = value
                    name.equals("HTTP-Referer", ignoreCase = true) -> lastReferer = value
                    name.equals("X-Title", ignoreCase = true) -> lastTitle = value
                    name.equals("Content-Length", ignoreCase = true) ->
                        contentLength = value.toIntOrNull() ?: 0
                }
            }
            lastBody =
                if (contentLength > 0) {
                    val buf = ByteArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = input.read(buf, read, contentLength - read)
                        if (n < 0) break
                        read += n
                    }
                    String(buf, 0, read, Charsets.UTF_8)
                } else {
                    ""
                }
            val payload = responseBody.toByteArray(Charsets.UTF_8)
            val status =
                "HTTP/1.1 $responseCode OK\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${payload.size}\r\n" +
                    "Connection: close\r\n\r\n"
            val out: OutputStream = socket.getOutputStream()
            out.write(status.toByteArray(Charsets.US_ASCII))
            out.write(payload)
            out.flush()
        }

        private fun readHeaderBlock(input: InputStream): String {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0) break
                sb.append(b.toChar())
                if (sb.length >= 4 && sb.substring(sb.length - 4) == "\r\n\r\n") break
            }
            return sb.toString()
        }

        override fun close() {
            try {
                server.close()
            } catch (_: Exception) {
            }
        }
    }

    private lateinit var server: StubHttpServer
    private lateinit var client: OpenRouterDecisionsClient

    @Before
    fun setUp() {
        server = StubHttpServer()
        client = OpenRouterDecisionsClient(OkHttpClient(), Dispatchers.IO)
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun deriveDecisionsEndpointNormalizesOpenRouterAndBlocksPublicHttp() {
        assertEquals(
            "https://openrouter.ai/api/alpha/decisions",
            OpenRouterDecisionsClient.deriveDecisionsEndpoint("https://openrouter.ai/api/v1"),
        )
        assertEquals(
            "https://openrouter.ai/api/alpha/decisions",
            OpenRouterDecisionsClient.deriveDecisionsEndpoint("https://openrouter.ai/api/v1/chat/completions"),
        )
        assertEquals(
            "http://127.0.0.1:8080/api/alpha/decisions",
            OpenRouterDecisionsClient.deriveDecisionsEndpoint("http://127.0.0.1:8080/api/v1"),
        )
        assertTrue(OpenRouterDecisionsClient.isOpenRouterBaseUrl("https://openrouter.ai/api/v1"))
        assertFalse(OpenRouterDecisionsClient.isOpenRouterBaseUrl("https://api.openai.com/v1"))

        var threw = false
        try {
            OpenRouterDecisionsClient.deriveDecisionsEndpoint("http://openrouter.ai/api/v1")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Public http:// must be rejected", threw)
    }

    @Test
    fun decideParsesNoulScoreChoiceAndUsageCost() = runBlocking {
        server.responseCode = 200
        server.responseBody =
            """
            {
              "id": "gen-jev-123",
              "model": "typesafe/jev-1.14-20261014",
              "answers": {
                "worth": { "noul": 0.84 },
                "signal": { "score": 2.4 },
                "facts": { "score": 1.8 },
                "hype": { "score": 0.3 },
                "check_1": { "choice": "o2", "probabilities": { "o1": 0.15, "o2": 0.85 } }
              },
              "usage": { "input_tokens": 1320, "output_tokens": 0, "cost": 0.0000554 }
            }
            """.trimIndent()

        val outcome =
            client.decide(
                baseUrl = "http://127.0.0.1:${server.port}/api/v1",
                apiKey = "sk-or-secret-test",
                state = buildJsonObject { put("title", "Kotlin 2.3 released") },
                questions = buildJsonObject { put("worth", buildJsonObject { put("type", "noul") }) },
            )

        assertEquals("/api/alpha/decisions", server.lastPath)
        assertEquals("Bearer sk-or-secret-test", server.lastAuth)
        assertEquals(OpenRouterDecisionsClient.OPENROUTER_REFERER, server.lastReferer)
        assertEquals(OpenRouterDecisionsClient.OPENROUTER_TITLE, server.lastTitle)
        val reqJson = Json.parseToJsonElement(server.lastBody!!).jsonObject
        assertEquals(OpenRouterDecisionsClient.JEV_MODEL, reqJson["model"]!!.jsonPrimitive.content)

        val success = outcome as DecisionOutcome.Success
        assertEquals("gen-jev-123", success.id)
        assertEquals("typesafe/jev-1.14-20261014", success.model)
        assertEquals(0.84, (success.answers["worth"] as JevAnswer.Noul).probability, 1e-6)
        assertEquals(2.4, (success.answers["signal"] as JevAnswer.Score).score, 1e-6)
        val choice = success.answers["check_1"] as JevAnswer.Choice
        assertEquals("o2", choice.choice)
        assertEquals(0.85, choice.probabilities["o2"]!!, 1e-6)
        assertEquals(1320, success.usage.tokensIn)
        assertEquals(0, success.usage.tokensOut)
        assertEquals(0.0000554, success.usage.costUsd, 1e-9)
    }

    @Test
    fun authAndCreditErrorsFlagIsAuthOrCreditErrorWithoutLeakingKey() = runBlocking {
        server.responseCode = 402
        server.responseBody = """{"error":{"message":"Insufficient credits"}}"""

        val outcome =
            client.decide(
                baseUrl = "http://127.0.0.1:${server.port}/api/v1",
                apiKey = "sk-or-do-not-leak-me",
                state = buildJsonObject { put("title", "x") },
                questions = buildJsonObject {},
            )

        val failure = outcome as DecisionOutcome.Failure
        assertEquals(402, failure.httpCode)
        assertTrue(failure.isAuthOrCreditError)
        assertFalse(failure.message.contains("sk-or-do-not-leak-me"))
    }

    @Test
    fun httpsEndpointWithoutKeyFailsLocallyWith401() = runBlocking {
        val outcome =
            client.decide(
                baseUrl = "https://openrouter.ai/api/v1",
                apiKey = "   ",
                state = buildJsonObject {},
                questions = buildJsonObject {},
            )
        val failure = outcome as DecisionOutcome.Failure
        assertEquals(401, failure.httpCode)
        assertTrue(failure.isAuthOrCreditError)
    }

    @Test
    fun postStructuredChatParsesContentAndUsage() = runBlocking {
        server.responseCode = 200
        server.responseBody =
            """
            {
              "id": "gen-chat-9",
              "model": "google/gemini-2.5-flash-lite",
              "choices": [{ "message": { "content": "{\"worth\":true,\"hype\":0,\"facts\":3,\"signal\":2}" } }],
              "usage": { "prompt_tokens": 900, "completion_tokens": 35, "cost": 0.00018 }
            }
            """.trimIndent()

        val outcome =
            client.postStructuredChat(
                baseUrl = "http://127.0.0.1:${server.port}/api/v1",
                apiKey = "sk-test",
                model = "google/gemini-2.5-flash-lite",
                systemPrompt = "Return JSON.",
                userMessage = "Article text",
            )

        assertEquals("/api/v1/chat/completions", server.lastPath)
        val success = outcome as StructuredChatOutcome.Success
        assertEquals("gen-chat-9", success.id)
        assertEquals("""{"worth":true,"hype":0,"facts":3,"signal":2}""", success.content)
        assertEquals(900, success.usage.tokensIn)
        assertEquals(35, success.usage.tokensOut)
        assertEquals(0.00018, success.usage.costUsd, 1e-9)
    }
}
