package com.smartcalc.app.ui.math

// JLaTeXMath выводит необязательную высоту межстрочного интервала как текст.
private val rowGap = Regex("""(\\\\)\s*\[\s*[+-]?(?:\d+(?:\.\d*)?|\.\d+)\s*(?:mm|cm|pt|em|ex|px|in)\s*]""")

internal fun normalizeRowGaps(latex: String): String =
    if ("\\begin{" in latex) rowGap.replace(latex, "$1 ") else latex

// В JSON модель иногда экранирует разделитель строк только один раз (1\10).
// Вне матрицы и перед командами TeX одиночный слеш не трогаем.
private val matrix = Regex("""\\begin\{([pbBvV]?matrix|smallmatrix)\}([\s\S]*?)\\end\{\1\}""")
private val singleRowSlash = Regex("""(?<!\\)\\(?=[+-]?\d)""")

internal fun normalizeMatrixRows(source: String): String {
    if ("\\begin{" !in source) return source
    return matrix.replace(source) { match ->
        val body = match.groupValues[2]
        if ("\\begin{" in body || !singleRowSlash.containsMatchIn(body)) return@replace match.value
        val fixed = singleRowSlash.replace(body) { "\\\\" }
        val rows = fixed.split("\\\\")
        if (rows.any { it.isBlank() } || rows.map { row -> row.count { it == '&' } }.distinct().size != 1)
            match.value
        else match.value.replaceFirst(body, fixed)
    }
}

/** Перенос суммы матричных произведений только после полностью закрытого окружения. */
private fun matrixLines(source: String, fits: (String) -> Boolean): List<String> {
    val original = listOf(source)
    val parts = Regex("""(?<=\\end\{pmatrix\})\s*(?=\+\s*\\begin\{pmatrix\})""").split(source)
    if (parts.size !in 2..5 || parts.any { it.count { c -> c == '{' } != it.count { c -> c == '}' } ||
            it.split("\\begin{").size != it.split("\\end{").size }) return original
    return if (fits(source)) original else parts
}

/** Разрываем только верхний уровень. Дроби, пределы, скобки и окружения TeX неделимы. */
internal fun calculusLines(source: String, fits: (String) -> Boolean): List<String> {
    val original = listOf(source)
    if (source.length > 3000) return original
    val hasMatrix = matrix.containsMatchIn(source)
    if (hasMatrix) {
        if ("\\quad" !in source && "\\qquad" !in source) return matrixLines(source, fits)
        if (fits(source)) return original
    } else if (("\\int" !in source && "\\partial" !in source) ||
        "\\begin" in source || "\\\\" in source || fits(source)) return original
    val groups = mutableListOf<MutableList<String>>(mutableListOf())
    var hasAssignment = false
    var depth = 0
    var start = 0
    var i = 0
    while (i < source.length) {
        val c = source[i]
        when {
            c == '\\' -> {
                val cmd = source.substring(i+1).takeWhile(Char::isLetter)
                if (cmd == "begin") {
                    val env = matrix.matchAt(source, i) ?: return original
                    if ("\\begin{" in env.groupValues[2]) return original
                    i = env.range.last + 1
                    continue
                }
                if (depth == 0 && cmd in listOf("quad","qquad") &&
                    source.substring(start,i).trimEnd().lastOrNull() in listOf(',', ';')) {
                    if (hasMatrix && !hasAssignment) return matrixLines(source, fits)
                    hasAssignment = false
                    groups.last().add(source.substring(start,i).trim())
                    groups.add(mutableListOf())
                    start = i+cmd.length+1
                }
                i += maxOf(1,cmd.length)
            }
            c in "{([" -> depth++
            c in "})]" -> if (--depth < 0) return original
            c == '=' && depth == 0 && i > start -> {
                hasAssignment = true
                if (!hasMatrix) {
                    groups.last().add(source.substring(start,i).trim())
                    start = i
                }
            }
        }
        i++
    }
    if (depth != 0 || groups.size > 12) return original
    groups.last().add(source.substring(start).trim())
    if (groups.sumOf { it.size } > 32 || groups.any { group -> group.any(String::isBlank) }) return original
    if (hasMatrix) {
        if (!hasAssignment || groups.size == 1) return matrixLines(source, fits)
        return groups.flatten()
    }
    return buildList {
        for (terms in groups) {
            var line = terms.first()
            for (j in 1..terms.lastIndex) {
                val term = terms[j]
                val combined = "$line $term"
                // Не оставляем короткий результат вроде «= 0» на отдельной строке.
                val shortTail = j == terms.lastIndex - 1 && terms.last().length <= 8
                val candidate = if (shortTail) "$combined ${terms.last()}" else combined
                if ('=' in line && !fits(candidate)) {
                    add(line)
                    line = term
                } else line = combined
            }
            add(line)
        }
    }
}
