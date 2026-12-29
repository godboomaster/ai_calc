package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.FormulaParser
import com.smartcalc.app.data.plot.PlotFormat
import kotlin.math.abs

private val fraction = Regex("""\\[dt]?frac\{([^{}]+)\}\{([^{}]+)\}""")
private val component = Regex("""^([xy])_?([1-9])\((?:t_)?(\d+(?:\.\d+)?)\)$""")

internal fun mathText(source: String): String {
    var s = source.replace("{,}", ".").replace("−","-").replace("\\cdot","*")
        .replace("\\times","*").replace("\\left","").replace("\\right","")
        .replace("\\,","").replace("\\pi","pi").replace("\\sin","sin").replace("\\cos","cos")
        .replace(Regex("""[₀-₉]""")) { (it.value.first()-'₀').toString() }
        .replace(Regex("""_\{(\d+)\}"""), "_$1")
        .replace(Regex("""(sin|cos)\s+([a-zA-Z])\b"""), "$1($2)")
    repeat(3) { s = fraction.replace(s,"(($1)/($2))") }
    return s.trim()
}

internal fun closeValue(a: Double, b: Double, tolerance: Double = 1e-7) =
    a.isFinite() && b.isFinite() && abs(a-b) <= tolerance * maxOf(1.0, abs(a),abs(b))

/** Проверяем только целые выражения. Нельзя отбрасывать неизвестный множитель или единицу. */
private fun constantValue(s: String): Double? {
    if (s.length !in 1..120 || !s.any(Char::isDigit) || Regex("""\d\s+\d|[<>=?]""").containsMatchIn(s)) return null
    return runCatching { FormulaParser.compile(s, emptySet()).eval(emptyMap()) }.getOrNull()?.takeIf { it.isFinite() }
}

internal fun StepPayload.withFindings(messages: List<String>): StepPayload {
    if (messages.isEmpty()) return this
    return copy(content = "Проверка вычислений. " + messages.distinct().take(4).joinToString("\n") + "\n\n" + content)
}

/** Значения компонент из независимо пересчитанной рекурсии, ключ — момент времени. */
internal fun StepPayload.checkEqualities(states: Map<Double,List<Double>> = emptyMap()): StepPayload {
    if ('=' !in content || title.startsWith("Проверка по рекурсии")) return this
    val warnings = mutableListOf<String>()
    val pieces = mathText(content.take(16000)).split(Regex("""[$;\n:→✓✗]|\\\\|\\Rightarrow|\\to\b"""))
    for (piece in pieces.asSequence().filter { '=' in it }.take(100)) {
        val terms = piece.trim().trimEnd('.',',').split('=').map(String::trim)
        if (terms.size !in 2..16 || terms.any { it.isEmpty() }) continue
        // Имя слева может быть символическим. Сравниваем соседние числовые части независимо.
        val values = terms.map(::constantValue)
        for (i in 1 until terms.size) {
            val left = values[i-1] ?: continue
            val right = values[i] ?: continue
            if (!closeValue(left,right,1e-5)) {
                warnings += "В равенстве «${terms[i-1]} = ${terms[i]}» слева ${PlotFormat.value(left)}, справа ${PlotFormat.value(right)}."
            }
        }
        val match = component.matchEntire(terms.first()) ?: continue
        if (match.groupValues[1] != "x") continue
        val t = match.groupValues[3].toDoubleOrNull() ?: continue
        val expected = states[t]?.getOrNull(match.groupValues[2].toInt()-1) ?: continue
        val reported = values.last() ?: continue
        if (!closeValue(expected,reported,1e-5))
            warnings += "По рекурсии ${terms.first()} = ${PlotFormat.value(expected)}, в шаге указано ${PlotFormat.value(reported)}."
    }
    return withFindings(warnings)
}
