package com.smartcalc.app.data.api

import com.smartcalc.app.data.plot.FormulaParser
import kotlinx.serialization.json.*

internal data class EmbeddedPlots(val content: String, val plots: List<JsonObject>)

private val plotStart = Regex("""(?i)(?<![\p{L}\d_])["']?plot["']?\s*[:=]\s*(?=\{)""")
private val coordinate = Regex(""""[xy]"\s*:\s*""")

/** Скобки внутри подписей, в том числе экранированные кавычки, не закрывают объект. */
private fun objectEnd(text: String, start: Int): Int? {
    var depth = 0
    var quoted = false
    var escaped = false
    for (i in start until minOf(text.length, start + 64000)) {
        val c = text[i]
        when {
            escaped -> escaped = false
            quoted && c == '\\' -> escaped = true
            c == '"' -> quoted = !quoted
            quoted -> Unit
            c == '{' -> if (++depth > 32) return null
            c == '}' -> if (--depth == 0) return i+1
        }
    }
    return null
}

/** Некоторые ответы содержат число в виде 50*exp(-1) прямо в JSON, без кавычек. */
private fun quoteCoordinates(source: String): String {
    val out = StringBuilder()
    var start = 0
    for (m in coordinate.findAll(source)) {
        val i = m.range.last + 1
        if (i < start || source.getOrNull(i) in listOf('"', '{', '[')) continue
        var depth = 0
        var end = i
        while (end < source.length && end - i < 180) {
            val c = source[end]
            if (c == '}' || c == ',' && depth == 0) break
            if (c == '(') depth++
            if (c == ')') depth--
            end++
        }
        val value = source.substring(i, end).trim()
        if (depth != 0 || value.toDoubleOrNull() != null || value.contains('"') || value.isBlank()) continue
        out.append(source, start, i).append(JsonPrimitive(value))
        start = end
    }
    return out.append(source, start, source.length).toString()
}

internal fun extractPlots(text: String): EmbeddedPlots {
    var pos = 0
    var kept = 0
    val content = StringBuilder()
    val plots = mutableListOf<JsonObject>()
    repeat(12) {
        val match = plotStart.find(text, pos) ?: return EmbeddedPlots(content.append(text.substring(kept)).toString().trim(), plots)
        val start = match.range.last+1
        pos = start+1
        val end = objectEnd(text, start) ?: return@repeat
        val source = text.substring(start, end)
        val obj = runCatching { Json.parseToJsonElement(quoteCoordinates(source)).jsonObject }.getOrNull() ?: return@repeat
        if (obj["series"] !is JsonArray && obj["transfer"] !is JsonObject) return@repeat
        content.append(text, kept, match.range.first)
        kept = end
        pos = end
        plots += obj
    }
    return EmbeddedPlots(content.append(text.substring(kept)).toString().trim(), plots)
}

/** Повреждённая подпись не должна мешать разбору остальных точек или самой кривой. */
internal fun JsonObject.normalizePlot(): JsonObject {
    val lines = get("series") as? JsonArray ?: return numericAnnotations()
    val normalized = lines.map { line ->
        if (line !is JsonObject) return@map line
        buildJsonObject {
            line.forEach { (key, value) -> put(key, value) }
            if ("label" !in line) line["title"]?.let { put("label", it) }
            if ("x" !in line) (line["formula_x"] ?: line["xFormula"])?.let { put("x", it) }
            if ("y" !in line) (line["formula_y"] ?: line["yFormula"] ?: line["formula"])?.let { put("y", it) }
        }
    }
    return JsonObject(this + ("series" to JsonArray(normalized))).numericAnnotations()
}

private fun JsonObject.numericAnnotations(): JsonObject {
    val items = get("annotations") as? JsonArray ?: return this
    val db = listOf(get("title"),get("y"),get("series")).any { it.toString().contains("дБ", true) }
    fun number(v: JsonElement?): Double? {
        val raw = (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.length <= 180 } ?: return null
        val expression = if (db) raw.replace(Regex("""(?<!\w)log\s*\("""), "lg(") else raw
        return runCatching { FormulaParser.compile(expression, emptySet()).eval(emptyMap()) }.getOrNull()?.takeIf { it.isFinite() }
    }
    val normalized = items.take(64).mapNotNull { item ->
        val p = item as? JsonObject ?: return@mapNotNull null
        val x = number(p["x"]) ?: return@mapNotNull null
        val y = number(p["y"]) ?: return@mapNotNull null
        val label = (p["label"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        // Координаты подписывает сам холст. Не дублируем их округлённой парой из текста.
        val name = when {
            label.trim().matches(Regex("""\([−+0-9.,;\s-]+\)""")) -> ""
            label.startsWith("ω") -> label.substringBefore(":").trim()
            else -> label.substringBefore(": (")
        }
        buildJsonObject { put("x", x); put("y", y); put("label", name) }
    }
    return JsonObject(this + ("annotations" to JsonArray(normalized)))
}
