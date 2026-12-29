package com.smartcalc.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.io.Serializable
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

/** Bounds are fractions of the oriented image, independent of preview size and zoom. */
data class DiagramLabel(
    val path: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val text: String,
    val denominator: String? = null,
) : Serializable

internal fun renderDiagram(path: String, labels: List<DiagramLabel>, maxSide: Int = 1568): Bitmap {
    val source = ImageUtils.decodeFile(path, maxSide)
    if (labels.isEmpty()) return source
    try {
        val result = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (label in labels) {
            val area = RectF(label.left * source.width, label.top * source.height,
                label.right * source.width, label.bottom * source.height)
            // Use a background sample from the border; a corner on a wire should not turn the box black.
            fun pixel(x: Float, y: Float) = source.getPixel(x.toInt().coerceIn(0, source.width - 1),
                y.toInt().coerceIn(0, source.height - 1))
            val edges = listOf(pixel(area.left, area.top), pixel(area.right, area.top),
                pixel(area.left, area.bottom), pixel(area.right, area.bottom), pixel(area.centerX(), area.top))
            val background = edges.sortedBy { Color.luminance(it) }[2]
            paint.color = background or Color.BLACK
            canvas.drawRect(area, paint)
            paint.color = if (Color.luminance(paint.color) > 0.35f) Color.BLACK else Color.WHITE
            paint.textSize = 100f
            val numeratorInk = inkBounds(paint, label.text)
            val denominator = label.denominator
            if (denominator == null) {
                val scale = min(area.width() / numeratorInk.width(), area.height() / numeratorInk.height()) * 0.92f
                drawCenteredText(canvas, paint, label.text, numeratorInk, area, scale)
            } else {
                // Grow into blank space above/below a digit, stopping at wires and existing fraction bars.
                val available = fractionSpace(result, area, background)
                val mid = available.centerY()
                val gap = (available.height() * 0.055f).coerceAtLeast(1f)
                val top = RectF(available.left, available.top, available.right, mid - gap)
                val bottom = RectF(available.left, mid + gap, available.right, available.bottom)
                val denominatorInk = inkBounds(paint, denominator)
                val widest = maxOf(numeratorInk.width(), denominatorInk.width())
                val tallest = maxOf(numeratorInk.height(), denominatorInk.height())
                val scale = min(top.width() / widest, top.height() / tallest) * 0.92f
                drawCenteredText(canvas, paint, label.text, numeratorInk, top, scale)
                drawCenteredText(canvas, paint, denominator, denominatorInk, bottom, scale)
                val halfWidth = widest * scale / 2
                paint.strokeWidth = (paint.textSize / 15).coerceAtLeast(1f)
                canvas.drawLine(available.centerX() - halfWidth, mid, available.centerX() + halfWidth, mid, paint)
            }
        }
        return result
    } finally {
        source.recycle()
    }
}

private fun inkBounds(paint: Paint, text: String): Rect = Rect().apply {
    paint.getTextBounds(text, 0, text.length, this)
    if (isEmpty) set(0, -1, 1, 0)
}

private fun drawCenteredText(canvas: Canvas, paint: Paint, text: String, ink: Rect, area: RectF, scale: Float) {
    paint.textSize = 100f * scale
    canvas.drawText(text, area.centerX() - ink.exactCenterX() * scale,
        area.centerY() - ink.exactCenterY() * scale, paint)
}

private fun fractionSpace(bitmap: Bitmap, area: RectF, background: Int): RectF {
    val left = area.left.toInt().coerceAtLeast(0)
    val right = ceil(area.right).toInt().coerceAtMost(bitmap.width)
    fun blank(y: Int) = y in 0 until bitmap.height && (left until right).all { x ->
        val pixel = bitmap.getPixel(x, y)
        abs(Color.red(pixel) - Color.red(background)) < 45 && abs(Color.green(pixel) - Color.green(background)) < 45 &&
            abs(Color.blue(pixel) - Color.blue(background)) < 45
    }
    var top = area.top.toInt()
    var bottom = ceil(area.bottom).toInt()
    val extra = ceil(area.height() * 0.65f).toInt()
    for (i in 1..extra) { if (blank(top - 1)) top-- else break }
    for (i in 1..extra) { if (blank(bottom)) bottom++ else break }
    return RectF(area.left, top.toFloat(), area.right, bottom.toFloat())
}
