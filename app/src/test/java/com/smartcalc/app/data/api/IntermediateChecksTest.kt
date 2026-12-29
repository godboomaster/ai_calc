package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.*
import org.junit.Assert.*
import org.junit.Test

class IntermediateChecksTest {
    private val task = """x(t_{k+1})=\begin{pmatrix}1&T\\0&1\end{pmatrix}x(t_k)+b\begin{pmatrix}T^2/2\\T\end{pmatrix}u(t_k)$
        t\in[0,2], u(t)=1(t), b=1, T=1, x(t_0)=\begin{pmatrix}1\\-1\end{pmatrix}"""
    private val samples = Plot(series = listOf(
        PlotSeries("x₁",points=listOf(listOf(0.0,1.0),listOf(1.0,2.5),listOf(2.0,5.0)),connect=false),
        PlotSeries("x₂",points=listOf(listOf(0.0,-1.0),listOf(1.0,0.0),listOf(2.0,1.0)),connect=false)))
    private fun solution(plot: Plot) = SolutionPayload("", "ошибка", listOf(
        StepPayload("Расчёт","""x_1(t_k)=1+k+\frac{k^2}{2}"""),
        StepPayload("Таблица","| x_1 | x_2 |\n| --- | --- |\n| 5 | 1 |"),
        StepPayload("График","",plot),StepPayload("Схема","",svg="old")))

    @Test fun checksArithmeticInsideChainAndAvoidsGuessing() {
        val step = StepPayload("Шаг","""x_1(1)=1+(-1)+0{,}5=0{,}5+0{,}5=2{,}5""")
        val checked = step.checkEqualities(mapOf(1.0 to listOf(0.5)))
        assertTrue(checked.content.contains("слева 0.5, справа 1"))
        assertTrue(checked.content.contains("По рекурсии"))
        for (text in listOf("a=b+2","1/3 ≈ 0.33","2+2=4","1/0=2","""\frac{4}{2}=2""")) {
            val item = StepPayload("",text)
            assertEquals(item,item.checkEqualities())
        }
    }

    @Test fun fixesWholeTableFromTrustedGrid() {
        val result = solution(samples).verifyState(task)
        assertTrue("1 − k + 0.5·k²" in result.answer)
        assertTrue("| 1 | 0.5 | 0 |" in result.steps[1].content)
        assertEquals(listOf(1.0,0.5),result.steps[2].plot!!.series[0].points!![1])
        assertTrue("Первое расхождение" in result.steps[0].content)
        assertEquals(2,Regex("z⁻¹").findAll(result.steps[3].svg!!).count())
    }

    @Test fun refusesAmbiguousGridOrOrder() {
        for ((p,t) in listOf(samples to task.replace("T=1","T=2"),
            samples.copy(series=samples.series.reversed()) to task, samples to task.replace("[0,2]","[0,5]"))) {
            val result = solution(p).verifyState(t)
            assertEquals("ошибка",result.answer)
            assertEquals(p,result.steps[2].plot)
        }
    }

    @Test fun derivativeAndOutputAreCheckedIndependently() {
        val task = """\dot x_1=u_1$, u_1=2\cdot 1(t)$, x_1(0)=0$, y_1=3x_1$"""
        fun run(expr: String) = SolutionPayload("","x_1(t)=t, y_1(t)=3t", listOf(
            StepPayload("Выход","y_1(t)=4t"),
            StepPayload("Итог","x_1(t)=2t, y_1(t)=6t"),
            StepPayload("График","",Plot(series=listOf(PlotSeries("x₁(t)",y=expr,variable="t",from="0",to="2"))))
        )).verifyContinuous(task)
        assertTrue("6t" in run("2*t").answer)
        assertTrue("по системе" in run("2*t").steps.first().content)
        assertTrue("производная" in run("t").steps.last().content)
    }

    @Test fun rejectsFalseParameterOnActualPoint() {
        val plot = Plot(series=listOf(PlotSeries(x="cos(t)",y="sin(t)",variable="t",from="0",to="2*pi")),
            annotations=listOf(AnnotationPoint(1.0,0.0,"t=π/2"),AnnotationPoint(0.0,1.0,"t=π/2")))
        assertEquals(1,plot.checkedAnnotations().annotations.size)
    }

    @Test fun branchTopologiesEscapeLabelsAndValidateSigns() {
        val parallel = SignalDiagram("parallel",branches=listOf("A&B","W₂(s)"),signs=listOf(1,-1))
        assertTrue(validSvg(parallel.render()))
        assertTrue("A&amp;B" in parallel.render() && "−" in parallel.render())
        assertTrue(runCatching { parallel.copy(signs=listOf(1,0)).render() }.isFailure)
        assertTrue("90°" in SignalDiagram("harmonic",gain=1.0,quadrature=-2.0,offset=0.5).render())
        val continuous = SignalDiagram("continuous",matrix=listOf(listOf(1.0)),input=listOf(2.0))
        assertTrue("1/s" in continuous.render())
    }

    @Test fun checksFourierCoefficientsAtNonunitFrequency() {
        val plot = Plot(x=PlotAxis("t",from="0",to="pi"),series=listOf(
            PlotSeries("точный",y="max(sin(2*x),0)"),PlotSeries("приближение",y="1/pi+0.5*sin(2*x)")))
        val solution = SolutionPayload("","",listOf(StepPayload("Разложение","""a_1\cos t, b_1=1"""),
            StepPayload("График","",plot)))
        val checked = solution.verifyHarmonics("""Гармоническая линеаризация u=U\sin\omega t, U=1, ω=2""")
        assertTrue("интегрированию" in checked.steps.first().content)
        assertTrue("φ = 3.142" in checked.steps.last().content)
    }
}
