package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DrawingQualityTest {
    private val client = OpenAiClient()

    @Test fun embeddedFormulasSurviveNestedBracesAndSplitByUnits() {
        val source = """До. plot:{"title":"АЧХ и ФЧХ","x":{"from":0.001,"to":100},
            "series":[{"label":"АЧХ, дБ","y":"20*log(5/(x*sqrt(100*x^2+1)))"},
            {"label":"ФЧХ, град","y":"-90-atan(10*x)*180/pi"}],
            "annotations":[{"x":0.1,"y":20*log(5/(0.1*sqrt(100*0.01+1))),"label":"A{1}"},
            {"x":0.1,"y":-135,"label":"φ"}]} После."""
        val raw = buildJsonObject { putJsonArray("steps") { add(buildJsonObject { put("content", source) }) } }
        val steps = client.parseSolution(raw.toString()).steps
        assertEquals(2, steps.size)
        assertTrue("После." in steps.first().content && "plot" !in steps.first().content)
        val magnitude = steps[0].plot!!
        val phase = steps[1].plot!!
        assertTrue(magnitude.x.log && phase.x.log)
        assertEquals(30.9691, magnitude.annotations.single().y, 0.0001)
        assertEquals("φ, °", phase.y.label)
        assertEquals(-135.0, phase.annotations.single().y, 1e-6)
        assertNull(plotError(magnitude))
        assertNull(plotError(phase))
    }

    @Test fun multiplePlotsLeaveUnrecognizedTextIntact() {
        val text = """plot:{"series":[{"y":"x"}]} и plot:{"series":[{"y":"x^2"}]} конец plot:{сломано}"""
        val result = extractPlots(text)
        assertEquals(2, result.plots.size)
        assertTrue(result.content.endsWith("plot:{сломано}"))
    }

    @Test fun poleDiagramHasNoConnectingLineOrGhostRoot() {
        val series = PlotSeries(label = "корни", points = listOf(listOf(-1.5, 31.67), listOf(-1.5, -31.67)))
        val model = PlotBuilder.build(Plot(series = listOf(series)))!!
        assertEquals(2, model.marks.size)
        assertTrue(model.curves.single().segments.all { it.size == 1 })
        assertTrue(PlotBuilder.build(Plot(series = listOf(series.copy(connect = true))))!!.marks.any { it.label == "Ox" })
    }

    @Test fun retainCorrectMarksMergeOriginAndShowTailSeparately() {
        val plot = Plot(
            x = PlotAxis(from = "-16", to = "3"), y = PlotAxis(from = "-16", to = "4"),
            series = listOf(PlotSeries(x = "2-4*t^2", y = "t-2*t^3", from = "0", to = "3")),
            annotations = listOf(AnnotationPoint(2.0,0.0,"ω=0"),AnnotationPoint(0.0,0.0,"ω=1/√2"),AnnotationPoint(-6.0,0.0,"ошибка"))
        ).checkedAnnotations()
        assertEquals(2, plot.annotations.size)
        val model = PlotBuilder.build(plot)!!
        assertTrue(model.marks.any { it.point == PlotPoint(-34.0,-51.0) })
        val detail = model.detail()!!
        assertTrue(detail.x.min > -5)
        val origin = detail.marks.single { it.point == PlotPoint(0.0,0.0) }
        assertTrue(listOf("ω=1/√2","Ox","Oy").all { it in origin.label })
        assertEquals(3, detail.marks.size)
    }

    @Test fun answerCheckPreservesOriginalAndFlagsDisagreement() {
        fun check(answer: String, content: String) = SolutionPayload("Исследовать устойчивость", answer,
            listOf(StepPayload("Шаг",content))).checkAnswer()
        val closed = check("Система неустойчива", "D(s)=s^2+3s+1005=0. Система устойчива.")
        assertTrue("асимптотически устойчива" in closed.answer)
        assertTrue("неустойчива" in closed.steps.last().content)
        assertTrue("границе" in check("САУ неустойчива", "D(s)=2s^3+4s^2+s+2=0").answer)
        assertTrue("расходится" in check("3", "Ответ: 4").answer)
        assertEquals("3",check("3","Ответ: 3").answer)
        assertTrue("Проверьте" in check("g(t)=5(e^{-0.1t}-1)", "g(t)=5(1-e^{-0.1t})").answer)
        assertEquals("g(t)=2t",check("g(t)=2t","g(t)=t+t").answer)
    }

    @Test fun technicalKeysAreNotExtraRequests() {
        assertEquals(listOf("plot"),requiredDrawings("Построить годограф Михайлова\nИспользуй plot.transfer"))
        assertEquals(listOf("scheme"),requiredDrawings("Воспроизведи структурную схему"))
    }

    @Test fun schemeLabelsAreReadable() {
        val svg = """<svg viewBox='0 0 760 320'><text x='44' y='22' font-size='16'>−</text></svg>"""
        val result = readableScheme(svg)
        assertTrue(result.contains("font-weight='bold'"))
        assertTrue(validSvg(result))
    }

    @Test fun alternateFormulaFieldAndTimeFunctionConflict() {
        val raw = """{"answer":"h(t)=0.5*(exp(-0.1*t)-exp(-0.1*t))","steps":[{"content":"Шаг",
          "plot":{"y":{"label":"h(t)"},"series":[{"formula":"5*(1-exp(-0.1*t))","var":"t","from":0,"to":80}]}}]}"""
        val result = client.parseSolution(raw).checkAnswer()
        assertTrue(result.answer.contains("Проверьте h(t)"))
        val model = PlotBuilder.build(result.steps.first().plot!!)!!
        val atT = model.marks.single { "t = T" in it.label }
        assertEquals(10.0, atT.point.x, 1e-8)
        assertEquals(3.1606, atT.point.y, 0.0001)
    }
}
