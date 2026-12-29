package com.smartcalc.app.data.api

import com.smartcalc.app.data.library.agent.LibraryTools

internal fun localSystem(text: String): SolutionPayload? {
    if (text.length !in 1..12000 || LibraryTools.explicitSearch(text)) return null
    return SolutionPayload(text, "", emptyList()).checkedSystems(text)
}

internal data class CheckedSystem(val steps: List<StepPayload>, val answer: String)

private val continuousScheme = Regex(
    """(?:построй(?:те)?|построить|нарисуй(?:те)?|нарисовать)\s+(?:структурную\s+)?схему\s+непрерывной\s+системы(?:\s+с\s+блоками\s+[AА]\s+и\s+[BВ])?[.!]?\s*$""",
    RegexOption.IGNORE_CASE,
)

private val numberedTask = Regex("""^\s*(\d{1,2})[.)]\s+(.+)$""")
private val differentialRow = Regex("""x_?([1-4])\s*['′]\s*=\s*([a-zA-Z0-9_()+*/.\- \t]+?)(?=;|,|\s+при\s+|\.(?!\d)|\n|$)""")
private val linearTerm = Regex("""([+-]?)(?:(\d+(?:\.\d+)?)\*?)?(x[12]|u[12]?)""")

private fun rowsOf(text: String): List<String> {
    val matches = differentialRow.findAll(text).toList()
    require(matches.size in 2..4 && matches.size == text.count { it == '′' || it == '\'' })
    return matches.mapIndexed { i,m ->
        require(m.groupValues[1].toInt() == i+1)
        m.groupValues[2].replace(Regex("""\s+"""),"").replace(Regex("""([xu])_(\d)"""),"$1$2")
    }
}

private fun readLinear(rows: List<String>): LinearSystem {
    require(rows.size == 2)
    val coeffs = rows.map { expr ->
        val terms = linearTerm.findAll(expr).toList()
        require(terms.isNotEmpty() && terms.joinToString("") { it.value } == expr)
        val values = mutableMapOf<String,Double>()
        for ((i,term) in terms.withIndex()) {
            val (sign, factor, name) = term.destructured
            require(i == 0 || sign.isNotEmpty())
            val k = factor.ifEmpty { "1" }.toDouble()
            require(k <= 100)
            values[name] = values.getOrDefault(name,0.0) + if (sign == "-") -k else k
        }
        values
    }
    fun matrix(x: String,y: String) = Mat2(coeffs[0][x] ?: 0.0,coeffs[0][y] ?: 0.0,
        coeffs[1][x] ?: 0.0,coeffs[1][y] ?: 0.0)
    val single = coeffs.none { "u1" in it || "u2" in it }
    require(single || coeffs.none { "u" in it })
    return LinearSystem(matrix("x1","x2"),matrix(if (single) "u" else "u1","u2"),single)
}

// Recompute from the user's equations, never from inferred model coefficients. Replace only
// a fully covered set: mixing corrected steps with a stale answer would be misleading.
internal fun SolutionPayload.checkedSystems(source: String): SolutionPayload? {
    if (source.length !in 1..12000 || !source.contains(Regex("['′]|гармоническ",RegexOption.IGNORE_CASE))) return null
    if (Regex("""(?i)\bT\s*=|методом|фазов|начальн\S* услови\S* заданы|оптимальн|таблиц|подставь|передаточн|управляем|наблюдаем|численн""").containsMatchIn(source)) return null
    val text = source.trim().replace('−','-').replace('·','*')
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val numbered = lines.mapNotNull { numberedTask.matchEntire(it) }
    val tasks = when {
        numbered.isEmpty() -> listOf(text)
        numbered.size > 12 -> return null
        else -> {
            if (lines.any { !numberedTask.matches(it) && !it.startsWith("Для дискретизации входы") &&
                    !it.contains("независимые задачи",true) && !it.endsWith(':') }) return null
            numbered.mapIndexed { i,m ->
                if (m.groupValues[1].toInt() != i+1) return null
                m.groupValues[2]
            }
        }
    }
    val systems = mutableMapOf<Int,LinearSystem>()
    val verified = mutableListOf<StepPayload>()
    val summary = mutableListOf<String>()
    for ((index, task) in tasks.withIndex()) {
        val id = index+1
        val lower = task.lowercase()
        val prefix = if (numbered.isEmpty()) "" else "$id. "
        val scheme = continuousScheme.find(task)
        val calculation = lower.take(scheme?.range?.first ?: lower.length)
        if (task.length > 1600 || Regex("схем|портрет|устойчив|собственн|лаплас").containsMatchIn(calculation) ||
            (scheme != null && ("линеариз" in lower || "гармоническ" in lower || Regex("""\bне(\s+надо|\s+нужно)?\s*$""").containsMatchIn(calculation))) ||
            ("график" in lower && "гармоническ" !in lower)) return null
        val part = try {
            when {
                "гармоническ" in lower -> relaySteps(task)
                "линеариз" in lower -> {
                    require(!Regex("""[XUХУ][⁰0]?\s*=\s*\(\s*[-\d]""").containsMatchIn(task))
                    require(!Regex("""[xu]_?\d+\s*=\s*[-\d]""").containsMatchIn(task))
                    jacobianSteps(rowsOf(task))
                }
                else -> {
                    val discrete = "дискретизац" in lower
                    val forced = "x(t)" in task && "y(t)" in task
                    require(discrete || forced || "переходную матриц" in lower)
                    val ref = Regex("""задачи\s+(\d+)""").find(lower)?.groupValues?.get(1)?.toInt()
                    val reverse = "замене +u на -u" in task
                    val system = if (ref == null) readLinear(rowsOf(task)) else {
                        require('′' !in task && '\'' !in task && (forced || reverse))
                        systems.getValue(ref)
                    }
                    if (reverse) require(ref != null && system.single)
                    val model = if (reverse) system.copy(b=system.b * -1.0) else system
                    systems[id] = model
                    if (forced) require(Regex("""u=exp\(t\)(?=,|\s|$)""").containsMatchIn(task) &&
                        Regex("""y=x1\+x2(?=\.(?!\d)|,|\s|$)""").containsMatchIn(task) && "произвольный x(0)" in task)
                    else require(!Regex("""[uy]\s*=|x\w*\(0\)\s*=""").containsMatchIn(task))
                    if (discrete) require(!Regex("""\bT\s*=|линейно|переменн""").containsMatchIn(task))
                    val solved = model.solve(discrete,forced,reverse,scheme != null)
                    val candidate = steps.filter { numbered.isEmpty() ||
                        it.title.startsWith(prefix) || it.title.startsWith("Задача $id.") }
                        .joinToString("\n") { it.content }
                    val warning = model.matrixEvidence(candidate)
                    if (warning == null) solved else solved.copy(steps =
                        listOf(solved.steps.first().withFindings(listOf(warning))) + solved.steps.drop(1))
                }
            }
        } catch (_: Exception) {
            return null
        }
        val begin = verified.size+1
        verified += part.steps.map { it.copy(title=prefix+it.title) }
        val range = if (begin == verified.size) "шаг $begin" else "шаги $begin–${verified.size}"
        summary += if (tasks.size == 1) part.answer.trim() else prefix + part.steps.last().title + " — " + range
    }
    if (steps.any { it.title == PARTIAL_TITLE }) {
        verified += StepPayload(PARTIAL_TITLE, "Модель не завершила ответ. Приложение пересчитало задания по исходным уравнениям.")
    }
    return copy(problem=source,steps=verified,answer="Пересчитано по условию.\n"+summary.joinToString("\n"))
}
