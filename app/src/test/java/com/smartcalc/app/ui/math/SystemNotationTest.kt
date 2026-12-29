package com.smartcalc.app.ui.math

import org.junit.Assert.*
import org.junit.Test

class SystemNotationTest {
    @Test fun displaysOnlyEquationsAsOneLeftAlignedSystem() {
        val text = "Дискретизация. x1′=x2; x2′=−x1−2x2+u. Вход постоянный."
        val system = checkNotNull(SystemNotation.find(text))
        assertEquals("x1′=x2; x2′=−x1−2x2+u", text.substring(system.range))
        assertEquals("""\left\{\begin{array}{l}\dot{x}_{1} = x_{2}\\\dot{x}_{2} = -x_{1}-2x_{2}+u\end{array}\right.""", system.latex)
    }

    @Test fun typedRowsKeepDecimalsAndInputIndices() {
        val text = "x_1'=0.5x2+u1\nx2'=-x1-u2 при u=exp(t)"
        val system = checkNotNull(SystemNotation.find(text))
        assertTrue(system.latex.contains("0.5x_{2}+u_{1}"))
        assertTrue(system.latex.endsWith("""-x_{1}-u_{2}\end{array}\right."""))
    }

    @Test fun leavesIncompleteOrUnrelatedEquationsAlone() {
        for (text in listOf("x1′=x2", "x1′=x2; x3′=u", "x1′=x2; x2′=-", "x1′=x2. Далее x2′=u")) {
            assertNull(text, SystemNotation.find(text))
        }
    }
}
