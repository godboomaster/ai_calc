package com.smartcalc.app.data.plot

/** Разводка независимых ветвей. Числа и знаки принадлежат модели, геометрия — приложению. */
internal class BranchDiagram {
    private val svg = StringBuilder()
    private fun text(x: Int, y: Int, label: String, size: Int = 23) {
        val safe = label.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        svg.append("<text x='$x' y='${y+7}' text-anchor='middle' font-size='$size' fill='black'>$safe</text>")
    }
    private fun wire(points: String) {
        svg.append("<polyline points='$points' stroke='black' stroke-width='2.5' fill='none'/>")
    }
    private fun right(x: Int, y: Int) {
        svg.append("<polygon points='$x,$y ${x-11},${y-6} ${x-11},${y+6}'/>")
    }
    private fun vertical(x: Int, y: Int, direction: Int) {
        val base = y - direction*11
        svg.append("<polygon points='$x,$y ${x-6},$base ${x+6},$base'/>")
    }
    private fun tap(x: Int, y: Int) {
        svg.append("<circle cx='$x' cy='$y' r='4'/>")
    }
    private fun block(x: Int, y: Int, width: Int, label: String) {
        svg.append("<rect x='$x' y='${y-24}' width='$width' height='48' fill='white' stroke='black' stroke-width='2'/>")
        text(x+width/2, y, label, minOf(23, (width-12)*3/(2*label.length)))
    }
    private fun finish(width: Int, height: Int) =
        "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 $width $height'>$svg</svg>"

    private fun value(x: Double): String {
        require(x.isFinite())
        return PlotFormat.value(x)
    }

    fun parallel(d: SignalDiagram): String {
        val harmonic = d.kind == "harmonic"
        val labels = if (harmonic) buildList {
            add("× " + value(requireNotNull(d.gain)))
            if (d.quadrature != 0.0) add("× " + value(d.quadrature))
        } else d.branches
        require(labels.size in (if (harmonic) 1..2 else 2..4))
        require(labels.all { it.isNotBlank() && it.length <= 16 && it.none(Char::isISOControl) })
        require(!harmonic || d.signs.isEmpty())
        val signs = d.signs.ifEmpty { List(labels.size) { 1 } }
        require(signs.size == labels.size && signs.all { it == 1 || it == -1 })
        if (harmonic) requireNotNull(d.offset)
        val offset = d.offset?.let(::value)
        val last = labels.lastIndex + if (offset == null) 0 else 1
        val width = maxOf(170,labels.maxOf { it.length }*17)
        val left = if (harmonic && labels.size == 2) 204 else 112
        val sum = left + width + 70
        val mid = 46 + last*43
        text(23,46,"u")
        wire("40,46 74,46 74,${46+86*labels.lastIndex}")
        for (i in 0..last) {
            val y = 46 + i*86
            if (i < labels.size) {
                wire("74,$y $left,$y")
                if (i < labels.lastIndex) tap(74,y)
                if (harmonic && i == 1) {
                    block(101,y,76,"+90°")
                    right(101,y)
                }
                right(left,y)
            }
            block(left,y,width,labels.getOrNull(i) ?: requireNotNull(offset))
            wire("${left+width},$y $sum,$y")
            right(sum,y)
            text(sum-23,y-16,if (signs.getOrNull(i) == -1) "−" else "+",20)
        }
        svg.append("<rect x='$sum' y='22' width='48' height='${48+86*last}' fill='white' stroke='black' stroke-width='2'/>")
        text(sum+24,mid,"Σ")
        wire("${sum+48},$mid ${sum+106},$mid")
        right(sum+106,mid)
        text(sum+126,mid,if (harmonic) "ŷ" else "y")
        return finish(sum+150,92+last*86)
    }

    /** Верхнетреугольная A. Каждая компонента имеет свой накопитель и собственную обратную связь. */
    fun cascade(d: SignalDiagram): String {
        val discrete = d.kind == "discrete"
        val a = d.matrix
        require(a.size == 2 && a.all { it.size == 2 } && a[1][0] == 0.0)
        for (i in 0..1) {
            val y = 116 + 184*i
            val dir = if (i == 0) -1 else 1
            val loop = y + dir*78
            val name = if (i == 0) "x₁" else "x₂"
            if (d.input[i] != 0.0) {
                wire("84,$y 248,$y")
                block(112,y,104,"× " + value(d.input[i]))
                right(112,y)
                right(248,y)
            }
            svg.append("<circle cx='268' cy='$y' r='20' fill='white' stroke='black' stroke-width='2'/>")
            text(268,y,"Σ")
            wire("288,$y 551,$y")
            block(354,y,82,if (discrete) "z⁻¹" else "1/s")
            right(354,y)
            right(551,y)
            text(600,y,if (discrete) "$name[k]" else "$name(t)")
            d.initial.getOrNull(i)?.let { text(395,y-dir*43,"$name(0) = " + value(it),19) }
            if (a[i][i] != 0.0) {
                tap(500,y)
                wire("500,$y 500,$loop 268,$loop 268,${y+dir*20}")
                block(329,loop,118,"× " + value(a[i][i]))
                vertical(268,y+dir*20,-dir)
            }
        }
        val active = d.input.indices.filter { d.input[it] != 0.0 }
        if (active.isNotEmpty()) {
            val y = 116+184*active.first()
            text(35,y,if (discrete) "u[k]" else "u(t)")
            wire("64,$y 84,$y 84,${116+184*active.last()}")
            if (active.size > 1) tap(84,y)
        }
        if (a[0][1] != 0.0) {
            tap(476,300)
            wire("476,300 476,208 268,208 268,136")
            block(320,208,116,"× " + value(a[0][1]))
            vertical(268,136,-1)
        }
        return finish(648,416)
    }
}
