package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.FormulaParser
import kotlin.math.abs

// A deliberately small differentiable subset. Unsupported syntax leaves the model's steps intact.
private class Differential(private val input: String, private val variable: String) {
    private var pos = 0
    private data class Term(val value: String, val derivative: String)
    private fun take(c: Char): Boolean {
        if (input.getOrNull(pos) != c) return false
        pos++
        return true
    }
    private fun mul(a: String, b: String) = when {
        a == "0" || b == "0" -> "0"
        a == "1" -> b
        b == "1" -> a
        else -> "($a*$b)"
    }
    private fun negate(value: String): String {
        if (value == "0") return value
        if (value.startsWith("(-") && value.endsWith(")")) {
            return value.substring(2,value.lastIndex)
        }
        return "(-$value)"
    }
    private fun add(a: String, op: Char, b: String) = when {
        b == "0" -> a
        a == "0" -> if (op == '+') b else negate(b)
        else -> "($a$op$b)"
    }
    private fun atom(): Term {
        if (take('-')) return atom().let { Term("(-${it.value})",add("0",'-',it.derivative)) }
        if (take('(')) return sum().also { require(take(')')) }
        val start = pos
        while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '.')) pos++
        require(start < pos)
        val token = input.substring(start,pos)
        if (token in listOf("sin","cos","exp")) {
            require(take('('))
            val arg = sum()
            require(take(')'))
            val x = "(${arg.value})"
            val outer = when (token) { "sin" -> "cos$x"; "cos" -> "(-sin$x)"; else -> "exp$x" }
            return Term(token+x,mul(outer,arg.derivative))
        }
        return Term(token,if (token == variable) "1" else "0")
    }
    private fun product(): Term {
        var a = atom()
        while (pos < input.length && input[pos] in "*/") {
            val op = input[pos++]
            val b = atom()
            val top = add(mul(a.derivative,b.value), if (op == '*') '+' else '-', mul(a.value,b.derivative))
            val d = when {
                op == '*' || top == "0" -> top
                b.derivative == "0" -> "(${a.derivative}/${b.value})"
                else -> "($top/(${b.value})^2)"
            }
            a = Term("(${a.value}$op${b.value})",d)
        }
        return a
    }
    private fun sum(): Term {
        var a = product()
        while (pos < input.length && input[pos] in "+-") {
            val op = input[pos++]
            val b = product()
            a = Term("(${a.value}$op${b.value})",add(a.derivative,op,b.derivative))
        }
        return a
    }
    fun derive(): String = sum().derivative.also { require(pos == input.length && it.length <= 512) }
}

internal fun jacobianSteps(rhs: List<String>): CheckedSystem {
    val n = rhs.size
    val vars = listOf("x","u").flatMap { v -> (1..n).map { "$v$it" } }
    val names = vars.toSet()
    val formulas = rhs.map { row ->
        require(row.length <= 128)
        row.replace(Regex("""(?<=\d)(?=[xu]|sin|cos|exp|\()"""),"*")
    }
    val derivatives = formulas.map { row ->
        val f = FormulaParser.compile(row,names)
        vars.map { v ->
            val derivative = Differential(row,v).derive()
            val g = FormulaParser.compile(derivative,names)
            for (scale in listOf(0.27,0.63,-0.19)) {
                val p = vars.mapIndexed { i,key -> key to (i+1)*scale }.toMap()
                val h = 1e-5
                val x = p.getValue(v)
                val numeric = (f.eval(p+(v to x+h))-f.eval(p+(v to x-h)))/(2*h)
                val analytic = g.eval(p)
                require(analytic.isFinite() && abs(numeric-analytic) <= 1e-6*maxOf(1.0,abs(analytic)))
            }
            derivative
        }
    }
    fun tex(s: String) = s.replace("*","\\cdot ").replace(Regex("([xu])(\\d)"),"$1_$2")
        .replace(Regex("sin|cos|exp")) { "\\"+it.value }
    val steps = formulas.mapIndexed { i, row ->
        val lines = vars.mapIndexed { j,v ->
            displayMath("""\frac{\partial f_{${i+1}}}{\partial ${tex(v)}}=${tex(derivatives[i][j])}""")
        }
        StepPayload("Частные производные, строка ${i+1}",
            displayMath("f_{${i+1}}="+tex(row)) +
                (if ('/' in row) displayMath("""(p/q)'=(p'q-pq')/q^2""") else "") +
                (if ('*' in row) displayMath("""(pq)'=p'q+pq'""") else "") +
                (if ("sin" in row || "cos" in row || "exp" in row) displayMath("""(g(p))'=g'(p)p'""") else "") +
                "Остальные переменные считаем постоянными. Для отсутствующих переменных получаем ноль." +
                lines.joinToString(""))
    }
    fun matrix(start: Int) = derivatives.joinToString("\\\\","\\begin{pmatrix}","\\end{pmatrix}") { row ->
        row.drop(start).take(n).joinToString("&") { tex(it) }
    }
    val matrices = displayMath("A="+matrix(0)) + displayMath("B="+matrix(n))
    return CheckedSystem(steps + StepPayload("Матрицы A и B",
        "Каждая производная сверена центральной разностью в трёх точках. Все элементы берём при X⁰, U⁰. Знаменатели должны быть ненулевыми." +
            matrices +
            "Для фиксированной точки" + displayMath("""\delta\dot x\approx f(X^0,U^0)+A\delta x+B\delta u""") +
            "В равновесии постоянное слагаемое равно нулю."), "В опорной точке X⁰, U⁰"+matrices)
}
