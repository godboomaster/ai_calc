package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.PlotBuilder
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class SystemChecksTest {
    private val raw = SolutionPayload("","wrong",listOf(StepPayload("1. Ошибка","Φ(0)=0")))

    @Test fun jordanBlockWithSignedInput() {
        val f = Transition(Mat2(0.0,1.0,-1.0,-2.0))
        val b = Mat2(0.0,0.0,-1.0,0.0)
        assertTrue(f.verify(b))
        assertTrue(f.phi(1.0).near(Mat2(2.0,1.0,-1.0,0.0)*(1/E)))
        assertTrue(f.gamma(1.0,b).near(Mat2(2/E-1,0.0,-1/E,0.0)))
    }

    @Test fun oscillatorChecksBothInputColumns() {
        val f = Transition(Mat2(0.0,1.0,-1.0,0.0))
        val b = Mat2(1.0,0.0,0.0,-1.0)
        assertTrue(f.verify(b))
        assertTrue(f.gamma(PI/2,b).near(Mat2(1.0,-1.0,-1.0,-1.0)))
    }

    @Test fun handlesRealDistinctRoots() {
        val f = Transition(Mat2(3.0,4.0,4.0,3.0))
        assertTrue(f.verify())
        assertEquals(exp(3.0)*cosh(4.0),f.phi(1.0).a,1e-9)
    }

    @Test fun recomputesFromSourceAndKeepsTaskReferences() {
        val result = raw.checkedSystems("""
            1. Найди переходную матрицу и выполни дискретизацию. x1′=x2; x2′=−2x1−3x2+u.
            2. Выполни дискретизацию для задачи 1 при замене +u на −u.
        """.trimIndent())!!
        assertEquals(10,result.steps.size)
        assertTrue("меняют знак" in result.steps.last().content)
        assertTrue("wrong" !in result.answer)
    }

    @Test fun rejectsUnrelatedOrUnsupportedTasks() {
        for (task in listOf("Линеаризуй x1′=abs(x1); x2′=x1.",
            "Найди переходную матрицу. x1′=x2; x2′=x1*x2.",
            "Найди переходную матрицу и построй график. x1′=x2; x2′=x1.",
            "Найди переходную матрицу. x1′=x2; x2′=x1.\n1. Ещё задача.",
            "Выполни дискретизацию. x1′=x2; x2′=u. T=2."))
            assertNull(task,raw.checkedSystems(task))
    }

    @Test fun integratorAndResonantInputNeedNoInverse() {
        val b = Mat2(0.0,0.0,1.0,0.0)
        val f = Transition(Mat2(0.0,1.0,0.0,0.0))
        assertTrue(f.verify(b))
        assertTrue(f.gamma(2.0,b).near(Mat2(2.0,0.0,2.0,0.0)))
        assertTrue("Жордана" in raw.checkedSystems("Выполни дискретизацию. x1′=x2; x2′=u.")!!.steps[1].content)
        val scalar = Transition(Mat2(1.0,0.0,0.0,1.0))
        assertTrue(scalar.verify(b,1.0))
        assertTrue(scalar.gamma(2.0,b,1.0).near(b*2.0))
    }

    @Test fun derivativesAreAssembledFromCheckedRows() {
        val result = raw.checkedSystems("Линеаризуй систему. x1′=x1/x3−u1; x2′=cos(x1)+2x2 sin(x3)−exp(u2); x3′=−exp(x1)/(x2+x3)+cos(u3).")!!
        val matrices = result.steps.last().content
        assertTrue("(-\\sin(x_1))" in matrices)
        assertTrue("2\\cdot x_2" in matrices)
        assertTrue("(-\\exp(u_2))" in matrices)
        assertTrue("(-\\sin(u_3))" in matrices)
    }

    @Test fun relayEndpointAndFourIntersections() {
        val task = "Гармоническая линеаризация. u=A sin(ωt), y=−b при u<0, y=b при u≥0. Для графика A=b=ω=1."
        val graph = PlotBuilder.build(raw.checkedSystems(task)!!.steps.last().plot!!)!!
        assertEquals(1.0,graph.curves[0].segments.last().last().y,0.0)
        assertTrue(graph.curves[0].segments.all { line -> line.all { it.y == line.first().y } })
        assertEquals(4,graph.marks.count { "Пересечение" in it.label })
    }

    @Test fun deadZoneThresholdsAndGain() {
        val task = "Гармоническая линеаризация. u=A sin(ωt), y=−b при u<−c, y=0 при |u|≤c, y=b при u>c. Для графика A=2, b=c=ω=1."
        val plot = raw.checkedSystems(task)!!.steps.last().plot!!
        val graph = PlotBuilder.build(plot)!!
        assertEquals(4,plot.annotations.size)
        plot.annotations.forEach { assertEquals(0.0,graph.curves[0].function!!(it.x),0.0) }
        assertEquals(2*sqrt(3.0)/PI,graph.curves[1].function!!(PI/2),1e-10)
        assertTrue(graph.curves[0].segments.all { line -> line.all { it.y == line.first().y } })
        val below = raw.checkedSystems(task.replace("A=2","A=1"))!!.steps.last().plot!!
        assertTrue(PlotBuilder.build(below)!!.curves.all { it.function!!(1.0) == 0.0 })
    }

    @Test fun truncatedNestedStepRetainsOnlyCompleteObjects() {
        val input = """{"answer":"incorrect","steps":[{"title":"A","content":"} ] \" {"},{"title":"B","plot":{"series":[{"x":"t"}]},"content":"unfinished"""
        val result = OpenAiClient().parseSolution(input)
        assertEquals(listOf("A",PARTIAL_TITLE),result.steps.map { it.title })
        assertNotEquals("incorrect",result.answer)
        assertNull(completeStepPrefix("""{"meta":{"steps":[{"title":"A"}]},"steps":[{"content":"unfinished"""))
        assertNull(completeStepPrefix("""{"steps":[{"content":"X"},invalid]}"""))
    }

    @Test fun identifiesExplicitMatrixMismatchWithoutDroppingPrefactors() {
        val model = LinearSystem(Mat2(0.0,1.0,-1.0,-2.0),Mat2(0.0,0.0,1.0,0.0),true)
        val m = """\begin{pmatrix}1+t&t\\-t&1-t\end{pmatrix}"""
        assertEquals("В ответе модели Φ′(0) ≠ A.",model.matrixEvidence("""\Phi(t)=$m"""))
        assertNull(model.matrixEvidence("""\Phi(t)=e^{-t}$m"""))
        assertEquals("В ответе модели Ψ(0) ≠ 0.",
            model.matrixEvidence("""\Psi(t_{k+1},t_k)=\begin{pmatrix}1\\T\end{pmatrix}"""))
        assertEquals("В ответе модели Γ(0) ≠ 0.",
            model.matrixEvidence("""\Gamma(T)=\begin{pmatrix}1\\T\end{pmatrix}"""))
    }

    @Test fun forcedResponseWithArbitraryInitialState() {
        val task = "Найди x(t) и y(t) для x1′=x1+2x2; x2′=4x1+3x2+u при u=exp(t), y=x1+x2. Оставь произвольный x(0)."
        val result = raw.checkedSystems(task)!!
        assertTrue("""\int_0^t\Phi(t,\tau)Be^\tau""" in result.steps.last().content)
        assertTrue("""\Phi(t,0)x(0)+x_u(t)""" in result.answer)
        val transition = Transition(Mat2(1.0,2.0,4.0,3.0))
        val u = transition.gamma(1.0,Mat2(0.0,0.0,1.0,0.0),1.0)*E
        assertEquals((exp(5.0)+2/E-3*E)/12,u.a,1e-9)
        assertEquals((exp(5.0)-1/E)/6,u.c,1e-9)
        assertNull(raw.checkedSystems(task.replace("exp(t)","exp(2t)")))
    }
}
