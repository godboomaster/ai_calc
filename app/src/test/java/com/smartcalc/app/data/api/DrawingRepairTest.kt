package com.smartcalc.app.data.api

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DrawingRepairTest {
    @Test fun drawingRequirements() {
        assertEquals(listOf("plot", "plot"), requiredDrawings("Построить АЧХ и ФЧХ"))
        assertEquals(listOf("scheme"), requiredDrawings("Начертите структурную схему"))
        assertTrue(requiredDrawings("Не строй график. Не нужно построение схемы").isEmpty())
    }

    private fun reply(raw: String) = 200 to buildJsonObject { put("role", "assistant"); put("content", raw) }
    private val good = """{"answer":"Подмена","steps":[{"plot":{"series":[{"y":"x^2"}]}}]}"""

    @Test fun onlyBrokenDrawingIsReplacedWithoutImagesOrAnswerChanges() = runBlocking {
        val bad = """{"answer":"4","steps":[{"content":"Текст","plot":{"series":[{"y":"oops(x)"}]}},{"control_system":{"blocks":["K/s"]}}]}"""
        AgentServer(listOf(reply(bad), reply(good))).use { server ->
            val result = OpenAiClient().solve(server.settings.copy(supportsImages = true), listOf("TEST_IMAGE"), "Построй график")
            assertEquals(2, server.requests.size)
            assertFalse("TEST_IMAGE" in server.requests.last().toString())
            assertEquals("4", result.answer)
            assertEquals("Текст", result.steps.first().content)
            assertEquals("x^2", result.steps.first().plot!!.series.first().y)
            assertTrue(validSvg(result.steps.last().svg))
        }
    }

    @Test fun failedRepairPreservesSolutionAndStops() = runBlocking {
        AgentServer(listOf(reply("""{"answer":"42","steps":[]}"""), 500 to buildJsonObject {})).use { server ->
            val result = OpenAiClient().solve(server.settings, emptyList(), "Построй схему")
            assertEquals(2, server.requests.size)
            assertEquals("42", result.answer)
            assertTrue(result.steps.single().content.contains("Не удалось"))
        }
    }

    @Test fun validPlotNeedsNoRepair() = runBlocking {
        AgentServer(listOf(reply(good))).use { server ->
            OpenAiClient().solve(server.settings, emptyList(), "Построй график")
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun invalidPointTriggersRepairAndMalformedSvgIsRejected() = runBlocking {
        val bad = """{"steps":[{"plot":{"series":[{"y":"x^2"}],"annotations":[{"x":0,"y":9}]}}]}"""
        AgentServer(listOf(reply(bad), reply(good))).use { server ->
            val result = OpenAiClient().solve(server.settings, emptyList(), "График")
            assertEquals(2, server.requests.size)
            assertTrue(result.steps.first().plot!!.annotations.isEmpty())
        }
        assertFalse(validSvg("<svg viewBox='0 0 1 1'><g></svg>"))
        assertFalse(validSvg("<svg viewBox='0 0 1 1'><script/></svg>"))
    }
}
