package com.smartcalc.app.data.plot

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Схемы с фиксированной топологией. Все значения на рисунке берутся из модели. */
@Serializable
internal data class SignalDiagram(
    val kind: String,
    val gain: Double? = null,
    val offset: Double? = null,
    @SerialName("A") val matrix: List<List<Double>> = emptyList(),
    @SerialName("B") val input: List<Double> = emptyList(),
    val initial: List<Double> = emptyList(),
    val branches: List<String> = emptyList(),
    val signs: List<Int> = emptyList(),
    val quadrature: Double = 0.0,
) {
    fun render(): String = buildString {
        fun number(v: Double): String {
            require(v.isFinite())
            return PlotFormat.value(v)
        }
        fun text(x: Int, y: Int, label: String) {
            val size = minOf(24, 180 / label.length)
            append("<text x='$x' y='$y' text-anchor='middle' font-size='$size' fill='black'>$label</text>")
        }
        fun line(points: String) {
            append("<polyline points='$points' stroke='black' stroke-width='2.5' fill='none'/>")
        }
        fun arrow(x: Int, y: Int) {
            append("<polygon points='$x,$y ${x-12},${y-6} ${x-12},${y+6}' fill='black'/>")
        }
        fun box(x: Int, y: Int, w: Int, h: Int) {
            append("<rect x='$x' y='$y' width='$w' height='$h' fill='white' stroke='black' stroke-width='2'/>")
        }
        fun sum(x: Int, y: Int) {
            append("<circle cx='$x' cy='$y' r='21' fill='white' stroke='black' stroke-width='2'/>")
            text(x, y + 8, "Σ")
        }
        fun upward(x: Int, y: Int) {
            append("<polygon points='$x,$y ${x-6},${y+12} ${x+6},${y+12}' fill='black'/>")
        }
        when (kind) {
            "parallel", "harmonic" -> {
                append(BranchDiagram().parallel(this@SignalDiagram))
                return@buildString
            }
            "affine" -> {
                append("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 470 202'>")
                text(26, 57, "u")
                line("45,50 403,50")
                box(85, 22, 162, 56)
                arrow(85, 50)
                text(166, 58, "× " + number(requireNotNull(gain)))
                sum(323, 50)
                arrow(302, 50)
                arrow(403, 50)
                text(430, 57, "ŷ")
                box(85, 124, 162, 56)
                text(166, 160, number(requireNotNull(offset)))
                line("247,152 323,152 323,71")
                upward(323, 71)
            }
            "continuous", "discrete" -> {
                // Векторная задержка хранит сразу все компоненты, A задаёт все обратные связи.
                val n = input.size
                require(n in 1..4 && matrix.size == n && matrix.all { it.size == n })
                require(initial.isEmpty() || initial.size == n)
                if (n == 2 && matrix[1][0] == 0.0) {
                    append(BranchDiagram().cascade(this@SignalDiagram))
                    return@buildString
                }
                val discrete = kind == "discrete"
                val h = n * 36 + 18
                val width = maxOf(180, n * 94)
                val tap = 330 + width
                val bottom = h + 110
                append("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 ${tap+134} ${bottom+h+24}'>")
                val y = h/2 + 32
                text(35, y+8, if (discrete) "u[k]" else "u(t)")
                line("68,$y ${tap+54},$y")
                box(96, 32, 105, h)
                text(149, 24, "B")
                input.forEachIndexed { i, v -> text(149, 66+36*i, number(v)) }
                arrow(96,y)
                sum(254,y)
                arrow(233,y)
                text(342, y-17, if (discrete) "x[k+1]" else "ẋ(t)")
                box(416, y-29, 76, 58)
                arrow(416,y)
                text(454, y+8, if (discrete) "z⁻¹" else "1/s")
                arrow(tap+54,y)
                text(tap+92, y+8, if (discrete) "x[k]" else "x(t)")
                append("<circle cx='$tap' cy='$y' r='5' fill='black'/>")
                val row = bottom+h/2
                line("$tap,$y $tap,$row 254,$row 254,${y+21}")
                upward(254,y+21)
                box(290,bottom,width,h)
                text(290+width/2,bottom-10,"A")
                append("<polygon points='${290+width},$row ${302+width},${row-6} ${302+width},${row+6}'/>")
                matrix.forEachIndexed { i, coefficients ->
                    coefficients.forEachIndexed { j, v ->
                        text(290+(2*j+1)*width/(2*n), bottom+34+36*i, number(v))
                    }
                }
                if (initial.isNotEmpty()) {
                    text(125,bottom-10,if (discrete) "x[0]" else "x(0)")
                    initial.forEachIndexed { i, v -> text(125,bottom+34+36*i,number(v)) }
                }
            }
            else -> error("Неизвестная топология")
        }
        append("</svg>")
    }
}
