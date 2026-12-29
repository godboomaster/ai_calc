package com.smartcalc.app.data.plot

import kotlin.math.*

data class PlotMark(val point: PlotPoint, val label: String, val curve: Int) {
    val coordinates get() = "(${PlotFormat.value(point.x)}; ${PlotFormat.value(point.y)})"
}

/** Ищем пересечения на тех же непрерывных отрезках, что рисует Canvas. */
internal object PlotMarks {
    private const val LIMIT = 24
    private data class Edge(val a: PlotPoint, val b: PlotPoint, val curve: Int) {
        val left = min(a.x, b.x)
        val right = max(a.x, b.x)
    }

    fun find(curves: List<PlotCurve>, x: AxisRange, y: AxisRange, annotations: List<AnnotationPoint>): List<PlotMark> {
        val marks = mutableListOf<PlotMark>()
        fun normalize(p: PlotPoint) = PlotPoint(x.fraction(p.x), y.fraction(p.y))
        fun value(axis: AxisRange, f: Double): Double {
            if (axis.log) return 10.0.pow(log10(axis.min) + f * (log10(axis.max) - log10(axis.min)))
            val v = axis.min + f * (axis.max - axis.min)
            return if (abs(v) < (axis.max - axis.min) * 1e-12) 0.0 else v
        }
        fun add(p: PlotPoint, label: String, i: Int) {
            val q = normalize(p)
            if (q.x !in -1e-9..1.000000001 || q.y !in -1e-9..1.000000001) return
            val index = marks.indexOfFirst {
                val r = normalize(it.point)
                val distance = hypot(q.x - r.x, q.y - r.y)
                distance < 1e-9 || (distance < 1e-6 && label.endsWith("по x")) || (distance < 0.0001 && (label == "Ox" || label == "Oy" || label == "Пересечение") &&
                    !curves[i].discrete && !curves[it.curve].discrete)
            }
            if (index >= 0) {
                val old = marks[index]
                val names = old.label.split(", ")
                val origin = (label == "Ox" && "Oy" in names || label == "Oy" && "Ox" in names) &&
                    !x.log && !y.log && 0.0 in x.min..x.max && 0.0 in y.min..y.max
                if (label.isNotBlank() && label !in names && old.label.length < 80)
                    marks[index] = old.copy(
                        point = if (origin) PlotPoint(0.0, 0.0) else old.point,
                        label = listOf(old.label, label).filter { it.isNotBlank() }.joinToString(", "),
                    )
            } else if (marks.size < LIMIT) marks += PlotMark(p, label, i)
        }
        annotations.forEach { a ->
            val target = normalize(PlotPoint(a.x, a.y))
            val curve = curves.indices.minByOrNull { i ->
                curves[i].segments.minOf { line -> line.minOf {
                    hypot(x.fraction(it.x) - target.x, y.fraction(it.y) - target.y)
                } }
            } ?: 0
            add(PlotPoint(a.x, a.y), a.label.take(48), curve)
        }
        val discretePoints = mutableMapOf<PlotPoint, Int>()
        curves.forEachIndexed { i, c ->
            if (c.discrete) {
                c.segments.take(LIMIT).forEach {
                    val point = it.single()
                    val other = discretePoints.put(point, i)
                    add(point, if (other != null && other != i) "Совпадение" else "", i)
                }
                return@forEachIndexed
            }
            add(c.segments.first().first(), "Начало", i)
            add(c.segments.last().last(), "Конец", i)
        }
        fun intersect(e: Edge, f: Edge, label: String) {
            val u = e.b.x - e.a.x
            val v = e.b.y - e.a.y
            val s = f.b.x - f.a.x
            val t = f.b.y - f.a.y
            val det = u * t - v * s
            if (abs(det) < 1e-16) return
            val dx = f.a.x - e.a.x
            val dy = f.a.y - e.a.y
            val k = (dx * t - dy * s) / det
            val l = (dx * v - dy * u) / det
            if (k !in -1e-9..1.000000001 || l !in -1e-9..1.000000001) return
            val first = curves[e.curve].function
            val second = curves.getOrNull(f.curve)?.function
            if (first == null || second == null) {
                add(PlotPoint(value(x, e.a.x + k*u), value(y, e.a.y + k*v)), label, e.curve)
                return
            }
            // Пересечение хорд служит только начальным приближением.
            var lo = value(x, max(e.left, f.left))
            var hi = value(x, min(e.right, f.right))
            fun difference(t: Double) = first(t) - second(t)
            val a = difference(lo)
            val b = difference(hi)
            if (a * b < 0) {
                repeat(42) {
                    val mid = lo + (hi - lo) / 2
                    if ((difference(mid) > 0) == (a > 0)) lo = mid else hi = mid
                }
            }
            val root = if (abs(difference(lo)) <= abs(difference(hi))) lo else hi
            val ordinate = if (first(root) == 0.0 || second(root) == 0.0) 0.0 else first(root)
            // Отбрасываем смену знака на разрыве и ложные пересечения хорд.
            if (abs(difference(root)) <= 1e-9 * max(1.0, abs(ordinate)) && ordinate.isFinite())
                add(PlotPoint(root, ordinate), label, e.curve)
        }
        val edges = mutableListOf<Edge>()
        curves.forEachIndexed { i, c ->
            for (segment in c.segments) {
                for (j in 1 until segment.size) {
                    val e = Edge(normalize(segment[j-1]), normalize(segment[j]), i)
                    if (e.right >= 0 && e.left <= 1) edges += e
                }
            }
        }
        if (curves.size > 1) {
            val active = mutableListOf<Edge>()
            var budget = 250_000
            for (e in edges.sortedBy { it.left }) {
                budget -= active.size
                if (budget < 0 || marks.size >= LIMIT) break
                active.removeAll { it.right < e.left }
                for (other in active) if (other.curve != e.curve) intersect(e, other, "Пересечение")
                active += e
            }
        }
        val axes = buildList {
            if (!x.log && 0.0 in x.min..x.max) add(Edge(PlotPoint(x.fraction(0.0), 0.0), PlotPoint(x.fraction(0.0), 1.0), -1) to "Oy")
            if (!y.log && 0.0 in y.min..y.max) add(Edge(PlotPoint(0.0, y.fraction(0.0)), PlotPoint(1.0, y.fraction(0.0)), -1) to "Ox")
        }
        for (e in edges) {
            if (marks.size >= LIMIT) break
            for ((axis, name) in axes) intersect(e, axis, name)
        }
        curves.forEachIndexed { i, c ->
            for (segment in c.segments) {
                for (j in 1 until segment.lastIndex) {
                    if (marks.size >= LIMIT) break
                    val p = segment[j]
                    if (c.function == null && !c.markers) {
                        val left = segment[j-1].x
                        val right = segment[j+1].x
                        if (p.x > max(left,right)) add(p, "Максимум по x", i)
                        if (p.x < min(left,right)) add(p, "Минимум по x", i)
                    }
                    val a = segment[j-1].y
                    val b = segment[j+1].y
                    when {
                        p.y > max(a,b) -> add(p, "Максимум", i)
                        p.y < min(a,b) -> add(p, "Минимум", i)
                        c.markers -> add(p, "", i)
                    }
                }
            }
        }
        return marks
    }
}
