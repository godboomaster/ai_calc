package com.smartcalc.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DiagramLabelDeviceTest {
    @Test fun repeatedNumbersAreSeparateAndFractionKeepsTheNearbyLine() = runBlocking {
        val path = File.createTempFile("diagram-numbers", ".png", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        try {
            val original = Bitmap.createBitmap(600, 180, Bitmap.Config.ARGB_8888)
            original.eraseColor(Color.WHITE)
            val canvas = Canvas(original)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 32f }
            canvas.drawText("1000", 80f, 90f, ink)
            canvas.drawText("1000", 370f, 90f, ink)
            canvas.drawRect(35f, 99f, 530f, 101f, ink)
            path.outputStream().use { original.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val occurrences = detectDiagramNumbers(path.path).filter { it.text == "1000" }.sortedBy { it.left }
            assertEquals(2, occurrences.size)
            val edited = renderDiagram(path.path, listOf(occurrences.first().copy(text = "1", denominator = "2")))
            for (x in 35..529) assertEquals(Color.BLACK, edited.getPixel(x, 100))
            for (y in 45..95) for (x in 360..470) assertEquals(original.getPixel(x, y), edited.getPixel(x, y))
            val rows = (15..97).filter { y -> (70..165).any { x -> Color.red(edited.getPixel(x, y)) < 100 } }
            assertEquals("Numerator, fraction bar and denominator should form three bands",
                3, 1 + rows.zipWithNext().count { (a, b) -> b > a + 1 })
            edited.recycle()
            original.recycle()
        } finally {
            path.delete()
        }
    }

    @Test fun replacementCoversOnlyTheSelectedPixelsAtDifferentPreviewSizes() {
        val path = File.createTempFile("diagram-label", ".png", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        try {
            val original = Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888)
            original.eraseColor(Color.WHITE)
            val canvas = Canvas(original)
            val ink = Paint().apply { color = Color.BLACK }
            canvas.drawRect(240f, 120f, 320f, 180f, ink)
            canvas.drawLine(12f, 200f, 780f, 200f, ink)
            path.outputStream().use { original.compress(Bitmap.CompressFormat.PNG, 100, it) }
            original.recycle()
            val contents = path.readBytes()
            val label = DiagramLabel(path.path, 0.25f, 0.25f, 0.45f, 0.5f, "W₇")
            for (side in listOf(1568, 400)) {
                val edited = renderDiagram(path.path, listOf(label), side)
                val source = renderDiagram(path.path, emptyList(), side)
                var changed = 0
                var newInk = 0
                for (y in 0 until edited.height) for (x in 0 until edited.width) {
                    val before = source.getPixel(x, y)
                    val after = edited.getPixel(x, y)
                    if (before == after) continue
                    assertTrue(x >= edited.width * label.left && x < edited.width * label.right)
                    assertTrue(y >= edited.height * label.top && y < edited.height * label.bottom)
                    if (before == Color.WHITE && after != Color.WHITE) newInk++
                    changed++
                }
                assertTrue(changed > 300)
                assertTrue(newInk > 10)
                edited.recycle()
                source.recycle()
            }
            assertArrayEquals(contents, path.readBytes())
        } finally {
            path.delete()
        }
    }
}
