package com.smartcalc.app.data.api

import com.smartcalc.app.data.settings.ApiSettings
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okio.BufferedSource
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

internal fun isMimoConnection(baseUrl: String, model: String) =
    model.trim().startsWith("mimo-", ignoreCase = true) || providerName(baseUrl) == "Xiaomi MiMo"

internal fun ApiSettings.isMimo() = isMimoConnection(baseUrl, model)

private const val MIMO_LIMIT_MINUTES = 7
internal const val MIMO_LIMIT_MS = MIMO_LIMIT_MINUTES * 60_000L
internal class MimoTimeout : Exception("MiMo не завершила ответ за $MIMO_LIMIT_MINUTES минут. Можно повторить запрос.")

// A silent connection and a stream of heartbeats must respect the same budget.
internal fun OkHttpClient.forMimo() = newBuilder()
    .callTimeout(MIMO_LIMIT_MS, TimeUnit.MILLISECONDS)
    .readTimeout(MIMO_LIMIT_MS, TimeUnit.MILLISECONDS)
    .build()

internal suspend fun <T : Any> withModelLimit(settings: ApiSettings, limitMs: Long = MIMO_LIMIT_MS, work: suspend () -> T): T =
    if (settings.isMimo()) withTimeoutOrNull(limitMs) { work() } ?: throw MimoTimeout() else work()

private class ToolParts {
    val id = StringBuilder()
    val name = StringBuilder()
    val arguments = StringBuilder()
    fun message() = buildJsonObject {
        put("id", id.toString())
        put("type", "function")
        putJsonObject("function") {
            put("name", name.toString())
            put("arguments", arguments.toString())
        }
    }
}

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
private val titleField = Regex(""""title"\s*:\s*("(?:[^"\\]|\\.){1,160}")""")

/** SSE may split a JSON string or a tool argument anywhere. Only the assembled message is parsed as a solution. */
internal fun readMimoStream(source: BufferedSource, secret: String, progress: (String) -> Unit): JsonObject {
    val answer = StringBuilder()
    val reasoning = StringBuilder()
    val calls = sortedMapOf<Int, ToolParts>()
    var finished = false
    var size = 0L
    var lastUpdate = 0L
    var startedAnswer = false
    var title = ""
    val event = StringBuilder()
    fun invalid(): Nothing = throw ApiException("MiMo вернула неполный или некорректный поток")
    fun consume(): Boolean {
        val data = event.toString().trim()
        event.clear()
        if (data.isEmpty()) return true
        if (data == "[DONE]") {
            finished = true
            return false
        }
        val frame = try { Json.parseToJsonElement(data).jsonObject } catch (_: Exception) { invalid() }
        if ("error" in frame) invalid()
        val choices = frame["choices"] as? JsonArray ?: invalid()
        val choice = choices.firstOrNull()?.jsonObject ?: return true
        if (choice.text("finish_reason").isNotEmpty()) finished = true
        val delta = choice["delta"] as? JsonObject ?: return true
        answer.append(delta.text("content"))
        reasoning.append(delta.text("reasoning_content"))
        for (entry in (delta["tool_calls"] as? JsonArray).orEmpty()) {
            val part = entry.jsonObject
            val index = part.text("index").toIntOrNull()?.takeIf { it in 0..31 } ?: invalid()
            val tool = calls.getOrPut(index) { ToolParts() }
            tool.id.append(part.text("id"))
            (part["function"] as? JsonObject)?.let {
                tool.name.append(it.text("name"))
                tool.arguments.append(it.text("arguments"))
            }
        }
        // Never show private reasoning, tool arguments, or unverified raw JSON.
        val now = System.nanoTime()
        if (now - lastUpdate >= 150_000_000L || lastUpdate == 0L || finished || (!startedAnswer && answer.isNotEmpty())) {
            lastUpdate = now
            when {
                calls.isNotEmpty() -> progress("Поиск в библиотеке")
                answer.isNotEmpty() -> {
                    startedAnswer = true
                    titleField.findAll(answer.takeLast(512)).lastOrNull()?.let { match ->
                        val value = runCatching { Json.parseToJsonElement(match.groupValues[1]).jsonPrimitive.content }.getOrNull()
                        if (value != null && (secret.isBlank() || secret !in value)) title = value.trim().take(64)
                    }
                    progress("Ответ · " + answer.length + " зн." + if (title.isBlank()) "" else " · " + title)
                }
                reasoning.isNotEmpty() -> progress("MiMo обдумывает · " + reasoning.length + " зн.")
            }
        }
        return true
    }
    while (!source.exhausted()) {
        val line = source.readUtf8LineStrict(1024L * 1024)
        size += line.length + 1
        if (size > 8 * 1024 * 1024) invalid()
        if (line.isBlank()) {
            if (!consume()) break
        } else if (line.startsWith("data:")) {
            if (event.isNotEmpty()) event.append('\n')
            event.append(line.substring(5).removePrefix(" "))
        }
    }
    if (event.isNotEmpty()) consume()
    if (!finished || (answer.isBlank() && calls.isEmpty())) invalid()
    return buildJsonObject {
        put("role", "assistant")
        put("content", answer.toString())
        if (calls.isNotEmpty()) {
            put("tool_calls", JsonArray(calls.values.map { it.message() }))
            if (reasoning.isNotEmpty()) put("reasoning_content", reasoning.toString())
        }
    }
}
