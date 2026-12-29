package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.*
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class SignalDrawingTest {
    private fun parse(body: String) = OpenAiClient().parseSolution("""{"steps":[$body]}""").steps.single()

    @Test fun bothPhaseFormatsProduceOneClosedCurve() {
        for (lines in listOf(
            """{"formula_x":"-1+2*sin(t)","formula_y":"2-2*cos(t)","var":"t","from":0,"to":"2*pi"}""",
            """{"formula":"-1+2*sin(t)","var":"t","from":0,"to":"2*pi"},
               {"formula":"2-2*cos(t)","var":"t","from":0,"to":"2*pi"}"""
        )) {
            val graph = parse("""{"title":"Фазовая траектория","plot":{"series":[$lines]}}""").plot!!
            val model = PlotBuilder.build(graph)!!
            assertTrue(model.directional)
            val path = model.curves.single().segments.single()
            assertTrue(path.all { abs(hypot(it.x+1, it.y-2)-2) < 1e-9 })
            assertEquals(path.first().x, path.last().x, 1e-10)
            assertTrue(model.marks.any { "Начало" in it.label && "Конец" in it.label })
        }
    }

    @Test fun lazyBranchesAndNestedConditions() {
        fun value(s: String) = FormulaParser.compile(s, setOf("x")).eval(mapOf("x" to -2.0))
        assertEquals(2.0, value("if(x≥0,sqrt(x),-x)"), 0.0)
        assertEquals(4.0, value("x>0?1:x<=-2?x^2:0"), 0.0)
        assertEquals(1.0, value("1+(x<0?0:1)"), 0.0)
        assertTrue(runCatching { value("if(x>1,1)") }.isFailure)
    }

    @Test fun fourIntersectionsAndNoFalseMarksOnZeroPlateau() {
        val graph = Plot(x = PlotAxis(from = "0", to = "2*pi"), series = listOf(
            PlotSeries(y = "sin(x)>=0 ? sin(x) : 0"), PlotSeries(y = "1/pi+sin(x)/2")
        ), annotations = listOf(AnnotationPoint(3.46,0.0,"Пересечение графиков")))
        val checked = graph.checkedAnnotations()
        assertTrue(checked.annotations.isEmpty())
        val roots = PlotBuilder.build(checked)!!.marks.filter { "Пересечение" in it.label }.map { it.point.x }.sorted()
        val a = asin(2 / PI)
        assertArrayEquals(doubleArrayOf(a,PI-a,PI+a,2*PI-a), roots.toDoubleArray(), 1e-9)
    }

    @Test fun discontinuityDoesNotCrossConstant() {
        val plot = Plot(series = listOf(PlotSeries(y="x<0?1:2"),PlotSeries(y="1.5")))
        assertFalse(PlotBuilder.build(plot)!!.marks.any { "Пересечение" in it.label })
    }

    @Test fun contradictoryLegendIsRemovedAndCoincidenceNamed() {
        val step = parse("""{"plot":{"series":[
            {"label":"x1(k) = 1 + 0.5k^2 − 0.5k","points":[[0,1],[2,1]],"connect":false},
            {"label":"x2","y":"k-1","var":"k","points":[[0,-1],[2,1]],"connect":false}]}}""")
        assertEquals("x1(k)",step.plot!!.series.first().label)
        assertTrue("формула даёт" in step.content)
        assertTrue(PlotBuilder.build(step.plot)!!.marks.any { "Совпадение" in it.label })
    }

    @Test fun generatorChecksDimensionsAndUsesAnIndependentOffset() {
        val discrete = parse("""{"diagram":{"kind":"discrete","A":[[1,1],[0,1]],"B":[0.5,1],"initial":[1,-1]}}""")
        assertTrue(validSvg(discrete.svg))
        assertTrue("z⁻¹" in discrete.svg!!)
        assertTrue(validSvg(parse("""{"diagram":{"kind":"affine","gain":0.5,"offset":0.3183}}""").svg))
        assertNull(parse("""{"diagram":{"kind":"discrete","A":[[1]],"B":[1,2]}}""").svg)
    }

    @Test fun verifiedRecursionUsesSourceMatricesAndRejectsBadSamples() {
        val task = """x(t_{k+1})=\begin{pmatrix}1&T\\0&1\end{pmatrix}x(t_k)+b\begin{pmatrix}T^2/2\\T\end{pmatrix}u(t_k)$
            u(t)=1(t), b=2, T=1, x(t_0)=\begin{pmatrix}0\\1\end{pmatrix}"""
        val step = parse("""{"plot":{"series":[
            {"points":[[0,0],[1,2],[2,6]],"connect":false},
            {"points":[[0,1],[1,3],[2,5]],"connect":false}]}}""")
        val solution = SolutionPayload("", "x(2)=(8;7)",listOf(step,StepPayload("Схема","",svg="old")))
        val verified = solution.verifyState(task)
        assertTrue(verified.answer.contains("(6; 5)"))
        assertTrue(validSvg(verified.steps[1].svg))
        val wrong = solution.verifyState(task.replace("b=2","b=1"))
        assertTrue("расходятся" in wrong.steps.last().content)
        assertEquals("old",wrong.steps[1].svg)
        assertEquals(solution,solution.verifyState(task.replace("u(t)=1(t)","u(t)=2")))
    }

    @Test fun derivesGainFromInputAmplitudeAndRejectsPhaseShift() {
        val task = """Гармоническая линеаризация u=U\sin\omega t, U=2, ω=1"""
        val plot = Plot(x=PlotAxis("ωt",from="0",to="2*pi"), series=listOf(
            PlotSeries("точный",y="max(2*sin(x),0)"),PlotSeries("приближение",y="2/pi+sin(x)")))
        fun solve(p: Plot) = SolutionPayload("", "b_1=0;",listOf(
            StepPayload("График","a_1\\cos",p),StepPayload("Схема приближения","",svg="old")
        )).verifyHarmonics(task)
        val result = solve(plot)
        assertTrue(result.steps[1].svg!!.contains("× 0.5"))
        assertTrue("0.6366" in result.answer)
        val shifted = plot.copy(series = listOf(PlotSeries("точный",y="cos(x)"),PlotSeries("приближение",y="cos(x)")))
        assertEquals("old",solve(shifted).steps[1].svg)
    }

    @Test fun initialConditionRejectsContradictoryIndexedAnswer() {
        val plot = Plot(series=listOf(PlotSeries("x₁(t)",y="-1+2*sin(t)",variable="t")))
        val result = SolutionPayload("", "x₁(t) = −1 + cos t + 3 sin t, x₂(t) = 0",
            listOf(StepPayload("График","",plot)))
        assertTrue("противоречит" in result.checkInitialValues("x_1(0)=-1$").answer)
        assertEquals(result,result.checkInitialValues("x_1(0)=0$"))
    }
}
