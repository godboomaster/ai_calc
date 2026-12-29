package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.Formula
import com.smartcalc.app.data.plot.FormulaParser
import com.smartcalc.app.data.plot.PlotFormat

private fun indexed(text: String) = mathText(text).replace(Regex("""([xyu])_(\d+)"""), "$1$2")
    .replace(Regex("""\s+"""), "")

private fun compileStep(text: String, names: Set<String>): Formula? {
    if (text.length !in 1..180 || text.any { it in "=<>?" }) return null
    return runCatching { FormulaParser.compile(text,names) }.getOrNull()
}

private val definition = Regex("""(?<![\p{L}\d])([xy]\d+)\(t\)=([^$,;\n]+)""")
private fun definitions(text: String): Map<String, String> = definition.findAll(indexed(text))
    .mapNotNull { m ->
        val rhs = m.groupValues[2].substringAfterLast('=').trimEnd('.')
        if (compileStep(rhs,setOf("t")) == null) null else m.groupValues[1] to rhs
    }.toMap()

/** Независимая подстановка в систему из задания. Численные пробы не доказывают тождество. */
internal fun SolutionPayload.verifyContinuous(task: String): SolutionPayload {
    if ("\\dot" !in task || task.length > 32000) return this
    val source = indexed(task)
    fun fields(pattern: String) = Regex(pattern).findAll(source).associate { it.groupValues[1] to it.groupValues[2] }
    val rhs = fields("""\\dot(x\d+)=([^$,;]+)""")
    val outputs = fields("""(?<![a-z])(y\d+)=([^$,;]+)""")
    val initial = fields("""(x\d+)\(0\)=([+-]?[\d.]+)(?=[$,;])""")
    if (rhs.size !in 1..6 || initial.keys != rhs.keys || outputs.size > 6) return this
    val inputs = fields("""(u\d+)=([^$,;]+)""").mapValues { (_, raw) ->
        val scale = when {
            raw == "1(t)" -> "1"
            raw.endsWith("*1(t)") -> raw.removeSuffix("*1(t)")
            else -> raw
        }
        scale.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return this
    }
    val names = rhs.keys + inputs.keys + "t"
    val system = (rhs + outputs).mapValues { compileStep(it.value,names) ?: return this }
    val chart = steps.mapNotNull { it.plot }.singleOrNull { p ->
        p.series.size == rhs.size && p.series.all { it.x == null && it.y != null && it.points == null }
    } ?: return this
    val states = chart.series.associate { s ->
        val name = indexed(s.label.orEmpty()).substringBefore('(')
        if (name !in rhs || (s.variable ?: chart.x.variable) != "t" ||
            (s.from ?: chart.x.from)?.toDoubleOrNull() != 0.0) return this
        name to (compileStep(s.y!!,setOf("t")) ?: return this)
    }
    if (states.keys != rhs.keys) return this
    fun at(t: Double) = states.mapValues { it.value.eval(mapOf("t" to t)) }
    val start = at(0.0)
    val errors = mutableListOf<String>()
    for ((name,v) in initial) {
        val value = v.toDoubleOrNull() ?: return this
        if (!closeValue(start.getValue(name),value)) errors += "$name(0) расходится с условием."
    }
    val end = (chart.x.to ?: chart.series.first().to)?.toDoubleOrNull()?.takeIf { it in 0.001..1000.0 } ?: return this
    if (chart.series.any { (it.to ?: chart.x.to)?.toDoubleOrNull() != end }) return this
    val probes = (1..9).map { end*it/10 }
    val h = minOf(1e-5,end/10000)
    for (t in probes) {
        val vars = at(t) + inputs + ("t" to t)
        val before = at(t-h)
        val after = at(t+h)
        for (name in rhs.keys) {
            val derivative = (after.getValue(name)-before.getValue(name))/(2*h)
            val expected = system.getValue(name).eval(vars)
            if (!closeValue(derivative,expected,1e-5)) {
                errors += "При t = ${PlotFormat.value(t)} производная $name по графику ≈ ${PlotFormat.value(derivative)}, правая часть ≈ ${PlotFormat.value(expected)}."
                break
            }
        }
        if (errors.isNotEmpty()) break
    }
    if (errors.isNotEmpty()) return copy(steps = steps + StepPayload("Проверка уравнений",errors.joinToString("\n")))
    val checks = listOf(0.0) + probes
    fun mismatch(name: String, expression: String): String? {
        val f = compileStep(expression,setOf("t")) ?: return null
        if (name !in system) return null
        for (t in checks) {
            val values = at(t)
            val actual = f.eval(mapOf("t" to t))
            val expected = values[name] ?: system.getValue(name).eval(values + inputs + ("t" to t))
            if (!closeValue(actual,expected,1e-5))
                return "$name при t = ${PlotFormat.value(t)} по формуле даёт ${PlotFormat.value(actual)}, по системе — ${PlotFormat.value(expected)}."
        }
        return null
    }
    val checked = steps.map { step ->
        step.withFindings(definitions(step.content).mapNotNull { (name,expr) -> mismatch(name,expr) })
    }
    val summary = definitions(answer)
    val conflicts = summary.mapNotNull { (name,expr) -> mismatch(name,expr) }
    val agreed = steps.map { definitions(it.content) }.lastOrNull { formulas ->
        formulas.keys == system.keys && formulas.all { (name,expr) -> mismatch(name,expr) == null }
    }
    val result = if (conflicts.isNotEmpty() && agreed != null)
        agreed.entries.joinToString(", ") { (key,v) -> "$key(t) = ${v.replace("*","·")}" } else answer
    val note = "Проверены начальные условия и производные в ${probes.size} внутренних точках на интервале от 0 до ${PlotFormat.value(end)}." +
        if (conflicts.isEmpty()) "" else "\n" + conflicts.joinToString("\n") + "\nИсходный ответ модели — $answer"
    return copy(answer = result,steps = checked + StepPayload("Проверка уравнений состояния",note))
}
