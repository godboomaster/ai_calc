package com.smartcalc.app.data.api

import com.smartcalc.app.data.settings.ApiSettings
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class MimoStreamTest {
    private val settings = ApiSettings(model = "mimo-v2.6-flash")
    private fun event(delta: JsonObject, done: Boolean = false) = "data: " + buildJsonObject {
        putJsonArray("choices") {
            addJsonObject {
                put("delta", delta)
                if (done) put("finish_reason", "stop")
            }
        }
    } + "\r\n\r\n"

    @Test fun reconstructsAnswerAndReportsStagesWithoutReasoningOrSecret() {
        val progress = mutableListOf<String>()
        val body = ": heartbeat\n\n" + event(buildJsonObject { put("reasoning_content","private") }) +
            event(buildJsonObject { put("content","{\"title\":\"Шаг") }) +
            event(buildJsonObject { put("content"," 1\",\"answer\":\"42\"}") }, true) +
            "data: [DONE]\n\n"
        val msg = readMimoStream(Buffer().writeUtf8(body), "secret", progress::add)
        assertEquals("42", Json.parseToJsonElement(msg["content"]!!.jsonPrimitive.content).jsonObject["answer"]!!.jsonPrimitive.content)
        assertFalse("reasoning_content" in msg)
        assertTrue(progress.first().contains("обдумывает"))
        assertTrue(progress.last().contains("Шаг 1"))
        assertFalse(progress.any { "private" in it })
        val echo = event(buildJsonObject { put("content","{\"title\":\"secret\"}") }, true)
        readMimoStream(Buffer().writeUtf8(echo), "secret", progress::add)
        assertFalse(progress.any { "secret" in it })
    }

    @Test fun assemblesToolArgumentsAndKeepsReasoningForToolContinuation() {
        fun tool(args: String, first: Boolean) = event(buildJsonObject {
            if (first) put("reasoning_content", "context")
            putJsonArray("tool_calls") {
                addJsonObject {
                    put("index", 0)
                    if (first) put("id", "call-1")
                    putJsonObject("function") {
                        if (first) put("name", "search_examples")
                        put("arguments", args)
                    }
                }
            }
        })
        val body = tool("{\"q\":",true) + tool("\"x\"}",false) + "data: [DONE]\n\n"
        val msg = readMimoStream(Buffer().writeUtf8(body), "") {}
        assertEquals("context", msg["reasoning_content"]!!.jsonPrimitive.content)
        val fn = msg["tool_calls"]!!.jsonArray.single().jsonObject["function"]!!.jsonObject
        assertEquals("""{"q":"x"}""", fn["arguments"]!!.jsonPrimitive.content)
    }

    @Test fun disconnectedStreamIsNotACompletedAnswer() {
        val incomplete = event(buildJsonObject { put("content", "{\"answer\":\"1\"}") })
        assertThrows(ApiException::class.java) { readMimoStream(Buffer().writeUtf8(incomplete), "") {} }
    }

    @Test fun totalDeadlineIsIndependentOfHeartbeats() = runBlocking {
        assertEquals(420_000L, MIMO_LIMIT_MS)
        val http = okhttp3.OkHttpClient().forMimo()
        assertEquals(420_000, http.readTimeoutMillis)
        assertEquals(420_000, http.callTimeoutMillis)
        var cancelled = false
        try {
            withModelLimit(settings, 100L) {
                try { while (true) delay(5) } finally { cancelled = true }
            }
            fail("deadline ignored")
        } catch (_: MimoTimeout) { assertTrue(cancelled) }
        assertEquals(42, withModelLimit(ApiSettings(), 1L) { delay(10); 42 })
    }

    @Test fun acceptsNormalJsonWhenEndpointIgnoresStreamFlag() = runBlocking {
        val reply = buildJsonObject { put("content", """{"answer":"4","steps":[]}""") }
        AgentServer(listOf(200 to reply)).use { server ->
            val result = OpenAiClient().solve(server.settings.copy(model=settings.model), emptyList(), "2+2")
            assertEquals("4", result.answer)
            assertEquals(JsonPrimitive(true), server.requests.single()["stream"])
        }
    }

    @Test fun solvesLinearSystemsWithoutCredentialsOrServer() = runBlocking {
        val offline = settings.copy(apiKey = "", baseUrl = "")
        val client = OpenAiClient()
        val systems = listOf(
            "x1′=−2x1+u; x2′=−3x2",
            "x1′=x2; x2′=−4x1+u",
            "x1′=−x1+3x2; x2′=−x2−u",
            "x1′=2x2; x2′=3u",
            "x1′=−2x1+x2; x2′=−x1−2x2+u",
        )
        for (system in systems) {
            val tasks = listOf(
                "Найди переходную матрицу. $system." to "Переходная матрица",
                "Выполни дискретизацию. $system." to "Дискретизация",
                "Найди x(t) и y(t) для $system при u=exp(t), y=x1+x2. Оставь произвольный x(0)." to "Состояние и выход",
            )
            for ((task, lastStep) in tasks) {
                val result = client.solve(offline, emptyList(), task)
                assertTrue(task, result.answer.startsWith("Пересчитано"))
                assertTrue(task, result.steps.any { """Pe^{Jt}P^{-1}""" in it.content })
                assertEquals(task, lastStep, result.steps.last().title)
            }
        }
    }

    @Test fun linearizesNonlinearSystemsWithoutCredentialsOrServer() = runBlocking {
        val offline = settings.copy(apiKey = "", baseUrl = "")
        val client = OpenAiClient()
        val tasks = listOf(
            "Линеаризуй систему. x1′=sin(x2)+u1; x2′=x1*x2.",
            "Линеаризуй систему. x1′=x1/x2; x2′=exp(u1)-x2.",
            "Линеаризуй систему. x1′=x2; x2′=x3; x3′=cos(x1)+u2.",
            "Гармоническая линеаризация. u=A sin(ωt), y=−b при u<0, y=b при u≥0. Для графика A=3, b=2, ω=1.",
            "Гармоническая линеаризация. u=A sin(ωt), y=−b при u<−c, y=0 при |u|≤c, y=b при u>c. Для графика A=3, b=2, c=ω=1.",
        )
        for (task in tasks) {
            val result = client.solve(offline, emptyList(), task)
            assertTrue(task, result.answer.startsWith("Пересчитано"))
            assertTrue(task, result.steps.isNotEmpty())
        }
    }
}
