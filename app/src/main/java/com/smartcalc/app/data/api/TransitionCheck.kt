package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.SignalDiagram
import kotlin.math.*

internal fun decimal(x: Double) = java.math.BigDecimal.valueOf(x).stripTrailingZeros().toPlainString()
internal fun displayMath(s: String) = "\n\$\$" + s + "\$\$\n"

internal data class Mat2(val a: Double, val b: Double, val c: Double, val d: Double) {
    operator fun plus(v: Mat2) = Mat2(a+v.a,b+v.b,c+v.c,d+v.d)
    operator fun minus(v: Mat2) = this + v * -1.0
    operator fun times(k: Double) = Mat2(a*k,b*k,c*k,d*k)
    operator fun times(v: Mat2) = Mat2(a*v.a+b*v.c,a*v.b+b*v.d,c*v.a+d*v.c,c*v.b+d*v.d)
    fun inverse(): Mat2 {
        val det = a*d-b*c
        require(abs(det) > 1e-9)
        return Mat2(d,-b,-c,a)*(1/det)
    }
    fun near(v: Mat2): Boolean {
        val e = this - v
        fun ok(delta: Double, ref: Double) = abs(delta) <= 1e-7 * max(1.0,abs(ref))
        return ok(e.a,v.a) && ok(e.b,v.b) && ok(e.c,v.c) && ok(e.d,v.d)
    }
    fun rounded(): Mat2 {
        fun value(x: Double) = round(x*1e6)/1e6
        return Mat2(value(a),value(b),value(c),value(d))
    }
    fun tex(column: Boolean = false): String {
        fun row(x: Double,y: Double) = decimal(x) + if (column) "" else "&"+decimal(y)
        return """\begin{pmatrix}${row(a,b)}\\${row(c,d)}\end{pmatrix}"""
    }
}

private const val PHI_STEP = """\Phi(t_{k+1},t_k)"""
private const val PSI_STEP = """\Psi(t_{k+1},t_k)"""
private val identity = Mat2(1.0,0.0,0.0,1.0)
private val zero = identity * 0.0

// The real and imaginary parts of a complex eigenvector form a real basis.
// In that basis the conjugate diagonal exponentials become a rotation.
internal class Transition(val a: Mat2) {
    private val h = (a.a+a.d)/2
    private val q = ((a.a-a.d)/2).pow(2)+a.b*a.c
    private val w = sqrt(abs(q))
    private val n = a-identity*h
    private val jordan = q==0.0 && listOf(n.a,n.b,n.c,n.d).any { it!=0.0 }

    private fun vector(l: Double): Pair<Double,Double> {
        val (x,y) = if (hypot(a.b,l-a.a) >= hypot(l-a.d,a.c))
            a.b to l-a.a else l-a.d to a.c
        val scale = if (abs(x)>abs(y)*1e-5) x else y
        return x/scale to y/scale
    }
    private val p = when {
        q>0 -> {
            val (x,y) = vector(h-w)
            val (z,r) = vector(h+w)
            Mat2(x,z,y,r)
        }
        q<0 -> Mat2(1.0,0.0,(h-a.a)/a.b,w/a.b)
        jordan -> if (abs(n.c)>abs(n.b)) Mat2(n.a,1.0,n.c,0.0) else Mat2(n.b,0.0,n.d,1.0)
        else -> identity
    }
    private val inv = p.inverse()
    private val j = when {
        q>0 -> Mat2(h-w,0.0,0.0,h+w)
        q<0 -> Mat2(h,w,-w,h)
        else -> Mat2(h,if (jordan) 1.0 else 0.0,0.0,h)
    }

    // Coefficients of the two scalar functions in P exp(Jt) P^-1.
    private val m = if (q>0) p*Mat2(1.0,0.0,0.0,0.0)*inv else identity
    private val r = when {
        q>0 -> p*Mat2(0.0,0.0,0.0,1.0)*inv
        q<0 -> p*Mat2(0.0,1.0,-1.0,0.0)*inv
        else -> p*(j-identity*h)*inv
    }
    fun phi(t: Double) = when {
        q>0 -> m*exp((h-w)*t)+r*exp((h+w)*t)
        q<0 -> (m*cos(w*t)+r*sin(w*t))*exp(h*t)
        else -> (m+r*t)*exp(h*t)
    }

    // Integral of exp(-shift*s) Phi(s) B. shift=1 for the input exp(t).
    fun gamma(t: Double,b: Mat2,shift: Double=0.0): Mat2 {
        val k = h-shift
        fun f(x: Double) = if (x==0.0) t else expm1(x*t)/x
        if (q>0) return (m*f(k-w)+r*f(k+w))*b
        if (q<0) {
            val c = exp(k*t)*cos(w*t)-1
            val s = exp(k*t)*sin(w*t)
            return (m*(k*c+w*s)+r*(k*s-w*c))*(1/(k*k+w*w))*b
        }
        val z = k*t
        val g = if (abs(z)<1e-4) t*t*(0.5+z/3+z*z/8) else (z*exp(z)-expm1(z))/(k*k)
        return (m*f(k)+r*g)*b
    }
    // Check the displayed construction against the defining differential equation and
    // Simpson quadrature, including a non-unit time and both input columns.
    fun verify(b: Mat2? = null, shift: Double = 0.0): Boolean {
        if (!(a*p).near(p*j) || !(p*inv).near(identity) || !phi(0.0).near(identity)) return false
        val dt = 1e-6
        for (t in listOf(0.0,0.25,1.0)) {
            val derivative = (phi(t+dt)-phi(t-dt))*(0.5/dt)
            if (!derivative.near(a*phi(t))) return false
            if (b == null) continue
            val n = 512
            var sum = zero
            for (i in 0..n) {
                val weight = when { i == 0 || i == n -> 1.0; i%2 == 1 -> 4.0; else -> 2.0 }
                sum += phi(t*i/n)*b*(weight*exp(-shift*t*i/n))
            }
            if (!gamma(t,b,shift).near(sum*(t/(3*n)))) return false
        }
        return true
    }

    private fun matrix(a: String,b: String,c: String,d: String) =
        """\begin{pmatrix}$a&$b\\$c&$d\end{pmatrix}"""
    private fun col(x: String,y: String) = """\begin{pmatrix}$x\\$y\end{pmatrix}"""
    private fun sum(x: String,y: String) = when {
        x.isEmpty() -> y.ifEmpty { "0" }
        y.isEmpty() || y.startsWith("-") -> x+y
        else -> "$x+$y"
    }
    private fun term(k: String,s: String) = when (k) {
        "0" -> ""
        "1" -> s
        "-1" -> "-$s"
        else -> if (s=="1") k else "$k\\,$s"
    }
    private fun fraction(x: Double): String? {
        for (d in 1..64) {
            val v = round(x*d)
            if (abs(x*d-v)<1e-11 && (v!=0.0 || x==0.0))
                return if (d==1) decimal(v) else (if (v<0) "-" else "")+"\\frac{"+decimal(abs(v))+"}{$d}"
        }
        return null
    }
    private val root = fraction(w) ?: "\\sqrt{"+decimal(abs(q))+"}"
    private fun num(x: Double): String {
        fraction(x)?.let { return it }
        // Keep common quadratic surds exact, including the entries of the projectors.
        if (fraction(w)==null) {
            for (offset in listOf(0.0,0.5,-0.5,h,h-1,n.a,-n.a,n.a/a.b,-n.a/a.b)) {
                if (!offset.isFinite()) continue
                val k = fraction((x-offset)/w) ?: continue
                val s = sum(if (offset==0.0) "" else fraction(offset) ?: continue,term(k,root))
                return if (offset==0.0) s else "($s)"
            }
        }
        return decimal(x)
    }
    private fun Mat2.form() = matrix(num(a),num(b),num(c),num(d))
    private fun combine(x: Mat2,y: Mat2,f: String,g: String,single: Boolean): String {
        fun cell(i: Double,k: Double) = sum(term(num(i),f),term(num(k),g))
        return if (single) col(cell(x.a,y.a),cell(x.c,y.c))
            else matrix(cell(x.a,y.a),cell(x.b,y.b),cell(x.c,y.c),cell(x.d,y.d))
    }
    private fun exponential(k: Double,t: String) = if (k==0.0) "1" else "e^{"+term(num(k),t)+"}"
    private fun lambda(plus: Boolean): String {
        if (q>=0 && fraction(w)!=null) return num(if (plus) h+w else h-w)
        val unit = if (q<0) term(root,"i") else root
        return sum(if (h==0.0) "" else num(h),if (plus) unit else "-$unit")
    }
    private val l1 = lambda(q<0)
    private val l2 = lambda(q>=0)
    private fun modes(time: String): Pair<String,String> {
        val factor = if (h==0.0) "" else exponential(h,time)
        val arg = term(root,time)
        return when {
            q<0 -> "$factor\\cos($arg)" to "$factor\\sin($arg)"
            q==0.0 -> exponential(h,time) to "$time$factor"
            fraction(w)==null -> "e^{\\lambda_1 $time}" to "e^{\\lambda_2 $time}"
            else -> exponential(h-w,time) to exponential(h+w,time)
        }
    }
    private val roots = displayMath("""\lambda_1=$l1,\quad\lambda_2=$l2""")
    fun formula(discrete: Boolean = false): String {
        val (f,g) = modes(if (discrete) "T" else "t")
        val name = if (discrete) PHI_STEP else """\Phi(t)"""
        return (if (q>0 && fraction(w)==null) roots else "") +
            displayMath(name+"="+combine(m,r,f,g,false))
    }

    fun steps(): MutableList<StepPayload> {
        val (f,g) = modes("t")
        val poly = displayMath("A="+a.tex()) +
            displayMath("""\det(A-\lambda I)=\lambda^2-(${num(2*h)})\lambda+(${num(a.a*a.d-a.b*a.c)})=0""") + roots
        val vectors: String
        val basis: String
        if (q<0) {
            fun complex(x: Double,y: Double) = sum(if (x==0.0) "" else num(x),term(num(y),"i"))
            val v = complex(p.c,p.d)
            val u = complex(p.c,-p.d)
            val z = complex(inv.a/2,-inv.c/2)
            val z2 = complex(inv.a/2,inv.c/2)
            val ratio = """\frac{\lambda_1-(${num(a.a)})}{${num(a.b)}}"""
            vectors = "Из первой строки находим вторую координату. Второй вектор получаем сопряжением." +
                displayMath("""v_1=${col("1",ratio)}=${col("1",v)}""") +
                displayMath("""v_2=\overline{v_1}=${col("1",u)}""")
            basis = displayMath("P="+matrix("1","1",v,u)) +
                displayMath("P^{-1}="+matrix(z,complex(0.0,-inv.d/2),z2,complex(0.0,inv.d/2))) +
                displayMath("J="+matrix(l1,"0","0",l2)) +
                displayMath("e^{Jt}="+matrix("e^{\\lambda_1 t}","0","0","e^{\\lambda_2 t}")) +
                "Собираем сопряжённые слагаемые по формуле Эйлера." +
                displayMath("""e^{\pm i\theta}=\cos\theta\pm i\sin\theta""")
        } else {
            fun eigen(i: Int,l: Double,x: Double,y: Double) =
                displayMath((a-identity*l).form()+"v_$i=0") + displayMath("v_$i="+col(num(x),num(y)))
            vectors = when {
                jordan -> "Кратный корень даёт один собственный вектор. Достраиваем цепочку Жордана." +
                    eigen(1,h,p.a,p.c) + displayMath("""(A-\lambda_1 I)v_2=v_1""") +
                    displayMath("v_2="+col(num(p.b),num(p.d)))
                q==0.0 -> "Матрица скалярная. Берём два координатных вектора." +
                    displayMath("v_1="+col("1","0")+",\\quad v_2="+col("0","1"))
                else -> "Для каждого корня решаем однородную систему, выбирая одну свободную координату." +
                    eigen(1,h-w,p.a,p.c)+eigen(2,h+w,p.b,p.d)
            }
            basis = displayMath("P=(v_1\\ v_2)="+p.form()) + displayMath("P^{-1}="+inv.form()) +
                displayMath("J=P^{-1}AP="+matrix(l1,if (jordan) "1" else "0","0",l2)) +
                displayMath("e^{Jt}="+matrix(f,if (jordan) g else "0","0",if (q==0.0) f else g))
        }
        return mutableListOf(StepPayload("Собственные значения",poly),
            StepPayload("Собственные векторы",vectors),
            StepPayload("Матрицы P, P⁻¹ и J",basis),
            StepPayload("Переходная матрица",displayMath("""\Phi(t)=Pe^{Jt}P^{-1}""")+formula()+
                "Проверено при t = 0, 0.25 и 1 по уравнению Φ′ = AΦ и условию Φ(0) = I."))
    }

    fun integrated(b: Mat2,single: Boolean,forced: Boolean): String {
        val t = if (forced) "t" else "T"
        val k = if (forced) h-1 else h
        fun line(i: Int,s: String) = displayMath("F_$i($t)=$s")
        fun primitive(x: Double) = if (x==0.0) t else "\\frac{"+exponential(x,t)+"-1}{"+num(x)+"}"
        val definitions = when {
            q>0 -> line(1,primitive(k-w))+line(2,primitive(k+w))
            q<0 && k==0.0 -> line(1,"""\frac{\sin(${term(root,t)})}{$root}""")+
                line(2,"""\frac{1-\cos(${term(root,t)})}{$root}""")
            q<0 -> displayMath("k="+num(k)+",\\quad w="+root) +
                line(1,"""\frac{e^{k$t}(k\cos(w$t)+w\sin(w$t))-k}{k^2+w^2}""") +
                line(2,"""\frac{e^{k$t}(k\sin(w$t)-w\cos(w$t))+w}{k^2+w^2}""")
            else -> line(1,primitive(k)) + if (!jordan) "" else
                line(2,if (k==0.0) """\frac{$t^2}{2}""" else
                    """\frac{((${num(k)})$t-1)${exponential(k,t)}+1}{(${num(k)})^2}""")
        }
        val integral = combine(m*b,r*b,"F_1($t)","F_2($t)",single)
        return definitions + displayMath(if (forced) "x_u(t)=e^t$integral" else "$PSI_STEP=$integral")
    }
}

internal data class LinearSystem(val a: Mat2, val b: Mat2, val single: Boolean) {
    fun solve(discrete: Boolean, forced: Boolean, reversed: Boolean, scheme: Boolean): CheckedSystem {
        val transition = Transition(a)
        require(transition.verify(if (discrete) b else null))
        val result = transition.steps()
        var answer = transition.formula(discrete)
        if (discrete) {
            val step = displayMath("""T=t_{k+1}-t_k""")
            val psi = transition.integrated(b,single,false)
            val recurrence = displayMath("""x(t_{k+1})=$PHI_STEP x(t_k)+$PSI_STEP u(t_k)""")
            val text = if (reversed) "При смене знака входа B и Ψ меняют знак, Φ остаётся прежней. " else ""
            result += StepPayload("Дискретизация", text + "Вход постоянен на шаге T." +
                step + answer + displayMath("B="+b.tex(single)) +
                displayMath("""$PSI_STEP=\int_{t_k}^{t_{k+1}}\Phi(t_{k+1},\tau)B\,d\tau""") +
                displayMath("""s=t_{k+1}-\tau,\quad ds=-d\tau""") +
                displayMath("""$PSI_STEP=\int_0^T\Phi(s)B\,ds""") +
                psi + recurrence + "Сверено методом Симпсона при T = 0, 0.25 и 1." +
                displayMath("""T=1,\quad $PSI_STEP\approx """+transition.gamma(1.0,b).rounded().tex(single)))
            answer = step + recurrence + answer + psi
        }
        if (forced) {
            require(single && transition.verify(b,1.0))
            val motion = transition.integrated(b,true,true) +
                displayMath("""x(t)=\Phi(t,0)x(0)+x_u(t)""") +
                displayMath("""y(t)=\begin{pmatrix}1&1\end{pmatrix}x(t)=x_1(t)+x_2(t)""")
            answer += motion
            result += StepPayload("Состояние и выход",
                "Начальное состояние оставляем произвольным. Для вынужденной части заменяем s = t − τ." +
                displayMath("""\Phi(t,\tau)=\Phi(t-\tau)""") + displayMath("B="+b.tex(true)) +
                displayMath("""x_u(t)=\int_0^t\Phi(t,\tau)Be^\tau\,d\tau""") +
                displayMath("""x_u(t)=e^t\int_0^t\Phi(s)Be^{-s}\,ds""") + motion)
        }
        if (scheme) {
            require(single && (b.a != 0.0 || b.c != 0.0))
            val svg = SignalDiagram("continuous", matrix = listOf(listOf(a.a,a.b),listOf(a.c,a.d)),
                input = listOf(b.a,b.c)).render()
            result += StepPayload("Структурная схема непрерывной системы", "", svg = svg)
        }
        return CheckedSystem(result,answer)
    }
}
