package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.AnnotationPoint
import com.smartcalc.app.data.plot.Plot
import com.smartcalc.app.data.plot.PlotAxis
import com.smartcalc.app.data.plot.PlotFormat
import com.smartcalc.app.data.plot.PlotSeries
import kotlin.math.*

internal fun relaySteps(task: String): CheckedSystem {
    val s = task.replace(Regex("""\s+"""),"").replace("−","-").replace(">=","≥").replace("<=","≤")
    require("гармоническ" in s.lowercase() && "график" in s && "u=Asin(ωt)" in s)
    val dead = "y=-bприu<-c,y=0при|u|≤c,y=bприu>c" in s
    require(dead || "y=-bприu<0,y=bприu≥0" in s)
    val params = mutableMapOf<String,Double>()
    Regex("""(?:[Abcω]=)+\d+(?:\.\d+)?(?=[,.;]|$)""").findAll(s).forEach { match ->
        val parts = match.value.split('=')
        val v = parts.last().toDouble()
        require(v in 1e-6..1e6)
        parts.dropLast(1).forEach { require(params.put(it,v) == null) }
    }
    val a = params.getValue("A")
    val b = params.getValue("b")
    val c = if (dead) params.getValue("c") else 0.0
    val w = params.getValue("ω")
    val alpha = asin(min(1.0,c/a))
    val amplitude = if (a <= c) 0.0 else 4*b/PI*cos(alpha)
    val period = 2*PI/w
    // Compare time to the actual switching boundaries. sin(2π) rounds to a negative number.
    val t = listOf(alpha,PI-alpha,PI+alpha,2*PI-alpha).map { it/w }
    val exact = when {
        a <= c -> "0"
        !dead -> "if(t<=${t[1]},$b,if(t<$period,-$b,$b))"
        else -> "if(t<=${t[0]},0,if(t<${t[1]},$b,if(t<=${t[2]},0,if(t<${t[3]},-$b,0))))"
    }
    val marks = when {
        a <= c -> emptyList()
        !dead -> listOf(AnnotationPoint(t[1],b,"Переключение"))
        else -> t.map { AnnotationPoint(it,0.0,"Порог") }
    }
    val plot = Plot("Выход и первая гармоника", PlotAxis("t","t","0",period.toString()),PlotAxis("y"),
        series = listOf(PlotSeries("Точный выход", y=exact),
            PlotSeries("Первая гармоника", y="if(t==$period,0,$amplitude*sin($w*t))")),annotations=marks)
    val limits = if (dead) "При A ≤ c выход равен нулю. Для A > c положим" +
        displayMath("""\alpha=\arcsin(c/A)""") else displayMath("""\alpha=0""")
    val text = limits + "Обозначим φ = ωt. На второй половине периода знак меняется. Среднее равно нулю, вклады в первую гармонику удваиваются." +
        displayMath("""C_1=\frac{2b}{\pi}\int_\alpha^{\pi-\alpha}\cos\varphi\,d\varphi""") +
        displayMath("""C_1=\frac{2b}{\pi}[\sin\varphi]_\alpha^{\pi-\alpha}=0""") +
        displayMath("""S_1=\frac{2b}{\pi}\int_\alpha^{\pi-\alpha}\sin\varphi\,d\varphi""") +
        displayMath("""S_1=\frac{2b}{\pi}[-\cos\varphi]_\alpha^{\pi-\alpha}""") +
        displayMath("""S_1=\frac{4b}{\pi}\cos\alpha""" + if (dead) """=\frac{4b}{\pi}\sqrt{1-c^2/A^2}""" else "") +
        displayMath("""y_1=S_1\sin(\omega t),\quad K=S_1/A""")
    val answer = displayMath("""y_1(t)\approx ${PlotFormat.value(amplitude)}\sin(${decimal(w)}t)""") +
        "Усиление ≈ ${PlotFormat.value(amplitude/a)}. Период входа ≈ ${PlotFormat.value(period)}."
    return CheckedSystem(listOf(StepPayload("Интегралы первой гармоники",text),
        StepPayload("Амплитуда и усиление", answer),
        StepPayload("График за период","",plot)), answer)
}
