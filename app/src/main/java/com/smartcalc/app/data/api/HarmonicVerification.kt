package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.FormulaParser
import com.smartcalc.app.data.plot.PlotBuilder
import com.smartcalc.app.data.plot.PlotFormat
import com.smartcalc.app.data.plot.SignalDiagram
import kotlin.math.*

/**
 * Проверяем первую гармонику численным интегрированием за период.
 * Только для заданного синусоидального входа и аргумента графика в радианах.
 * Если есть фазовый сдвиг, усилителя и константы недостаточно.
 */
internal fun SolutionPayload.verifyHarmonics(task: String): SolutionPayload {
    val compact = task.replace(Regex("""\s+"""), "").replace("\\omega","ω").replace("\\sin","sin")
    if (!task.contains("гармоническ",true) || !Regex("""u=U\*?sin(?:ωt|\(ωt\))""").containsMatchIn(compact)) return this
    val amplitude = Regex("""U=(\d+(?:\.\d+)?)(?=[$,;]|и|$)""").findAll(compact)
        .map { it.groupValues[1].toDouble() }.distinct().singleOrNull() ?: return this
    if (amplitude <= 0 || !amplitude.isFinite()) return this
    val view = steps.singleOrNull { step -> step.plot?.series?.any {
        it.label.orEmpty().contains("приближ",true)
    } == true } ?: return this
    val plot = view.plot ?: return this
    if (plot.params.isNotEmpty()) return this
    val frequency = when (plot.x.label?.replace(" ","")) {
        "ωt","φ","θ","ωt,рад" -> 1.0
        "t","t,рад","t,с","t,s" -> Regex("""ω=(\d+(?:\.\d+)?)(?=[$,;]|на|$)""").findAll(compact)
            .map { it.groupValues[1].toDouble() }.distinct().singleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return this
        else -> return this
    }
    val exact = plot.series.singleOrNull { it.label.orEmpty().contains("точн",true) } ?: return this
    val approx = plot.series.singleOrNull { it.label.orEmpty().contains("приближ",true) } ?: return this
    if (listOf(exact,approx).any { it.x != null || it.y == null || it.points != null }) return this
    fun function(s: com.smartcalc.app.data.plot.PlotSeries): ((Double) -> Double)? {
        val name = s.variable ?: plot.x.variable ?: "x"
        val formula = runCatching { FormulaParser.compile(s.y!!, setOf(name)) }.getOrNull() ?: return null
        return { t -> formula.eval(mapOf(name to t)) }
    }
    val f = function(exact) ?: return this
    val g = function(approx) ?: return this
    val n = 2048
    var mean = 0.0
    var sine = 0.0
    var cosine = 0.0
    for (i in 0 until n) {
        val t = 2*PI*i/n
        val value = f(t/frequency)
        if (!value.isFinite()) return this
        mean += value/n
        sine += 2*value*sin(t)/n
        cosine += 2*value*cos(t)/n
    }
    val tolerance = 1e-5 * maxOf(1.0, abs(mean), abs(sine))
    if (!tolerance.isFinite() || !cosine.isFinite() || abs(cosine) > tolerance) return this
    for (i in 0..128) {
        val t = 2*PI*i/128
        if (abs(g(t/frequency) - mean - sine*sin(t)) !in 0.0..tolerance) {
            val warning = "При фазе ${PlotFormat.value(t)} формула приближения расходится с коэффициентами, вычисленными по точному сигналу."
            return copy(steps = steps.map { if (it === view) it.withFindings(listOf(warning)) else it })
        }
    }
    val gain = sine/amplitude
    if (!gain.isFinite()) return this
    val diagram = steps.singleOrNull { it.svg != null && it.title.contains("приближ",true) }
    val comparison = plot.copy(series = listOf(exact,approx), annotations = emptyList())
    val model = PlotBuilder.build(comparison) ?: return this
    if (model.failed != 0) return this
    val intersections = model.marks.filter { "Пересечение" in it.label }.joinToString { it.coordinates }
    val coefficients = "Среднее ≈ ${PlotFormat.value(mean)}, коэффициент при cos ≈ 0, при sin ≈ ${PlotFormat.value(sine)}."
    val convention = steps.any { it.content.replace(" ","").contains("a_1\\cos") }
    val projections = mapOf("a0" to mean,"a1" to cosine,"b1" to sine)
    val probes = (0..4).joinToString("\n") { i ->
        val phase = PI*i/2
        val t = phase/frequency
        fun display(v: Double) = if (abs(v) < 1e-12) "0" else PlotFormat.value(v)
        "φ = ${display(phase)} → y = ${display(f(t))}, ŷ ≈ ${display(g(t))}"
    }
    val checked = steps.map { step ->
        when {
            step === diagram -> step.copy(svg = SignalDiagram("harmonic",gain,mean).render(),
                content = "Для U = ${PlotFormat.value(amplitude)} сумматор складывает независимую постоянную составляющую и вход с усилением ${PlotFormat.value(gain)}.")
            step === view && plot.series.all { it == exact || it == approx || it.label.orEmpty().contains("постоянная составляющая",true) }
                && !task.contains("график постоянной",true) -> step.copy(plot = comparison,
                    content = "Проверка за период. $coefficients\n$probes" +
                        if (intersections.isBlank()) "" else "\nПересечения на графике — $intersections.")
            convention -> step.withFindings(projectionErrors(step.content,amplitude,projections))
            else -> step
        }
    }
    val contradiction = convention && abs(sine) > tolerance &&
        Regex("""b_?1=0(?=[;$]|$)""").containsMatchIn(answer.replace(" ",""))
    if (!contradiction) return copy(steps = checked)
    val formula = "При U = ${PlotFormat.value(amplitude)} получаем ŷ ≈ ${PlotFormat.value(mean)} + (${PlotFormat.value(gain)})·u."
    return copy(answer = "$formula $coefficients", steps = checked + StepPayload("Проверка первой гармоники",
        "Численное интегрирование точной кривой за период даёт ненулевую синусную составляющую. $coefficients\n\nИсходный ответ модели для сверки — $answer"))
}

/** В цепочке интегрирования сверяем последний вычислимый результат с проекцией. */
private fun projectionErrors(source: String, amplitude: Double, expected: Map<String,Double>): List<String> {
    val normalized = mathText(source).replace(" ","")
    return Regex("""(?<![a-zA-Z])([ab])_?([01])=([^$;\n,]+)""").findAll(normalized).take(24).mapNotNull { m ->
        val key = m.groupValues[1]+m.groupValues[2]
        val target = expected[key] ?: return@mapNotNull null
        val expr = m.groupValues[3].substringAfterLast('=').substringBefore("\\approx").trimEnd('.')
        if (expr.length !in 1..120) return@mapNotNull null
        val actual = runCatching { FormulaParser.compile(expr,setOf("U")).eval(mapOf("U" to amplitude)) }
            .getOrNull() ?: return@mapNotNull null
        if (closeValue(actual,target,0.00055)) null else
            "$key по интегрированию за период ≈ ${PlotFormat.value(target)}, в шаге получено ${PlotFormat.value(actual)}."
    }.toList()
}
