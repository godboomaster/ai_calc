package com.smartcalc.app.data.plot

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlotNotesTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun axisRoundTripAndZoom() {
        for (axis in listOf(AxisRange(-3.0, 7.0, false), AxisRange(0.01, 100.0, true))) {
            for (f in listOf(0.0, 0.27, 0.5, 1.0)) assertEquals(f, axis.fraction(axis.valueAt(f)), 1e-10)
        }
        val x = AxisRange(-1.0, 1.0, false).valueAt(0.75)
        assertEquals(0.55, AxisRange(-5.0, 5.0, false).fraction(x), 1e-10)
    }

    @Test fun savedNotesSurviveReopeningAndStaySeparate() {
        val root = directory.root
        val notes = listOf(InkMark(listOf(InkPoint(1.0, -2.0)), 0, "Точка А"))
        PlotNotes(root, "first", "step1").write(notes)
        assertEquals(notes, PlotNotes(root, "first", "step1").read())
        assertTrue(PlotNotes(root, "second", "step1").read().isEmpty())
        assertTrue(PlotNotes(root, "first", "step2").read().isEmpty())
        PlotNotes(root, "second", "step1").write(notes)
        PlotNotes.deleteOwner(root, "first")
        assertTrue(PlotNotes(root, "first", "step1").read().isEmpty())
        assertEquals(notes, PlotNotes(root, "second", "step1").read())
        PlotNotes(root, "second", "step1").write(emptyList())
        assertTrue(PlotNotes(root, "second", "step1").read().isEmpty())
    }
}
