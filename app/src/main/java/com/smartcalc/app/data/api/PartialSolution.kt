package com.smartcalc.app.data.api

internal const val PARTIAL_TITLE = "Ответ оборвался"

// Only close the root steps array after complete elements. Never guess the end of a string,
// or accept a "steps" property inside a drawing or inside quoted prose.
internal fun completeStepPrefix(text: String): String? {
    val stack = StringBuilder()
    var quoted = false
    var escaped = false
    var start = 0
    var key = false
    var inSteps = false
    var end = -1
    for ((i, c) in text.withIndex()) {
        if (quoted) {
            if (escaped) escaped = false
            else if (c == '\\') escaped = true
            else if (c == '"') {
                quoted = false
                key = stack.length == 1 && text.substring(start, i) == "steps"
            }
            continue
        }
        when (c) {
            '"' -> { quoted = true; start = i + 1 }
            '{', '[' -> {
                if (c == '[' && key && stack.length == 1) inSteps = true
                key = false
                stack.append(c)
            }
            '}', ']' -> {
                if (stack.lastOrNull() != (if (c == '}') '{' else '[')) return null
                if (inSteps && stack.length == 3 && c == '}') end = i + 1
                if (inSteps && stack.length == 2) inSteps = false
                stack.deleteCharAt(stack.lastIndex)
                if (stack.isEmpty()) return null
            }
            ',' -> key = false
        }
    }
    return if (end > 0 && stack.isNotEmpty()) text.take(end) + "]}" else null
}
