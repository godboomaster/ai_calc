package com.smartcalc.app.data.plot

import kotlin.math.*

/** Разные единицы требуют разных осей. Делим только явно подписанные серии. */
internal fun Plot.separateCharacteristics(): List<Plot> {
    if (transfer != null || series.isEmpty()) return listOf(this)
    val phase = Regex("""фчх|фаз|phase|φ|ϕ|град|°""")
    val magnitude = Regex("""ачх|амплитуд|magnitude|дб|db""")
    fun kind(name: String): String? {
        val text = name.lowercase()
        return when {
            "афчх" in text -> null
            phase.containsMatchIn(text) -> "ФЧХ"
            magnitude.containsMatchIn(text) -> if ("лачх" in text || "дб" in text || "db" in text) "ЛАЧХ" else "АЧХ"
            else -> null
        }
    }
    val groups = series.groupBy { kind(it.label.orEmpty()) }
    val mixed = "ФЧХ" in groups && groups.keys.any { it == "АЧХ" || it == "ЛАЧХ" }
    return groups.map { (type, lines) ->
        val chart = type ?: if (!mixed) kind(title.orEmpty()) else null
        val frequency = chart != null && lines.all { it.x == null && it.y != null }
        val lower = x.from?.toDoubleOrNull()
        val upper = x.to?.toDoubleOrNull()
        val logAxis = frequency && lower != null && lower > 0 && upper != null && upper / lower >= 100
        val db = chart == "ЛАЧХ" || (chart == "АЧХ" && y.label.orEmpty().contains("дБ", true))
        val axis = when {
            chart == "ФЧХ" -> if (Regex("""(?<![а-я])рад(?![а-я])""").containsMatchIn((lines.first().label.orEmpty()+" "+y.label.orEmpty()).lowercase())) "φ, рад" else "φ, °"
            db -> "L, дБ"
            else -> "A"
        }
        val filtered = if (!mixed) annotations else annotations.filter {
            val target = kind(it.label)
            target == null || target == type || (target != "ФЧХ" && chart != "ФЧХ")
        }
        copy(
            title = if (mixed) chart ?: lines.first().label else title,
            x = if (logAxis) x.copy(log = true) else x,
            y = if (mixed) PlotAxis(axis) else y,
            series = lines.map { line ->
                if (db && line.y != null) line.copy(y = line.y.replace(Regex("""(?<![\w])log\s*\("""), "lg(")) else line
            },
            annotations = filtered,
        )
    }.let { if (mixed || groups.size == 1) it else listOf(this) }
}

/** У годографа длинный хвост может сжать весь участок около осей до нескольких пикселей. */
internal fun PlotModel.detail(): PlotModel? {
    if (!directional || x.log || y.log) return null
    val first = curves.first().segments.first().first()
    val last = curves.first().segments.last().last()
    val distant = if (hypot(first.x, first.y) > hypot(last.x, last.y)) first else last
    val important = marks.map { it.point }.filter {
        hypot(x.fraction(it.x) - x.fraction(distant.x), y.fraction(it.y) - y.fraction(distant.y)) > 0.001
    }
    if (important.size < 2) return null
    val xmin = important.minOf { it.x }
    val xmax = important.maxOf { it.x }
    val ymin = important.minOf { it.y }
    val ymax = important.maxOf { it.y }
    val span = max(xmax-xmin, ymax-ymin)
    if (span <= 0 || span > max(x.max-x.min, y.max-y.min) * 0.35) return null
    val dx = max(xmax-xmin, span * 0.6)
    val dy = max(ymax-ymin, span * 0.38)
    val detailX = AxisRange(xmin - dx*1.15, xmax + dx*0.35, false)
    val detailY = AxisRange(ymin - dy*1.15, ymax + dy*0.55, false)
    val visible = marks.filter { it.point.x in detailX.min..detailX.max && it.point.y in detailY.min..detailY.max }
    return PlotModel(title, xLabel, yLabel, detailX, detailY, curves, failed, visible, directional)
}
