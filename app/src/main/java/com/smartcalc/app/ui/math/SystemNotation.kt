package com.smartcalc.app.ui.math

/** Only the view uses TeX. Search, editing and numerical checks keep the original equations. */
internal object SystemNotation {
    private val row = Regex(
        """(?<![\p{L}\d])x_?([1-4])\s*['′]\s*=\s*([a-zA-Z0-9_()+*/^·−\- \t.]{1,300}?)(?=;|\.(?!\d)|\s+при\s+|\n|$)"""
    )
    private val separator = Regex("""\s*;\s*|\s*\n\s*""")
    private val variable = Regex("""([xu])_?(\d+)""")
    private val function = Regex("""sin|cos|exp""")

    data class System(val range: IntRange, val latex: String)

    fun find(text: String): System? {
        if (('′' !in text && '\'' !in text) || '$' in text || '\\' in text) return null
        val rows = row.findAll(text).take(5).toList()
        if (rows.size !in 2..4 || rows.size != text.count { it == '′' || it == '\'' }) return null
        val lines = rows.mapIndexed { i, match ->
            if (match.groupValues[1].toInt() != i + 1) return null
            if (i > 0 && !separator.matches(text.substring(rows[i-1].range.last + 1, match.range.first))) return null
            val rhs = match.groupValues[2].trim().replace('−', '-')
            if (rhs.isEmpty() || rhs.last() in "+-*/^·" || rhs.count { it == '(' } != rhs.count { it == ')' }) return null
            val indexed = variable.replace(rhs) { it.groupValues[1] + "_{" + it.groupValues[2] + "}" }
            val tex = function.replace(indexed) { "\\" + it.value + " " }
                .replace("*", "\\cdot ").replace("·", "\\cdot ")
            "\\dot{x}_{${i + 1}} = $tex"
        }
        val latex = "\\left\\{\\begin{array}{l}" + lines.joinToString("\\\\") + "\\end{array}\\right."
        return System(rows.first().range.first..rows.last().range.last, latex)
    }
}
