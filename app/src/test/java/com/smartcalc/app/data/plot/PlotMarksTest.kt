package com.smartcalc.app.data.plot

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class PlotMarksTest {
    @Test fun endpointsCrossingsAndExtremaAreMerged() {
        val model = PlotBuilder.build(Plot(x = PlotAxis(from = "-2", to = "2"),
            series = listOf(PlotSeries(y = "x^2"), PlotSeries(y = "1")),
            annotations = listOf(AnnotationPoint(-1.0, 1.0, "A"))))!!
        val marks = model.marks
        assertEquals(8, marks.size)
        assertEquals(2, marks.count { "Пересечение" in it.label })
        assertTrue(marks.single { it.coordinates == "(−1; 1)" }.label.contains("A"))
        assertTrue(marks.single { it.coordinates == "(0; 0)" }.label.contains("Минимум"))
        assertEquals(2, marks.count { "Начало" in it.label })
        assertEquals(2, marks.count { "Конец" in it.label })
    }

    @Test fun noPhantomIntersectionsAcrossGapsAndPoles() {
        val graph = Plot(x = PlotAxis(from = "-1", to = "1"),
            series = listOf(PlotSeries(y = "1/x"), PlotSeries(y = "0")))
        assertFalse(PlotBuilder.build(graph)!!.marks.any { "Пересечение" in it.label })
        val pieces = graph.copy(series = listOf(PlotSeries(y = "1", to = "0"), PlotSeries(y = "-1", from = "0")))
        assertEquals(4, PlotBuilder.build(pieces)!!.marks.size)
    }

    @Test fun offGridMinimumAndTangent() {
        val model = PlotBuilder.build(Plot(series = listOf(PlotSeries(y = "(x-1.234)^2"), PlotSeries(y = "0"))))!!
        val minimum = model.marks.single { "Минимум" in it.label }
        assertEquals(1.234, minimum.point.x, 1e-8)
        assertTrue("Пересечение" in minimum.label)
    }

    @Test fun asymptoteAndOvershoot() {
        val approx = response("bode").curves[1].segments.single()
        assertEquals(20 * log10(5.0), approx.single { it.x == 5.0 }.y, 1e-8)
        val step = PlotBuilder.build(Plot(transfer = Transfer("step", denominator = listOf(1.0,1.0,1.0))))!!
        assertTrue(step.marks.any { "σ ≈ 16.3" in it.label })
    }

    @Test fun logScaleAndTable() {
        val model = PlotBuilder.build(Plot(x = PlotAxis(log = true),
            series = listOf(PlotSeries(points = listOf(listOf(1.0, -1.0), listOf(100.0, 1.0))))))!!
        assertEquals(10.0, model.marks.single { it.label == "Ox" }.point.x, 1e-9)
    }

    private fun response(chart: String) = PlotBuilder.build(Plot(transfer =
        Transfer(chart, listOf(5.0), listOf(0.2, 1.0), frequencies = listOf(5.0))))!!

    @Test fun frequencyResponseAtCornerAndCriticalPoint() {
        fun mark(chart: String) = response(chart).marks.single { "ω=5" in it.label.split(", ") }.point
        assertEquals(5/sqrt(2.0), mark("magnitude").y, 1e-8)
        assertEquals(-45.0, mark("phase").y, 1e-8)
        assertEquals(20*log10(5/sqrt(2.0)), mark("bode").y, 1e-8)
        assertEquals(2.5, mark("polar").x, 1e-8)
        assertEquals(-2.5, mark("polar").y, 1e-8)
        assertEquals(PlotPoint(1.0, 1.0), mark("mikhailov"))
        assertTrue(response("nyquist").marks.any { it.point == PlotPoint(-1.0, 0.0) })
    }

    @Test fun unitStepAndInvalidDenominator() {
        val points = response("step").curves.first().segments.single()
        assertEquals(0.0, points.first().y, 1e-12)
        assertEquals(5 * (1-exp(-8.0)), points.last().y, 1e-8)
        assertNull(PlotBuilder.build(Plot(transfer = Transfer("phase", denominator = listOf(0.0)))))
    }

    @Test fun schemeEscapesLabelsAndChecksTopology() {
        val scheme = ControlSystem(listOf("a&b", "K/s"), listOf(ControlSystem.Feedback(2, 1, "-")))
        assertTrue(scheme.render().contains("a&amp;b"))
        assertTrue(runCatching { scheme.copy(feedback = listOf(ControlSystem.Feedback(3,1,"-"))).render() }.isFailure)
    }
}
