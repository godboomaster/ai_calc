package com.smartcalc.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.max

/** OCR symbol boxes in equations can cut off a digit or extend into the following letter.
 * Snap a recognized run to the printed glyphs before using it as an eraser. */
internal fun numberInkBounds(bitmap: Bitmap, estimate: Rect, number: String): Rect? {
    val pad = max(5, estimate.height() * 2 / 3)
    val window = Rect(estimate).apply { inset(-pad, -pad); intersect(0, 0, bitmap.width, bitmap.height) }
    val w = window.width()
    val h = window.height()
    if (w <= 0 || h <= 0 || w.toLong() * h > 250_000) return null
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, window.left, window.top, w, h)
    fun luma(p: Int) = (Color.red(p) * 3 + Color.green(p) * 6 + Color.blue(p)) / 10
    val background = listOf(pixels.first(), pixels[w - 1], pixels[pixels.size - w], pixels.last(),
        pixels[w / 2]).map(::luma).sorted()[2]
    val ink = BooleanArray(pixels.size) { abs(luma(pixels[it]) - background) > 67 }
    val glyphs = inkComponents(ink, w, h).filter {
        it.height() <= estimate.height() * 1.6f && it.width() <= estimate.height() * 1.4f
    }.sortedBy { it.left }
    val local = Rect(estimate).apply { offset(-window.left, -window.top) }
    var best: Rect? = null
    var bestScore = Float.POSITIVE_INFINITY
    for (run in glyphs.windowed(number.length)) {
        val area = Rect(run.first()).apply { run.drop(1).forEach(::union) }
        val dx = abs(area.exactCenterX() - local.exactCenterX())
        val dy = abs(area.exactCenterY() - local.exactCenterY())
        if (dx > pad || dy > pad || area.height() < local.height() * 0.45f) continue
        val shapes = run.mapIndexed { index, box ->
            val mask = glyphMask(box) { x, y -> ink[y * w + x] }
            digitShapes.getValue(number[index]).minOf { sample -> mask.difference(sample) }
        }
        val shapeError = shapes.average().toFloat()
        val distance = (dx + dy + 0.35f * abs(area.width() - local.width())) / local.height()
        val score = shapeError + 0.12f * distance
        if (shapeError < 0.40f && score < bestScore) {
            bestScore = score
            best = area
        }
    }
    return best?.apply {
        offset(window.left, window.top)
        inset(-1, -1)
        intersect(0, 0, bitmap.width, bitmap.height)
    }
}

private fun inkComponents(ink: BooleanArray, width: Int, height: Int): List<Rect> {
    val remaining = ink.copyOf()
    val queue = IntArray(ink.size)
    return buildList {
        for (i in remaining.indices) {
            if (!remaining[i]) continue
            var read = 0
            var count = 1
            queue[0] = i
            remaining[i] = false
            val box = Rect(i % width, i / width, i % width + 1, i / width + 1)
            while (read < count) {
                val pos = queue[read++]
                val x = pos % width
                val y = pos / width
                box.union(x, y, x + 1, y + 1)
                for (yy in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
                    for (xx in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                        val next = yy * width + xx
                        if (remaining[next]) {
                            remaining[next] = false
                            queue[count++] = next
                        }
                    }
                }
            }
            // Wires and long fraction bars continue outside the search window.
            if (box.left > 0 && box.top > 0 && box.right < width && box.bottom < height) add(box)
        }
    }
}

private const val MASK_WIDTH = 12
private const val MASK_HEIGHT = 16

private inline fun glyphMask(box: Rect, isInk: (Int, Int) -> Boolean): IntArray =
    IntArray(MASK_HEIGHT) { y ->
        var row = 0
        for (x in 0 until MASK_WIDTH) {
            val px = box.left + (2 * x + 1) * box.width() / (2 * MASK_WIDTH)
            val py = box.top + (2 * y + 1) * box.height() / (2 * MASK_HEIGHT)
            if (isInk(px, py)) row = row or (1 shl x)
        }
        row
    }

private fun IntArray.difference(other: IntArray): Float =
    indices.sumOf { Integer.bitCount(this[it] xor other[it]) }.toFloat() / (MASK_WIDTH * MASK_HEIGHT)

private val digitShapes by lazy {
    val bitmap = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 48f; color = Color.BLACK }
        "0123456789.,".associateWith { digit ->
            listOf(Typeface.DEFAULT, Typeface.SERIF, Typeface.DEFAULT_BOLD).map { font ->
                bitmap.eraseColor(Color.WHITE)
                paint.typeface = font
                canvas.drawText(digit.toString(), 10f, 58f, paint)
                val box = Rect()
                for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                    if (Color.red(bitmap.getPixel(x, y)) < 178) box.union(x, y, x + 1, y + 1)
                }
                glyphMask(box) { x, y -> Color.red(bitmap.getPixel(x, y)) < 178 }
            }
        }
    } finally {
        bitmap.recycle()
    }
}
