package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.FormulaParser

// Match a complete standalone equality only. A matrix multiplied by a scalar or by B
// must not be tested as though the matrix alone were the proposed transition.
private val explicitMatrix = Regex(
    """(?:\\Phi|Φ|\\Psi|Ψ|\\Gamma|Γ|B_d)\(([tT]|t_\{k\+1\},\s*t_k)\)\s*=\s*\\begin\{pmatrix\}([\s\S]{1,700}?)\\end\{pmatrix\}(?=\s*(?:[$,;.]|$))"""
)

internal fun LinearSystem.matrixEvidence(content: String): String? {
    val f = Transition(a)
    for (m in explicitMatrix.findAll(content.take(16000)).take(8)) {
        val gamma = !m.value.startsWith("\\Phi") && !m.value.startsWith("Φ")
        val variable = m.groupValues[1].let { if (it.length>1) "T" else it }
        val symbol = if (m.value.startsWith("Γ") || m.value.startsWith("\\Gamma")) "Γ" else "Ψ"
        val rows = m.groupValues[2].split("\\\\")
        val width = if (gamma && single) 1 else 2
        if (rows.size != 2 || rows.any { it.count { ch -> ch == '&' } != width-1 }) continue
        val cells = try {
            rows.flatMap { row -> row.split('&').map {
                val expression = mathText(it).replace(Regex("""e\^\{([^{}]+)}"""),"exp($1)")
                require(expression.length <= 128)
                FormulaParser.compile(expression,setOf(variable))
            } }
        } catch (_: Exception) { continue }
        fun evaluate(t: Double): Mat2 {
            val v = cells.map { it.eval(mapOf(variable to t)) }
            return if (width == 1) Mat2(v[0],0.0,v[1],0.0) else Mat2(v[0],v[1],v[2],v[3])
        }
        val initial = evaluate(0.0)
        if (!initial.near(f.phi(0.0) * if (gamma) 0.0 else 1.0))
            return if (gamma) "В ответе модели $symbol(0) ≠ 0." else "В ответе модели Φ(0) ≠ I."
        val slope = (evaluate(1e-6)-evaluate(-1e-6))*5e5
        if (!slope.near(if (gamma) b else a))
            return if (gamma) "В ответе модели $symbol′(0) ≠ B." else "В ответе модели Φ′(0) ≠ A."
        if (!gamma && !evaluate(1.0).near(f.phi(1.0))) return "Значение Φ(1) у модели расходится с пересчётом."
        if (gamma && runCatching { !evaluate(1.0).near(f.gamma(1.0,b)) }.getOrDefault(false))
            return "Значение $symbol(1) у модели расходится с пересчётом."
    }
    return null
}
