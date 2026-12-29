package com.smartcalc.app.data.api

import com.smartcalc.app.data.request.templatePrompt
import com.smartcalc.app.data.search.SimilarTasks
import com.smartcalc.app.data.template.TemplateExample
import com.smartcalc.app.data.template.TemplateStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.io.path.createTempDirectory

class VariantChecksTest {
    private val task = "Найди переходную матрицу.\nx1′=x1+2x2; x2′=5x1+2x2+u."
    private val scheme = " Построй структурную схему непрерывной системы с блоками A и B."
    private val stale = 200 to buildJsonObject {
        put("role", "assistant")
        put("content", """{"answer":"Старый ответ","steps":[{"content":"D²=9I"}]}""")
    }

    private suspend fun variant(): TemplatePrompt {
        val root = createTempDirectory().toFile()
        try {
            val example = TemplateExample(condition = task.replace("5x1+2x2", "4x1+3x2"), solution = "Старое решение")
            val prompt = templatePrompt(TemplateStore(root), SimilarTasks.variantTemplate(example, false))
            return Json.decodeFromString(TemplatePrompt.serializer(), Json.encodeToString(TemplatePrompt.serializer(), prompt))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun variantRecalculatesAnswerAndDiagramWithoutNetwork() = runBlocking {
        AgentServer(listOf(stale)).use { server ->
            val result = OpenAiClient().solve(server.settings.copy(apiKey = ""), emptyList(), task + scheme, template = variant())
            assertEquals(0, server.requests.size)
            assertTrue(result.answer.contains("10.25"))
            assertTrue(result.steps.first().content.contains("10.25"))
            assertTrue(validSvg(result.steps.last().svg))
        }
    }

    @Test fun keepsBothAnswersEvenWhenTheModelDisagrees() = runBlocking {
        AgentServer(listOf(stale)).use { server ->
            val result = OpenAiClient().solve(server.settings.copy(model = "mimo-v2.6-flash"), emptyList(),
                task, template = variant())
            assertEquals(1, server.requests.size)
            assertTrue(result.answer.contains("10.25"))
            assertTrue(result.answer.contains("Старый ответ"))
            assertTrue(result.steps.first().title.startsWith("Калькулятор"))
            assertTrue(result.steps.last().title.startsWith("MiMo"))
            assertTrue(result.steps.last().content.contains("D²=9I"))
        }
    }

    @Test fun failedPostLeavesTheCalculationAvailable() = runBlocking {
        AgentServer(listOf(503 to buildJsonObject {})).use { server ->
            val result = OpenAiClient().solve(server.settings, emptyList(), task)
            assertEquals(1, server.requests.size)
            assertTrue(result.answer.contains("10.25"))
            assertTrue(result.answer.contains("HTTP 503"))
            assertTrue(result.steps.isNotEmpty())
        }
    }

    @Test fun unspecifiedInitialStateStillAllowsDiagram() = runBlocking {
        val forced = "Найди x(t) и y(t) для x1′=x1+2x2; x2′=4x1+3x2+u при u=exp(t), y=x1+x2. " +
            "Начальные условия не заданы, оставь произвольный x(0)."
        AgentServer(listOf(stale)).use { server ->
            val result = OpenAiClient().solve(server.settings.copy(apiKey = ""), emptyList(), forced + scheme, template = variant())
            assertTrue(result.answer.contains("x(0)"))
            assertTrue(validSvg(result.steps.last().svg))
        }
    }

    @Test fun preserveOtherTemplatesImagesAndUnsupportedTasks() = runBlocking {
        val prompt = variant()
        AgentServer(List(4) { stale }).use { server ->
            val settings = server.settings.copy(supportsImages = true)
            val client = OpenAiClient()
            val results = listOf(
                client.solve(settings, emptyList(), task, template = TemplatePrompt(prompt.name, prompt.requirements, prompt.examples)),
                client.solve(settings, listOf("IMAGE"), task, template = prompt),
                client.solve(settings, emptyList(), task + " Исследуй устойчивость.", template = prompt),
                client.solve(settings, emptyList(), task, formatText = "Кратко", template = prompt),
            )
            results.forEach { assertEquals("Старый ответ", it.answer) }
            assertEquals(4, server.requests.size)
        }
    }
}
