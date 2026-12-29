package com.smartcalc.app.data.plot

import kotlinx.serialization.Serializable
import kotlin.math.max

/** Последовательная цепь. Номера звеньев в обратных связях начинаются с единицы. */
@Serializable
internal data class ControlSystem(
    val blocks: List<String>,
    val feedback: List<Feedback> = emptyList(),
    val input: String = "X",
    val output: String = "Y",
) {
    @Serializable
    data class Feedback(val after: Int, val before: Int, val sign: String, val block: String? = null)

    fun render(): String = buildString {
        require(blocks.size in 1..10 && feedback.size <= blocks.size)
        require(feedback.distinctBy { it.before }.size == feedback.size)
        require(feedback.all { it.before in 1..it.after && it.after <= blocks.size && it.sign in listOf("+", "-", "−") })
        require(input.length in 1..12 && output.length in 1..12)
        val labels = blocks + feedback.mapNotNull { it.block }
        require(labels.all { it.isNotBlank() && it.length <= 48 })
        fun lines(s: String): List<String> {
            val text = s.replace(Regex("""\^([0-9]+)""")) { match ->
                match.groupValues[1].map { "⁰¹²³⁴⁵⁶⁷⁸⁹"[it - '0'] }.joinToString("")
            }
            return if (text.count { it == '/' } == 1) text.split('/') else listOf(text)
        }
        val width = max(92, labels.flatMap(::lines).maxOf { it.length } * 12 + 20)
        val sums = mutableMapOf<Int, Int>()
        var cursor = 48 + input.length * 12
        val starts = blocks.indices.map { i ->
            if (feedback.any { it.before == i+1 }) {
                sums[i+1] = cursor
                cursor += 45
            }
            cursor.also { cursor += width + 66 }
        }
        val end = cursor - 12
        append("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 ${end+output.length*11+16} ${102+feedback.size*86}'>")
        fun line(x: Int, y: Int, u: Int, v: Int) {
            append("<line x1='$x' y1='$y' x2='$u' y2='$v' stroke='black' stroke-width='2'/>")
        }
        fun text(x: Int, y: Int, label: String, font: Int = 21) {
            val safe = label.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            append("<text x='$x' y='$y' font-size='$font' text-anchor='middle' fill='black'>$safe</text>")
        }
        fun arrow(x: Int, y: Int, dir: Int = 1) {
            append("<polygon points='$x,$y ${x-dir*9},${y-5} ${x-dir*9},${y+5}'/>")
        }
        fun block(x: Int, y: Int, label: String) {
            append("<rect x='$x' y='${y-31}' width='$width' height='62' fill='white' stroke='black' stroke-width='2'/>")
            val parts = lines(label)
            if (parts.size == 1) text(x+width/2, y+6, parts.single())
            else {
                text(x+width/2, y-7, parts[0])
                line(x+10, y, x+width-10, y)
                text(x+width/2, y+23, parts[1])
            }
        }
        text(8+input.length*11/2, 56, input)
        text(end+8+output.length*11/2, 56, output)
        line(12+input.length*11, 50, end, 50)
        arrow(end, 50)
        starts.forEachIndexed { i, x ->
            block(x, 50, blocks[i])
            arrow(x, 50)
        }
        feedback.sortedBy { it.after - it.before }.forEachIndexed { i, f ->
            val x = sums.getValue(f.before)
            val tap = starts[f.after-1] + width + 15
            val y = 135 + i*86
            append("<circle cx='$tap' cy='50' r='4'/><circle cx='$x' cy='50' r='15' fill='white' stroke='black' stroke-width='2'/>")
            arrow(x-15, 50)
            text(x, 56, "Σ")
            text(x-23, 38, "+", 27)
            text(x+17, 86, if (f.sign == "+") "+" else "−", 27)
            line(tap, 50, tap, y)
            line(tap, y, x, y)
            line(x, y, x, 65)
            append("<polygon points='$x,65 ${x-5},75 ${x+5},75'/>")
            f.block?.let {
                val left = (x+tap-width)/2
                block(left, y, it)
                arrow(left+width, y, -1)
            }
        }
        append("</svg>")
    }
}
