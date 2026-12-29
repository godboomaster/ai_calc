package com.smartcalc.app.data.plot

import kotlin.math.roundToInt

private val viewBox = Regex("""\bviewBox\s*=\s*['"]([^'"]+)['"]""")
private val svgLabel = Regex("""<text\b([^<>]*)>([^<>]+)</text>""")
private val size = Regex("""\bfont-size\s*=\s*['"]([0-9.]+)(?:px)?['"]""")

/** Для коротких подписей SVG ограничиваем увеличение, чтобы не сдвигать геометрию. */
internal fun readableScheme(source: String): String {
    val width = viewBox.find(source)?.groupValues?.get(1)?.trim()?.split(Regex("""[,\s]+"""))
        ?.getOrNull(2)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return source
    return svgLabel.replace(source) { tag ->
        val (attributes, text) = tag.destructured
        val old = size.find(attributes)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@replace tag.value
        if (old <= 0 || text.length > 24) return@replace tag.value
        val sign = text.trim() in listOf("−", "-", "+")
        val target = if (sign) width / 21 else width / 28
        val limit = when {
            sign -> 2.2
            text.length <= 4 -> 1.65
            else -> 1.4
        }
        val newSize = minOf(target, old * limit, 10000.0).roundToInt()
        if (newSize <= old) return@replace tag.value
        var attrs = attributes.replace(size, "font-size='$newSize'")
        if (sign && "transform=" !in attrs && "dy=" !in attrs) {
            val dy = if (text.trim() == "+") -0.14 else 0.42
            attrs += " dy='${(dy*newSize).roundToInt()}'"
        }
        val bold = if (sign && "font-weight" !in attrs) " font-weight='bold'" else ""
        "<text$attrs$bold>$text</text>"
    }
}
