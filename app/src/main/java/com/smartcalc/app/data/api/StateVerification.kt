package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.FormulaParser
import com.smartcalc.app.data.plot.PlotFormat
import com.smartcalc.app.data.plot.SignalDiagram
import kotlin.math.abs

// Узкий резервный формат для присланного вручную SVG. Берём A, B и x[0] из
// исходного задания, а не восстанавливаем произвольную матрицу по одной траектории.
private const val MATRIX = """\\begin\{pmatrix\}([^{}]+)\\end\{pmatrix\}"""
private val stateEquation = Regex(
    """x\(t_\{k\+1\}\)=$MATRIX""" +
        """x\(t_k\)\+([a-zA-Z0-9.]*?)$MATRIX""" +
        """u\(t_k\)(?:\+$MATRIX""" + """w\(t_k\))?(?=[$.,;]|$)"""
)
private val initialState = Regex("""x\(t_0\)=$MATRIX""")
private val assignment = Regex("""(?<![\p{L}\d_])([a-zA-Z])=([+-]?\d+(?:\.\d+)?)(?=[$,;]|$)""")

private fun discreteModel(source: String): SignalDiagram? {
    val task = source.replace(Regex("""\s+"""), "").replace("{,}", ".").replace("−", "-")
    val equation = stateEquation.findAll(task).singleOrNull() ?: return null
    if (!Regex("""u\(t\)=1(?:\(t\))?(?=[$,;]|$)""").containsMatchIn(task)) return null
    if (equation.groupValues[4].isNotEmpty() && !Regex("""w\(t_k\)=0(?=[$,;]|$)""").containsMatchIn(task)) return null
    val start = initialState.findAll(task).singleOrNull() ?: return null
    val params = assignment.findAll(task).map { it.groupValues[1] to it.groupValues[2].toDouble() }.distinct().toList()
    val values = params.toMap()
    if (params.size != values.size) return null
    fun scalar(s: String): Double {
        require(s.length in 1..100)
        return FormulaParser.compile(s,values.keys).eval(values).also { require(it.isFinite()) }
    }
    fun rows(s: String) = s.split("\\\\").also { require(it.size in 1..4) }
    return runCatching {
        val a = rows(equation.groupValues[1]).map { row -> row.split('&').map(::scalar) }
        val scale = scalar(equation.groupValues[2].ifEmpty { "1" })
        val b = rows(equation.groupValues[3]).map { scalar(it)*scale }
        val initial = rows(start.groupValues[1]).map(::scalar)
        require(b.size == initial.size && a.size == b.size && a.all { it.size == b.size })
        SignalDiagram("discrete", matrix = a, input = b, initial = initial)
    }.getOrNull()
}

internal fun SolutionPayload.verifyState(task: String): SolutionPayload {
    val plot = steps.mapNotNull { it.plot }.singleOrNull { graph ->
        graph.series.isNotEmpty() && graph.series.all { it.points != null && it.connect == false }
    } ?: return this
    val model = discreteModel(task) ?: return this
    val rows = plot.series.map { it.points.orEmpty() }
    val count = rows.first().size
    if (count !in 2..5000 || rows.size != model.input.size ||
        rows.any { it.size != count || it.any { pair -> pair.size != 2 || !pair.all(Double::isFinite) } }) return this
    val times = rows.first().map { it.first() }
    if (times.first() != 0.0 || times.zipWithNext().any { (a,b) -> b <= a } ||
        rows.any { row -> row.map { it.first() } != times }) return this
    var state = model.initial
    val shared = mutableListOf<String>()
    val verifiedStates = mutableMapOf<Double,List<Double>>()
    val transitions = mutableListOf<String>()
    val differences = mutableListOf<Pair<Int,Int>>()
    for (k in times.indices) {
        if (state.any { !it.isFinite() }) return this
        for (i in state.indices) if (!closeValue(state[i],rows[i][k][1])) differences += k to i
        verifiedStates[times[k]] = state
        if (k < 4) transitions += "x(${PlotFormat.value(times[k])}) = " +
            state.joinToString("; ", "(", ")") { PlotFormat.value(it) }
        if (state.size > 1 && state.distinct().size == 1 && shared.size < 8)
            shared += "(${PlotFormat.value(times[k])}; ${PlotFormat.value(state.first())})"
        if (k < times.lastIndex) state = model.advance(state)
    }
    val samples = verifiedStates.values.toList()
    val repair = differences.isNotEmpty()
    if (repair && !fullGrid(task,times,plot.series.map { it.label })) {
        return copy(steps = steps + StepPayload("Проверка таблицы",
            "При k = ${differences.first().first} значения графика расходятся с уравнением состояния. Проверьте отсчёты и порядок серий."))
    }
    val form = model.closedForm()
    val table = if (repair) buildString {
        appendLine("| t | " + rows.indices.joinToString(" | ") { "x${it+1}" } + " |")
        appendLine("| --- |" + " --- |".repeat(rows.size))
        times.forEachIndexed { k,t ->
            appendLine("| ${numberText(t)} | " + samples[k].joinToString(" | ") { numberText(it) } + " |")
        }
    } else ""
    val explanation = if (repair) {
        val (k,i) = differences.first()
        "Пересчитано по условию. Первое расхождение при k = $k. Модель дала x${i+1} = ${PlotFormat.value(rows[i][k][1])}, верно ${PlotFormat.value(samples[k][i])}. Исправлено значений — ${differences.size}."
    } else ""
    val final = "x(${PlotFormat.value(times.last())}) = " + state.joinToString("; ", "(", ")") { PlotFormat.value(it) }
    val matches = if (shared.isEmpty()) "" else "Совпадение отсчётов — " + shared.joinToString(", ") + "."
    val diagram = steps.singleOrNull { it.svg != null && "схем" in it.title.lowercase() }
    val denial = Regex("""Совпадающих (?:отсчётов|точек)[^.\n]*нет[^.\n]*\.""", RegexOption.IGNORE_CASE)
    val checked = steps.map { step ->
        val sequence = step.checkSequence(samples)
        val reviewed = sequence.checkEqualities(verifiedStates)
        when {
            step === diagram -> step.copy(svg = model.render(), content =
                if (state.size == 2 && model.matrix[1][0] == 0.0)
                    "Каждая задержка хранит одну компоненту. Коэффициенты на ветвях получены из A и B."
                else "Векторная задержка хранит ${state.size} компонент. Матрица A задаёт обратные связи, B — вклад входа.")
            repair && step.plot === plot -> step.copy(content = "$explanation $matches", plot = plot.copy(
                annotations = emptyList(), y = plot.y.copy(from = null,to = null),
                series = plot.series.mapIndexed { i,line -> line.copy(y = null, label = line.label?.substringBefore('='),
                    points = times.indices.map { k -> listOf(times[k],samples[k][i]) }) }))
            repair && step.content.contains("|") && step.content.contains("---") &&
                rows.indices.all { i -> "x${i+1}" in mathText(step.content).replace("_","") } ->
                step.copy(content = "Таблица по уравнению состояния.\n\n$table")
            repair && sequence != step && step.plot == null && step.svg == null -> {
                val proof = if ("проверк" in step.title.lowercase()) {
                    model.calculation(samples[count-2],count-2)
                } else listOfNotNull(model.calculation(model.initial,0),form).joinToString("\n\n")
                step.copy(content = "$explanation\n\n$proof")
            }
            matches.isNotEmpty() -> reviewed.copy(content = denial.replace(reviewed.content, matches))
            else -> reviewed
        }
    }
    val summary = Regex("""x\(([\d.]+)\)=\(([^()]+)\)""").find(answer.replace("{,}", ".")
        .replace("\\ ", "").replace(" ", "").replace("−","-"))
    val given = summary?.groupValues?.get(2)?.split(';')?.map { it.toDoubleOrNull() }
    val conflict = repair || summary?.groupValues?.get(1)?.toDoubleOrNull() == times.last() &&
        given?.size == state.size && given.all { it != null } && state.indices.any { abs(given[it]!!-state[it]) > 1e-6 }
    val note = "Проверены все ${count*state.size} значений по уравнению состояния. $final. $matches\n" +
        transitions.joinToString("\n") +
        if (conflict) "\n\nИсходный ответ модели расходится с расчётом — $answer" else ""
    return copy(answer = if (conflict) listOfNotNull(form,final,matches).joinToString("\n") else answer,
        steps = checked + StepPayload("Проверка по рекурсии", note))
}

/** Сверяем именованные компоненты ответа с начальными условиями и с кривыми. */
internal fun SolutionPayload.checkInitialValues(task: String): SolutionPayload {
    fun normalize(text: String) = text.replace(Regex("""[₀-₉]""")) { (it.value.first() - '₀').toString() }
        .replace(Regex("""_\{?(\d+)\}?"""), "$1").replace("−","-").replace("{,}",".")
        .replace("\\sin","sin").replace("\\cos","cos").replace("\\cdot","*")
        .replace(Regex("""\b(sin|cos)\s+t\b"""), "$1(t)").replace(" ", "")
    val given = Regex("""\b([xy]\d+)\(0\)=([+-]?\d+(?:\.\d+)?)(?=[$;,]|$)""")
        .findAll(normalize(task)).map { it.groupValues[1] to it.groupValues[2].toDouble() }.toMap()
    if (given.isEmpty()) return this
    val formulas = Regex("""([xy]\d+)\(t\)=([^,;$\n=]{1,150})(?=[,;$\n]|$)""")
        .findAll(normalize(answer)).associate { it.groupValues[1] to it.groupValues[2] }
    fun value(s: String) = runCatching {
        FormulaParser.compile(s,setOf("t")).eval(mapOf("t" to 0.0))
    }.getOrNull()?.takeIf(Double::isFinite)
    val curves = steps.flatMap { it.plot?.series.orEmpty() }.filter {
        it.x == null && it.y != null && it.points == null && it.variable == "t"
    }
    val errors = given.mapNotNull { (name, initial) ->
        val curve = curves.singleOrNull { normalize(it.label.orEmpty()) == "$name(t)" } ?: return@mapNotNull null
        val plotted = value(curve.y!!) ?: return@mapNotNull null
        val stated = value(formulas[name] ?: return@mapNotNull null) ?: return@mapNotNull null
        val tolerance = 1e-7 * maxOf(1.0, abs(initial))
        if (abs(plotted-initial) > tolerance || abs(stated-initial) <= tolerance) return@mapNotNull null
        "${curve.label?.substringBefore('(')}(0) по условию и графику равно ${PlotFormat.value(initial)}, в ответе получается ${PlotFormat.value(stated)}."
    }
    if (errors.isEmpty()) return this
    return copy(answer = "Краткий ответ противоречит начальным условиям. " + errors.joinToString(" "),
        steps = steps + StepPayload("Проверка начальных условий",
            errors.joinToString("\n") + "\n\nИсходный ответ модели для сверки — $answer"))
}

/** Разрешаем замену таблицы только при однозначных именах рядов и полной сетке из условия. */
private fun fullGrid(task: String, times: List<Double>, labels: List<String?>): Boolean {
    val compact = task.replace(Regex("""\s+"""),"").replace("{,}",".")
    val period = assignment.findAll(compact).filter { it.groupValues[1] == "T" }
        .map { it.groupValues[2].toDouble() }.distinct().singleOrNull() ?: return false
    val end = Regex("""t\\in\[0[,;]([\d.]+)]""").findAll(compact).singleOrNull()
        ?.groupValues?.get(1)?.toDoubleOrNull() ?: return false
    return period > 0 && times.size <= 100 && closeValue(times.last(),end) &&
        times.indices.all { closeValue(times[it], it*period) } &&
        labels.indices.all { i ->
            val label = mathText(labels[i].orEmpty()).substringBefore('(').substringBefore('[').trim().replace("_","")
            label == "x${i+1}"
        }
}

private fun SignalDiagram.advance(x: List<Double>) = matrix.mapIndexed { i,row ->
    input[i] + row.indices.sumOf { j -> row[j]*x[j] }
}

private fun numberText(v: Double) = java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString().replace("-","−")

/** При постоянной второй разности решение точно квадратично. Проверяем A·Δ²x = Δ²x. */
private fun SignalDiagram.closedForm(): String? {
    val next = advance(initial)
    val third = advance(next)
    val delta = initial.indices.map { next[it]-initial[it] }
    val second = initial.indices.map { third[it]-next[it]-delta[it] }
    if (matrix.indices.any { i ->
            !second[i].isFinite() || matrix.indices.sumOf { j -> matrix[i][j]*second[j] } != second[i]
        }) return null
    return initial.indices.joinToString("\n") { i ->
        val quadratic = second[i]/2
        val linear = delta[i]-quadratic
        fun term(value: Double, suffix: String) = if (value == 0.0) "" else
            (if (value < 0) " − " else " + ") + (if (abs(value) == 1.0) "" else numberText(abs(value))+"·") + suffix
        "x${i+1}[k] = " + numberText(initial[i]) + term(linear,"k") + term(quadratic,"k²")
    }
}

private fun SignalDiagram.calculation(x: List<Double>, k: Int): String {
    val next = advance(x)
    return matrix.indices.joinToString("\n") { i ->
        val terms = matrix[i].indices.filter { matrix[i][it] != 0.0 }.map { j ->
            "${numberText(matrix[i][j])}·(${numberText(x[j])})"
        } + "(${numberText(input[i])})"
        "x${i+1}[${k+1}] = ${terms.joinToString(" + ")} = ${numberText(next[i])}"
    }
}

private fun StepPayload.checkSequence(samples: List<List<Double>>): StepPayload {
    val pattern = Regex("""x_?([1-9])\((?:t_?k|k)\)\s*=\s*([^$,;\n=]+)""")
    val findings = pattern.findAll(mathText(content)).take(24).mapNotNull { match ->
        val i = match.groupValues[1].toInt()-1
        val expression = match.groupValues[2].trim().trimEnd('.')
        if (expression.length !in 1..128 || i !in samples.first().indices) return@mapNotNull null
        val f = runCatching { FormulaParser.compile(expression,setOf("k")) }.getOrNull() ?: return@mapNotNull null
        val k = samples.indices.firstOrNull { !closeValue(f.eval(mapOf("k" to it.toDouble())),samples[it][i]) }
            ?: return@mapNotNull null
        "Формула x${i+1} расходится с рекурсией при k = $k. Ожидается ${PlotFormat.value(samples[k][i])}."
    }.toList()
    return withFindings(findings)
}
