package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.FormulaParser
import kotlin.math.abs

private enum class Stability(val conclusion: String) {
    STABLE("Система асимптотически устойчива"),
    UNSTABLE("Система неустойчива"),
    BOUNDARY("Система на колебательной границе устойчивости"),
}

private fun verdict(text: String): Stability? {
    val s = text.lowercase()
    return when {
        "границе устойчивости" in s || "предельно устойчива" in s -> Stability.BOUNDARY
        "неустойчива" in s || "не устойчива" in s -> Stability.UNSTABLE
        "не асимптотически" in s || "не является" in s -> null
        "система устойчива" in s || "сау устойчива" in s || "асимптотически устойчива" in s -> Stability.STABLE
        else -> null
    }
}

// Принимаем только полностью заданный числовой полином, без параметров и пропущенных членов.
private val polynomial = Regex(
    """D\(s\)=([+-]?(?:\d+(?:\.\d+)?)?)s\^([23])([+-](?:\d+(?:\.\d+)?)?s\^2)?([+-](?:\d+(?:\.\d+)?)?)s([+-]\d+(?:\.\d+)?)(?==0(?:[.$;,]|$)(?!\d)|[$;，]|[.,](?!\d)|$)""",
)

private fun characteristic(text: String): Stability? {
    val s = text.replace(Regex("""\s+"""), "").replace("−", "-").replace("{,}", ".")
        .replace("^{2}", "^2").replace("^{3}", "^3").replace("²","^2").replace("³","^3")
    val matches = polynomial.findAll(s).distinctBy { it.value }.toList()
    val m = matches.singleOrNull() ?: return null
    fun coefficient(v: String) = when (v) {
        "", "+" -> 1.0
        "-" -> -1.0
        else -> v.toDouble()
    }
    val a = coefficient(m.groupValues[1])
    val b = coefficient(m.groupValues[4])
    val c = coefficient(m.groupValues[5])
    if (a <= 0 || b <= 0 || c <= 0) return null
    val quadratic = m.groupValues[3]
    if (m.groupValues[2] == "2") return if (quadratic.isEmpty()) Stability.STABLE else null
    if (quadratic.isEmpty()) return null
    val d = coefficient(quadratic.removeSuffix("s^2"))
    if (d <= 0 || !(d*b).isFinite() || !(a*c).isFinite()) return null
    val delta = d*b - a*c
    return when {
        delta == 0.0 -> Stability.BOUNDARY
        abs(delta) < 1e-10 * (d*b + a*c) -> null
        delta > 0 -> Stability.STABLE
        else -> Stability.UNSTABLE
    }
}

private val number = Regex("""[+−-]?\d+(?:[.,]\d+)?""")
private fun singleNumber(value: String): Double? = number.matchEntire(value.trim().trim('$').trim())
    ?.value?.replace(',', '.')?.replace('−', '-')?.toDoubleOrNull()

/** Сравниваем только однозначные явные записи f(t)=… в обоих текстах.
 * Различие значений является поводом показать предупреждение, не заменять формулу. */
private fun formulaConflicts(answer: String, steps: List<StepPayload>): List<String> {
    val equation = Regex("""(?<![a-zA-Z])([a-zA-Zχ])\(t\)=([^$=;,\n]+)""")
    fun values(text: String): Map<String, List<Double>> {
        val normalized = text.replace("\\chi(t)", "χ(t)").replace("\\left", "").replace("\\right", "")
            .replace("\\cdot", "*").replace("\\,", "").replace("{,}", ".")
            .replace(" ", "").replace("{", "(").replace("}", ")")
        return equation.findAll(normalized).take(24).mapNotNull { match ->
            val (name, raw) = match.destructured
            val expression = raw.trimEnd('.').removeSuffix("1(t)").trimEnd('*')
            if (expression.length !in 1..120 || '\\' in expression) return@mapNotNull null
            val formula = try {
                FormulaParser.compile(expression, setOf("t"))
            } catch (_: FormulaParser.ParseException) {
                return@mapNotNull null
            }
            val samples = listOf(0.5, 1.0, 2.0).map { formula.eval(mapOf("t" to it)) }
            if (samples.all(Double::isFinite)) name to samples else null
        }.toMap()
    }
    val summary = values(answer)
    if (summary.isEmpty()) return emptyList()
    val finals = values(steps.takeLast(8).joinToString("\n") { it.content }).toMutableMap()
    for (step in steps) {
        val plot = step.plot ?: continue
        val name = Regex("""(?<![a-zA-Z])([a-zA-Zχ])\(t\)""").find(plot.y.label.orEmpty())?.groupValues?.get(1) ?: continue
        val line = plot.series.singleOrNull() ?: continue
        if (line.x != null || (line.variable ?: plot.x.variable) != "t") continue
        val formula = line.y ?: continue
        finals.putAll(values("$name(t)=$formula"))
    }
    return summary.keys.filter { name ->
        val a = summary.getValue(name)
        val b = finals[name] ?: return@filter false
        a.indices.all { abs(a[it]-b[it]) > 0.001 * maxOf(1.0, abs(a[it]), abs(b[it])) }
    }
}

/** Не выдаём противоречивый краткий ответ за проверенный. Сохраняем исходный текст в шагах. */
internal fun SolutionPayload.checkAnswer(): SolutionPayload {
    val last = steps.lastOrNull { it.content.isNotBlank() }?.content ?: return this
    val summary = verdict(answer)
    val final = verdict(last.takeLast(650))
    val stated = singleNumber(answer)
    val result = singleNumber(last.substringAfterLast("Ответ:", ""))
    val numericConflict = stated != null && result != null && stated != result
    val stabilityTask = "устойчивост" in problem.lowercase() &&
        !problem.contains("разомкнут", true) && !problem.contains("значени", true)
    val verified = if (stabilityTask && summary != null) {
        characteristic(problem) ?: characteristic(steps.joinToString("\n") { it.content })
    } else null
    val conflict = formulaConflicts(answer, steps).joinToString(", ") { "$it(t)" }
    val reason = when {
        verified != null && verified != summary -> verified.conclusion + ". Проверено по коэффициентам D(s)."
        verified != null -> return this
        summary != null && final != null && summary != final -> "Вывод об устойчивости расходится с последним шагом."
        conflict.isNotEmpty() -> "Значения $conflict в ответе и решении расходятся. Сверьте знак и коэффициенты."
        numericConflict -> "В последнем шаге получено $result."
        else -> return this
    }
    val corrected = verified?.conclusion ?: if (conflict.isNotEmpty())
        "Проверьте $conflict — формулы в ответе и решении расходятся."
    else "Краткий ответ расходится с решением. Проверьте последний шаг."
    return copy(answer = corrected, steps = steps + StepPayload(
        "Проверка ответа", "$reason\n\nИсходный ответ модели для сверки — $answer"))
}
