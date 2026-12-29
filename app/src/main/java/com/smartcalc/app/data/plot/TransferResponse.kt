package com.smartcalc.app.data.plot

import kotlin.math.*

/** Коэффициенты идут от старшей степени к свободному члену. */
internal object TransferResponse {
    private data class Complex(val re: Double, val im: Double) {
        val magnitude get() = hypot(re, im)
        val phase get() = atan2(im, re)
    }

    private fun evaluate(coefficients: List<Double>, w: Double) =
        coefficients.fold(Complex(0.0, 0.0)) { z, a -> Complex(a - w * z.im, w * z.re) }

    private fun corners(p: List<Double>) = p.reversed().withIndex().filter { it.value != 0.0 }
        .zipWithNext { a, b -> abs(a.value / b.value).pow(1.0 / (b.index - a.index)) }

    /** Точные частоты излома для интеграторов и звеньев первого и второго порядка. */
    private fun factors(p: List<Double>): List<Double>? {
        val q = p.dropLastWhile { it == 0.0 }
        return when (q.size) {
            1 -> emptyList()
            2 -> listOf(abs(q[1] / q[0]))
            3 -> {
                val (a, b, c) = q
                val disc = b*b - 4*a*c
                if (disc < 0) List(2) { sqrt(abs(c/a)) }
                else {
                    val large = (abs(b) + sqrt(disc)) / (2*abs(a))
                    listOf(large, abs(c/a) / large)
                }
            }
            else -> null
        }
    }

    private fun asymptote(p: List<Double>, factors: List<Double>, w: Double): Double =
        log10(abs(p.first())) + (p.lastIndex - factors.size)*log10(w) + factors.sumOf { log10(max(it, w)) }

    fun expand(plot: Plot, transfer: Transfer): Plot {
        val chart = transfer.chart
        val n = if (chart == "mikhailov") listOf(1.0) else transfer.numerator
        val d = transfer.denominator
        require(listOf(n, d).all { p -> p.size in 1..17 && p.first() != 0.0 && p.all(Double::isFinite) })
        require(plot.series.isEmpty() && transfer.frequencies.size <= 32)
        val title = when (chart) {
            "magnitude" -> "АЧХ"
            "phase" -> "ФЧХ"
            "bode" -> "ЛАЧХ"
            "polar" -> "АФЧХ"
            "nyquist" -> "Найквист"
            "mikhailov" -> "Михайлов"
            "step" -> return step(plot, transfer)
            else -> throw IllegalArgumentException("Неизвестный тип характеристики")
        }
        val complex = chart in setOf("polar", "nyquist", "mikhailov")
        val nf = factors(n)
        val df = factors(d)
        val breaks = ((nf ?: corners(n)) + (df ?: corners(d))).filter { it.isFinite() && it > 0 }
        val lo = transfer.from ?: if (complex && (chart == "mikhailov" || d.last() != 0.0)) 0.0
            else (breaks.minOrNull() ?: 1.0) / 100
        val hi = transfer.to ?: (breaks.maxOrNull() ?: 1.0) * (if (chart == "mikhailov") 2 else 100)
        require(lo >= 0 && hi > lo && hi.isFinite() && (lo > 0 || chart != "bode"))
        val start = if (lo > 0) lo else min(hi / 1e5, (breaks.minOrNull() ?: hi) / 1000)
        val requested = transfer.frequencies
        require(requested.all { it in lo..hi })
        val grid = (0..600).map { exp(ln(start) + (ln(hi) - ln(start)) * it / 600) }
        val frequencies = (grid.filter { it > lo && it < hi } + lo + hi + requested +
            breaks.filter { it in lo..hi }).distinct().sorted()
        val marks = plot.annotations.toMutableList()
        if (chart == "nyquist") marks += AnnotationPoint(-1.0, 0.0, "Критическая")
        var previous = 0.0
        val points = frequencies.mapIndexed { i, w ->
            val a = evaluate(n, w)
            val b = evaluate(d, w)
            require(chart == "mikhailov" || b.magnitude > 0)
            val gain = a.magnitude / b.magnitude
            var phase = a.phase - b.phase
            if (i > 0) phase -= 2 * PI * round((phase - previous) / (2 * PI))
            previous = phase
            val point = when (chart) {
                "mikhailov" -> listOf(b.re, b.im)
                "polar", "nyquist" -> listOf(
                    (a.re * b.re + a.im * b.im) / b.magnitude.pow(2),
                    (a.im * b.re - a.re * b.im) / b.magnitude.pow(2),
                )
                "phase" -> listOf(w, Math.toDegrees(phase))
                "bode" -> listOf(w, 20 * log10(gain))
                else -> listOf(w, gain)
            }
            require(point.all(Double::isFinite))
            if (w in requested || (complex && (w == lo || w == hi))) {
                marks += AnnotationPoint(point[0], point[1], "ω=" + PlotFormat.value(w))
            }
            point
        }
        val yTitle = when (chart) {
            "phase" -> "φ, °"
            "bode" -> "L, дБ"
            "magnitude" -> "A"
            else -> "Im"
        }
        val series = if (chart == "bode" && nf != null && df != null) {
            val approximation = (listOf(lo, hi) + breaks.filter { it in lo..hi }).distinct().sorted().map { w ->
                listOf(w, 20 * (asymptote(n, nf, w) - asymptote(d, df, w)))
            }
            listOf(PlotSeries(label = "ЛАЧХ", points = points), PlotSeries(label = "Асимптота", points = approximation))
        } else listOf(PlotSeries(points = points))
        return plot.copy(title = plot.title ?: title,
            x = if (complex) PlotAxis("Re") else PlotAxis("ω, рад/с", from = "$lo", to = "$hi", log = lo > 0),
            y = PlotAxis(yTitle), series = series, annotations = marks)
    }

    /** Переходная характеристика в управляемой канонической форме, единичное воздействие. */
    private fun step(plot: Plot, t: Transfer): Plot {
        val order = t.denominator.lastIndex
        require(t.numerator.size <= order + 1 && (t.from ?: 0.0) == 0.0)
        val scale = t.denominator.first()
        val a = t.denominator.reversed().map { it / scale }
        val b = t.numerator.reversed().map { it / scale }
        val direct = b.getOrElse(order) { 0.0 }
        val times = corners(t.denominator)
        val end = t.to ?: 8 / (times.minOrNull() ?: 1.0)
        require(end.isFinite() && end > 0)
        val subdivisions = ceil(end * (times.maxOrNull() ?: 1.0) / 60).coerceAtLeast(1.0).toInt()
        require(subdivisions <= 100)
        val h = end / (600 * subdivisions)
        val state = DoubleArray(order)
        fun derivative(x: DoubleArray) = DoubleArray(order) { j ->
            if (j + 1 < order) x[j + 1] else 1 - x.indices.sumOf { a[it] * x[it] }
        }
        fun offset(k: DoubleArray, dt: Double) = DoubleArray(order) { state[it] + dt * k[it] }
        val points = (0..600).map { i ->
            val y = direct + state.indices.sumOf { (b.getOrElse(it) { 0.0 } - direct * a[it]) * state[it] }
            require(y.isFinite())
            repeat(subdivisions) {
                val k1 = derivative(state)
                val k2 = derivative(offset(k1, h / 2))
                val k3 = derivative(offset(k2, h / 2))
                val k4 = derivative(offset(k3, h))
                for (j in state.indices) state[j] += h * (k1[j] + 2*k2[j] + 2*k3[j] + k4[j]) / 6
            }
            listOf(end * i / 600, y)
        }
        val series = mutableListOf(PlotSeries(points = points))
        val marks = plot.annotations.toMutableList()
        // Для первого и второго порядка положительность нормированных коэффициентов
        // достаточна для устойчивости. Для остальных не объявляем предел без проверки.
        if (order in 1..2 && a.all { it > 0 }) {
            val steady = b.first() / a.first()
            if (steady.isFinite()) {
                series += PlotSeries(label = "h(∞) = " + PlotFormat.value(steady),
                    points = listOf(listOf(0.0, steady), listOf(end, steady)))
                if (steady != 0.0) {
                    val peak = points.maxBy { it[1] / steady }
                    val overshoot = (peak[1] / steady - 1) * 100
                    if (overshoot > 0.01) marks += AnnotationPoint(peak[0], peak[1], "σ ≈ ${PlotFormat.value(overshoot)}%")
                }
            }
        }
        return plot.copy(title = plot.title ?: "Переходная характеристика", x = PlotAxis("t, с"),
            y = PlotAxis("h(t)"), series = series, annotations = marks)
    }
}
