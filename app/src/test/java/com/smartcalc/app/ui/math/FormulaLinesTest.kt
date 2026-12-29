package com.smartcalc.app.ui.math

import org.junit.Assert.assertEquals
import org.junit.Test

class FormulaLinesTest {
    @Test fun independentFourierIntegralsStayWhole() {
        val first = """a_0 = \int_0^{2\pi} f(t)dt,"""
        val second = """b_1 = \int_0^{2\pi} f(t)\sin t dt"""
        val block = "$first \\qquad $second"
        assertEquals(listOf(first, second), calculusLines(block) { false })
        assertEquals(listOf(block), calculusLines(block) { true })
    }

    @Test fun equalityInsideBoundsIsNotABreak() {
        val block = """a = \int_{x=0}^{x=1} 2x dx = [x^2]_0^1 = 1"""
        assertEquals(listOf("""a = \int_{x=0}^{x=1} 2x dx""", "= [x^2]_0^1", "= 1"),
            calculusLines(block) { false })
    }

    @Test fun rowHeightIsNotAnEntry() {
        val raw = """\begin{pmatrix}1&2\\[3mm]0&1\end{pmatrix}"""
        val clean = """\begin{pmatrix}1&2\\ 0&1\end{pmatrix}"""
        assertEquals(clean,normalizeRowGaps(raw))
        assertEquals(raw.replace("[3mm]","[0,1]"),normalizeRowGaps(raw.replace("[3mm]","[0,1]")))
        assertEquals(listOf("A = $raw","+ $raw"),calculusLines("A = $raw + $raw") { false })
        assertEquals(listOf(raw),calculusLines(raw) { false })
    }

    @Test fun mimoMatrixAnswerCanBeDisplayedAndCopied() {
        val first = """Φ(t)=e^{-2,5t}\left[I+t\begin{pmatrix}2,5&1\10&-2,5\end{pmatrix}\right],"""
        val second = """\Gamma(T)=A^{-1}(\Phi(T)-I)B,"""
        val third = """x_{k+1}=\Phi(T)x_k+\Gamma(T)u_k"""
        val answer = listOf(first, second, third).joinToString("\\quad ")
        assertEquals(listOf(first, second, third), calculusLines(answer) { false })
        assertEquals(listOf(answer), calculusLines(answer) { true })
        val fixed = first.replace("\\10", "\\\\10")
        assertEquals(fixed, normalizeMatrixRows(first))
        assertEquals(fixed, normalizeMatrixRows(fixed))
        val plain = MathMarkup.plain(answer)
        check("2,5  1\n10  -2,5" in plain && "Γ(T)" in plain && "Φ(T)" in plain)
    }

    @Test fun onlyRecoverUnambiguousNumericMatrixRows() {
        val raw = """\begin{bmatrix}\frac{1}{2}&\sqrt{3}\-2&0\end{bmatrix}"""
        assertEquals(raw.replace("\\-2", "\\\\-2"), normalizeMatrixRows(raw))
        val unchanged = listOf(
            """a\10""", """\begin{matrix}0&1\10\end{matrix}""",
            """\begin{pmatrix}1&2\\[3pt]3&4\end{pmatrix}""",
            """A=\begin{pmatrix}x,\quad y=2&3\\1&0\end{pmatrix}"""
        )
        for (text in unchanged) {
            assertEquals(text, normalizeMatrixRows(text))
            assertEquals(listOf(text), calculusLines(text) { false })
        }
    }
}
