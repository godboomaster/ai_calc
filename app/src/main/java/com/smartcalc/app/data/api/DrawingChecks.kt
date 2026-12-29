package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.Plot
import com.smartcalc.app.data.plot.FormulaParser
import com.smartcalc.app.data.plot.PlotFormat
import com.smartcalc.app.data.plot.PlotBuilder
import com.smartcalc.app.data.plot.PlotModel
import com.smartcalc.app.data.plot.AnnotationPoint
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import javax.xml.parsers.SAXParserFactory
import kotlin.math.hypot

internal data class DrawingIssue(val index: Int, val kind: String, val reason: String, val source: String)

internal fun plotError(plot: Plot?): String? {
    val model = plot?.let { PlotBuilder.build(it) } ?: return "Проверь формулы, коэффициенты, интервалы и шкалы"
    if (model.failed > 0) return "Часть кривых не вычисляется"
    fun x(v: Double) = model.x.fraction(v)
    fun y(v: Double) = model.y.fraction(v)
    for (curve in model.curves) {
        if (curve.segments.none { line -> line.any { x(it.x) in 0.0..1.0 && y(it.y) in 0.0..1.0 } })
            return "Кривая за пределами осей"
    }
    val bad = plot.annotations.firstOrNull { !model.containsPoint(it) }
    return bad?.let { "Проверь координаты (${it.x}, ${it.y}) по формуле" }
}

private fun PlotModel.containsPoint(a: AnnotationPoint): Boolean {
    fun fx(v: Double) = x.fraction(v)
    fun fy(v: Double) = y.fraction(v)
    val px = fx(a.x)
    val py = fy(a.y)
    if (px !in -1e-8..1.00000001 || py !in -1e-8..1.00000001) return false
    if (a.x == 0.0 && a.y == 0.0 && a.label.contains("начало координат", true)) return true
    return curves.any { curve -> curve.segments.any { line ->
        line.indices.any { j ->
            val p = line[j]
            val q = line.getOrNull(j+1) ?: p
            val dx = fx(q.x) - fx(p.x)
            val dy = fy(q.y) - fy(p.y)
            val u = px - fx(p.x)
            val v = py - fy(p.y)
            val k = if (dx == 0.0 && dy == 0.0) 0.0 else ((u*dx+v*dy)/(dx*dx+dy*dy)).coerceIn(0.0,1.0)
            hypot(u-k*dx, v-k*dy) < 0.002
        }
    } }
}

internal fun Plot.checkedAnnotations(): Plot {
    if (annotations.isEmpty()) return this
    // Сначала определяем масштаб без подсказок, чтобы опечатка не растянула график.
    val base = PlotBuilder.build(copy(annotations = emptyList())) ?: return this
    val series = series.singleOrNull()
    val variable = series?.variable ?: x.variable ?: "x"
    val function = if (series?.y != null && series.x == null && series.points == null && params.isEmpty()) {
        runCatching { FormulaParser.compile(series.y, setOf(variable)) }.getOrNull()
    } else null
    val parametric = if (series?.x != null && series.y != null && params.isEmpty()) runCatching {
        val name = series.variable ?: "t"
        val fx = FormulaParser.compile(series.x,setOf(name))
        val fy = FormulaParser.compile(series.y,setOf(name))
        Triple(name,fx,fy)
    }.getOrNull() else null
    val valid = annotations.filter(base::containsPoint).mapNotNull { a ->
        if (parametric != null) {
            val (name,fx,fy) = parametric
            val raw = Regex("""(?<![\p{L}\d])${Regex.escape(name)}\s*=\s*([πpi0-9.+*/−-]+)""")
                .find(a.label)?.groupValues?.get(1)
            if (raw != null) {
                val t = runCatching { FormulaParser.compile(raw,emptySet()).eval(emptyMap()) }.getOrNull()
                if (t != null) {
                    val vars = mapOf(name to t)
                    if (!closeValue(a.x,fx.eval(vars),0.0001) || !closeValue(a.y,fy.eval(vars),0.0001))
                        return@mapNotNull null
                }
            }
        }
        if (base.curves.size > 1 && Regex("пересеч|совпад", RegexOption.IGNORE_CASE).containsMatchIn(a.label)
            && !Regex("ос[ьи]|нул|O[xуy]", RegexOption.IGNORE_CASE).containsMatchIn(a.label)) {
            val cross = base.marks.firstOrNull {
                ("Пересечение" in it.label || "Совпадение" in it.label) &&
                    hypot(base.x.fraction(it.point.x) - base.x.fraction(a.x),
                        base.y.fraction(it.point.y) - base.y.fraction(a.y)) < 0.002
            } ?: return@mapNotNull null
            return@mapNotNull AnnotationPoint(cross.point.x, cross.point.y, cross.label)
        }
        if (function == null) return@mapNotNull a
        // В подписи используем ординату именно при заданном x. Округление модели
        // не должно создавать вторую точку рядом с кривой.
        val actual = function.eval(mapOf(variable to a.x))
        val error = kotlin.math.abs(base.y.fraction(actual) - base.y.fraction(a.y))
        if (!actual.isFinite() || !error.isFinite() || error > 0.002) return@mapNotNull null
        val label = when {
            "ω→" in a.label && a.x > 0 -> "ω=" + PlotFormat.value(a.x)
            kotlin.math.abs(actual-a.y) > 0.001 && a.label.contains('=') -> a.label.substringBefore(':').substringBeforeLast('=', "")
            else -> a.label
        }
        a.copy(y = actual, label = label)
    }
    return copy(annotations = valid)
}

internal fun validSvg(source: String?): Boolean {
    if (source == null || "<!" in source || "<?" in source) return false
    return runCatching {
        var shape = false
        SAXParserFactory.newInstance().newSAXParser().parse(source.byteInputStream(), object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, name: String, attrs: Attributes) {
                when (name) {
                    "svg" -> {
                        val box = attrs.getValue("viewBox")?.trim()?.split(Regex("[,\\s]+"))?.map { it.toDouble() }
                        require(box != null && box.size == 4 && box.all(Double::isFinite) && box[2] > 0 && box[3] > 0)
                    }
                    "g", "defs", "marker", "title", "desc" -> Unit
                    "line", "polyline", "polygon", "path", "rect", "circle", "ellipse", "text" -> shape = true
                    else -> error("Недопустимый элемент")
                }
            }
        })
        shape
    }.getOrDefault(false)
}

internal fun requiredDrawings(text: String): List<String> {
    val result = mutableListOf<String>()
    val action = Regex("""(?<!\p{L})(?:постро(?:й|йте|ить|им)|нарису(?:й|йте|ем)|нарисовать|изобраз(?:и|ите|ить)|начерт(?:и|ите|ить)|состав(?:ь|ьте|ить)|воспроизвед(?:и|ите)|draw|plot(?![."\s]*[:.]))(?!\p{L})""")
    for (part in text.lowercase().split('!', '?', '\n')) {
        val match = action.find(part) ?: continue
        if (part.substring(0, match.range.first).trimEnd().substringAfterLast(' ') == "не") continue
        val target = part.substring(match.range.last + 1).take(180).substringBefore(". ")
        val types = Regex("""(?<!\p{L})(?:афчх|лачх|ачх|фчх|годограф\p{L}*)(?!\p{L})""")
            .findAll(target).map { it.value }.distinct().count()
        if (types > 0 || "график" in target || "переходную характеристику" in target || "частотные и временные характеристики" in target || match.value == "plot")
            repeat(maxOf(types, 1)) { result += "plot" }
        if ("схем" in target || "чертёж" in target || "чертеж" in target) result += "scheme"
    }
    return result.take(8)
}

/** Объединяем две координаты только при общем параметре и одинаковом интервале. */
internal fun Plot.phaseTrajectory(stepTitle: String): Plot {
    if (transfer != null || series.size != 2 ||
        !Regex("""фазов\p{L}*\s+(траектор|портрет)|phase (portrait|trajectory)""", RegexOption.IGNORE_CASE)
            .containsMatchIn(title ?: stepTitle)) return this
    val (a,b) = series
    if (series.any { it.points != null || it.x != null || it.y == null || it.log } ||
        a.variable != b.variable || a.from != b.from || a.to != b.to) return this
    val from = a.from ?: x.from ?: return this
    val to = a.to ?: x.to ?: return this
    return copy(
        x = x.copy(from = null, to = null, variable = null),
        y = y.copy(from = null, to = null),
        series = listOf(b.copy(x = a.y, label = null, variable = a.variable ?: x.variable ?: "t", from = from, to = to)),
    )
}

private val equation = Regex("""^\s*[^=()]+\(\s*([\p{L}_][\p{L}\d_]*)\s*\)\s*=\s*(.+)$""")

/** Сверяем машинную формулу и формулу легенды независимо от таблицы. */
internal fun Plot.tableConflicts(): Map<Int, String> = buildMap {
    if (transfer != null || series.size > 12) return@buildMap
    val values = PlotBuilder.evaluateParams(params)
    for ((i,s) in series.withIndex()) {
        val rows = s.points ?: continue
        if (rows.size !in 1..5000 || rows.any { it.size != 2 }) continue
        val label = s.label.orEmpty()
        val match = equation.matchEntire(label)
        val candidates = buildList {
            s.y?.let { add(it to (s.variable ?: x.variable ?: "x")) }
            match?.let { add(it.groupValues[2] to it.groupValues[1]) }
        }
        for ((source, variable) in candidates) {
            val formula = runCatching { FormulaParser.compile(source, values.keys + variable) }.getOrNull()
            val row = rows.firstOrNull { (t, v) ->
                val y = formula?.eval(values + (variable to t)) ?: return@firstOrNull true
                !y.isFinite() || kotlin.math.abs(y - v) > 1e-6 * maxOf(1.0, kotlin.math.abs(v))
            } ?: continue
            val name = label.substringBefore('=').trim().ifEmpty { "Ряд ${i+1}" }
            val actual = formula?.eval(values + (variable to row[0]))?.takeIf { it.isFinite() }
            val detail = actual?.let { "формула даёт ${PlotFormat.value(it)}" } ?: "формулу проверить не удалось"
            put(i, "$name при $variable = ${PlotFormat.value(row[0])} — в таблице ${PlotFormat.value(row[1])}, $detail. Показаны точки таблицы.")
            break
        }
    }
}

internal fun Plot.withoutConflicts(conflicts: Map<Int,String>): Plot =
    if (conflicts.isEmpty()) this else copy(series = series.mapIndexed { i,s ->
        if (i in conflicts) s.copy(y = null, label = s.label?.substringBefore('=')?.trim()) else s
    })
