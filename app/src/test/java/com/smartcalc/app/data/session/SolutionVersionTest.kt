package com.smartcalc.app.data.session

import com.smartcalc.app.data.history.*
import org.junit.Assert.*
import org.junit.Test

class SolutionVersionTest {
    private val pair = ParallelAnswers("local", "MiMo", "remote")
    private val original = Solution(problem = "test", answer = pair.combined(), parallelAnswers = pair,
        steps = (1..3).map { SolutionStep("Калькулятор · Шаг $it", "c$it") } +
            (1..4).map { SolutionStep("MiMo · Шаг $it", "m$it") })

    @Test fun legacySelectionAndPlotOffsets() {
        val old = ReadingSession(original.id, target = ReadingTarget.STEP, selectedStep = 4)
        val read = SessionState(reading = old).restoredFor(listOf(original)).reading
        assertEquals(true, read.showModel)
        assertEquals(1, read.selectedStep)
        val model = SolutionVersion(original, true)
        assertEquals(3, model.stepOffset)
        assertEquals("m2", model.solution.steps[read.selectedStep].content)
        assertEquals("Шаг 2", model.solution.steps[1].title)
        assertEquals("remote", model.solution.latestAnswer)
        assertEquals(4, model.solution.steps.size)
        val local = SolutionVersion(original, false)
        assertEquals("local", local.solution.latestAnswer)
        assertEquals(listOf("c1","c2","c3"), local.solution.steps.map { it.content })
        assertEquals(7, original.steps.size)
    }

    @Test fun calculatorAnswerPageDoesNotBecomeFirstModelStepAfterRestart() {
        val reading = ReadingSession().forSolution(original).copy(target = ReadingTarget.STEP, selectedStep = 3)
        val restored = SessionState(reading = reading).restoredFor(listOf(original)).reading
        assertEquals(false, restored.showModel)
        assertEquals(3, restored.selectedStep)
    }

    @Test fun explicitBoundaryCanRepresentAnAnswerWithoutSteps() {
        val result = original.copy(parallelAnswers = pair.copy(calculatorStepCount = 7))
        assertTrue(SolutionVersion(result, true).solution.steps.isEmpty())
        assertEquals("remote", SolutionVersion(result, true).solution.answer)
        val single = original.copy(parallelAnswers = null)
        assertSame(single, SolutionVersion(single, true).solution)
    }
}
