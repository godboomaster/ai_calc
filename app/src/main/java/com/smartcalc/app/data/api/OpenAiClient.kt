package com.smartcalc.app.data.api

import com.smartcalc.app.data.history.Solution
import com.smartcalc.app.data.history.ParallelAnswers
import com.smartcalc.app.data.DocumentException
import com.smartcalc.app.data.history.SolutionStep
import com.smartcalc.app.data.plot.Plot
import com.smartcalc.app.data.plot.separateCharacteristics
import com.smartcalc.app.data.plot.ControlSystem
import com.smartcalc.app.data.plot.SignalDiagram
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.json.JsonNull
import com.smartcalc.app.data.settings.ApiSettings
import com.smartcalc.app.data.library.agent.LibraryTools
import com.smartcalc.app.data.library.agent.LibraryAgentReport
import com.smartcalc.app.data.library.agent.redact
import com.smartcalc.app.data.library.agent.redactSecret
import com.smartcalc.app.data.search.TaskDescription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

open class ApiException(message: String, val httpCode: Int? = null) : Exception(message)

/** Приложение рисует формулы LaTeX, поэтому просим именно его — и с правильными разделителями. */
private const val FORMULA_RULE =
    "Все формулы, выражения и числа с единицами пиши в LaTeX: внутри текста — между $ и $, " +
        "крупную формулу отдельной строкой — между $$ и $$. Русские слова внутри формулы — в \\text{}. " +
        "Обычный текст пиши без LaTeX. Из markdown можно только **жирный** и таблицы: строки вида | a | b |, " +
        "вторая строка | --- | --- |, у всех строк одинаковое число ячеек, в ячейках можно \$формулы\$. " +
        "В JSON обратный слэш экранируй: \\\\frac{a}{b}, между строками матрицы в JSON пиши \\\\\\\\. " +
        "В answer — только итоговый ответ, коротко: число, выражение или короткая фраза, формулы тоже в $…$. Копируй итоговые формулы из проверенных шагов без упрощений."

/** Графики рисует приложение — модель присылает только формулы и диапазоны. */
private val PLOT_RULE = """
    Если в условии несколько нумерованных задач, обязательно реши каждую по порядку. Начинай title с «N. », ограничь каждую задачу 900 токенами. В answer укажи номера шагов с итогами без повторного вывода матриц. Для систем проверь Φ(0)=I, Φ′(0)=A, Ψ(tₖ,tₖ)=0 и dΨ(tₖ+T,tₖ)/dT=Φ(tₖ+T,tₖ)B. При дискретизации выведи Ψ через интеграл и запиши x(tₖ₊₁)=Φ(tₖ₊₁,tₖ)x(tₖ)+Ψ(tₖ₊₁,tₖ)u(tₖ), T=tₖ₊₁−tₖ. Собирай якобианы из уже найденных производных. Для реле отдельно укажи амплитуду гармоники и усиление, используй ту же амплитуду и фазу в plot.
    Для каждого требуемого графика верни отдельный шаг с ключами title, content и plot на одном уровне. plot — объект JSON, никогда не помещай его в текст content. В plot укажи title, x и y с label, массив series с формулами и annotations — массив точек {x,y,label}. Числа в координатах вычисли, не пиши выражения. Обозначь особые частоты. Проверь точки подстановкой.
    Фазовый портрет — ОДНА серия с x и y от общего t, var=t, from и to внутри серии. Оси x₁ и x₂ без границ времени. Дай title «Фазовая траектория». Для временных кривых укажи короткие label без формул. Таблицы дискретных сигналов передавай с connect=false и при наличии общей формулы добавь y и var в ту же серию для проверки всех points. Сверь последний отсчёт с формулой.
    Для кусочных функций используй max(a,b), min(a,b), abs или if(x>=0,a,b). Для сравнения точного сигнала и приближения на графике нужны только эти две кривые, без промежуточных слагаемых. Концы, нули, экстремумы и пересечения приложение вычислит само, не дублируй их в annotations и не угадывай координаты в тексте. Для других особых точек добавь annotations.
    При линеаризации около равновесия сначала запиши исходные функции. До сборки матриц A и B выведи каждую частную производную по состояниям и входам. Покажи правило дифференцирования и промежуточное выражение, объясни нули. Затем подставь рабочую точку и покажи упрощение по условиям равновесия. Для скалярного уравнения аналогично выведи производную нелинейного члена.
    Для гармонической линеаризации покажи график точного выхода и приближения за период, если заданы параметры, и расчёт постоянной составляющей и первой гармоники. Каждый интеграл вынеси в отдельную формулу между $$ и $$. Покажи пределы, разбиение на участки, первообразную и подстановку пределов. Длинные равенства дели на короткие строки.
    Для передаточных функций в plot используй только объект transfer с полями chart, numerator и denominator. Коэффициенты массивами чисел по убыванию степеней s, включая нули. Для годографа Михайлова передай в denominator весь D(s), chart=mikhailov. Определи частоты пересечения осей, запиши их в frequencies. Для Найквиста chart=nyquist. Не совмещай transfer с series.
    Для запроса частотных и временных характеристик дай отдельные шаги: АЧХ chart=magnitude, ФЧХ chart=phase (градусы), АФЧХ chart=polar, переходная chart=step, импульсная через series. Для ЛАЧХ chart=bode. Для частоты излома укажи frequencies. Необязательные from/to внутри transfer — диапазон частот (для step только to в секундах). При полюсе в нуле начни с положительной частоты. Для дБ используй lg. Не объединяй разные единицы на одной оси. Для корней, полюсов и отдельных точек укажи в series поле connect=false.
    В промежуточных вычислениях пиши только проверенные равенства, каждую цепочку на отдельной строке. Убери ошибочные попытки и черновики. Для систем проверь подстановкой производные, начальные условия и выходы. Для дискретной модели покажи первый шаг по компонентам и таблицу, для гармонической линеаризации явно укажи коэффициенты при sin и cos. Не меняй обозначения между шагами. Сформируй answer по проверенным формулам.
    Сверь answer с последним шагом, знаками корней и вычисленными функциями. Не называй границу устойчивости асимптотической устойчивостью. Ответ формулируй после расчётов.
    Кривая y(x) — поле y: формула от переменной x.var на отрезке x.from…x.to. Параметрическая кривая (годограф, АФЧХ, окружность) — поля x и y с формулами от своей переменной var на отрезке from…to: {"x": "k/(1+(w*T)^2)", "y": "-k*w*T/(1+(w*T)^2)", "var": "w", "from": 0, "to": 100}. Таблица значений — "points": [[x1, y1], [x2, y2]]. Несколько кривых на одном графике — несколько элементов series; несколько графиков — в разных шагах.
    Формулы — как в программировании: умножение * обязательно, ^ — степень, функции со скобками: sin, cos, tan, atan, atan2(y, x), sqrt, exp, ln, lg, abs; константы pi и e. Буквенные параметры задай числами в params; если в условии чисел нет, возьми удобные и скажи об этом в content. "log": true — логарифмическая шкала. y.from и y.to необязательны.
""".trimIndent()

/** Схемы модель рисует в SVG; правила — чтобы код без ошибок лёг в JSON и читался на телефоне. */
private val SCHEME_RULE = """
    Для следующих типов структурных схем приложение само создаёт SVG из поля diagram в шаге. Передай только diagram без ручного svg, даже если нужен результат в SVG. Для дискретной модели x[k+1]=A x[k]+B u[k] с одним входом укажи {"kind":"discrete","A":[[a11,a12],[a21,a22]],"B":[b1,b2],"initial":[x10,x20]} с числовыми коэффициентами после подстановки параметров. Для суммы постоянной составляющей и усиленного входа y=g·u+c укажи {"kind":"affine","gain":g,"offset":c}, подставь числа, c — самостоятельный источник. Каждый diagram в отдельном шаге.
    Для непрерывной модели с одним входом используй ту же структуру A, B, initial и kind=continuous. Для параллельных ветвей с общим входом и суммой выходов используй {"kind":"parallel","branches":["W₁(s)","W₂(s)"],"signs":[1,-1]}, от 2 до 4 ветвей. Для y=g·u+q·u₉₀+c при синусоидальном входе и опережении на 90° укажи {"kind":"harmonic","gain":g,"quadrature":q,"offset":c}. Все числовые параметры передай числами. Не отправляй одновременно diagram и svg.
    При воспроизведении последовательной САУ с картинки обязательно используй поле control_system в шаге. Поля объекта: input и output — имена сигналов, blocks — строки с формулами звеньев через /, feedback — массив объектов с целыми after, before и строкой sign, при необходимости block. Звенья слева направо, нумерация с 1. Обратная связь от выхода after на сумматор перед before, знак + или -, block пропусти для единичной. Без обратной связи feedback пуст. Не более одной связи на сумматор. Обозначения Unicode, без LaTeX. Не упрощай параллельные ветви.
    Для других топологий и рисунков (электрическая цепь, чертёж к задаче по геометрии, рисунок сил в физике), добавь в соответствующий шаг поле svg — строку с SVG-кодом. Правила: обязательно viewBox (например, viewBox='0 0 400 300'); атрибуты пиши в одинарных кавычках; линии и текст чёрные, фон прозрачный; только line, polyline, polygon, path, rect, circle, ellipse, text, g и marker для стрелок; подписи — обычный текст с символами Unicode (не LaTeX), font-size не меньше 22 и не меньше ширины viewBox / 24, подписи не должны налезать на линии и друг на друга; без скриптов, картинок и внешних шрифтов. Графики функций рисуй через plot, а не через svg.
""".trimIndent()

/** Больше — это уже не схема, а что-то пошедшее не так. */
private const val MAX_SVG_LENGTH = 200_000

/**
 * Команды LaTeX, которые начинаются как escape JSON (\f, \b, \n, \r, \t): неэкранированный «\frac»
 * парсится без ошибки — как перевод страницы и «rac». Короткие \ne и \nu не включены: «\ne» чаще
 * означает перевод строки и «e».
 */
private const val ESCAPE_LIKE_LATEX =
    "frac|dfrac|tfrac|forall|beta|bar|binom|big|bigl|bigr|boxed|bullet|backslash|begin|bmod|" +
        "neq|nabla|neg|not|notin|nmid|newline|right|rightarrow|rho|rangle|rceil|rfloor|rm|" +
        "times|tau|theta|text|textbf|tan|tanh|tg|tfrac|to|top|triangle|tilde|therefore"

/**
 * Escape-последовательность JSON: команда LaTeX из [ESCAPE_LIKE_LATEX] (группа 1), допустимый escape
 * (группа 2) или одиночный «\» — первую и последний нужно экранировать.
 */
private val JSON_ESCAPE = Regex("""\\(?:((?:$ESCAPE_LIKE_LATEX)(?![a-zA-Z]))|(["\\/bfnrt]|u[0-9a-fA-F]{4}))?""")

/** Подбор похожих задач: модель только читает задачу и называет её тип, решать её не нужно. */
private const val DESCRIBE_RULE =
    "Ты подбираешь из библиотеки пользователя решённые задачи, которые решаются тем же способом, что и новая. " +
        "Новую задачу не решай. Отвечай строго одним JSON-объектом, без пояснений и без markdown."

/** Названия разделов уходят модели целиком; больше — уже не каталог, а лишние токены. */
private const val MAX_DESCRIBE_SECTIONS = 200
private const val MAX_DESCRIBE_TEXT = 8_000

data class StepPayload(
    val title: String,
    val content: String,
    val plot: Plot? = null,
    val svg: String? = null,
)

/** Шаблон заданий в запросе: требования и примеры, картинки уже в base64. */
@Serializable
class TemplatePrompt(
    val name: String,
    val requirements: String,
    val examples: List<Example>,
    val isVariant: Boolean = false,
) {
    @Serializable
    class Example(
        val condition: String,
        val conditionImages: List<String>,
        val solution: String,
        val solutionImages: List<String>,
    )
}

data class SolutionPayload(
    val problem: String,
    val answer: String,
    val steps: List<StepPayload>,
    val agentReport: LibraryAgentReport? = null,
    val parallelAnswers: ParallelAnswers? = null,
)

private val chatHttp = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(120, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

private val mimoHttp = chatHttp.forMimo()

class OpenAiClient(
    private val onCalculated: suspend (SolutionPayload) -> Unit = {},
    private val onStage: (String) -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** График разбирается снисходительно: числа модель пишет и строками («2*pi»), и числами. */
    private val plotJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private fun plot(el: JsonElement?): Plot? =
        (el as? JsonObject)?.let { runCatching { plotJson.decodeFromJsonElement(Plot.serializer(), it.normalizePlot()) }.getOrNull() }

    /** Сам SVG без обёрток: модели любят окружать его ```svg … ``` и пояснениями. */
    private fun svg(el: JsonElement?): String? {
        val text = (el as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val start = text.indexOf("<svg")
        val end = text.lastIndexOf("</svg>")
        if (start < 0 || end < start) return null
        return text.substring(start, end + "</svg>".length).takeIf { it.length <= MAX_SVG_LENGTH }
    }

    /**
     * [formatText] и [formatSampleBase64] — формат решения, заданный пользователем
     * (требования текстом и/или фото образца оформления); [template] — шаблон заданий.
     */
    suspend fun solve(
        settings: ApiSettings,
        images: List<String>,
        text: String?,
        formatText: String? = null,
        formatSampleBase64: String? = null,
        template: TemplatePrompt? = null,
        libraryTools: LibraryTools? = null,
        agentProgress: suspend (LibraryAgentReport) -> Unit = {},
    ): SolutionPayload =
        withContext(Dispatchers.IO) {
            val task = text.orEmpty()
            val explicit = LibraryTools.explicitSearch(task)
            suspend fun askModel(): SolutionPayload {
                val userContent = taskContent(images, text, formatText, formatSampleBase64, template)
                val messages = buildJsonArray {
                    add(systemMessage(settings))
                    add(message("user", userContent))
                }
                return withModelLimit(settings) {
                    complete(settings, messages, libraryTools, explicit, agentProgress, task)
                }
            }
            // Never infer edited picture labels from the old text, or bypass an explicit library request.
            val canCalculate = images.isEmpty() && formatText.isNullOrBlank() && formatSampleBase64 == null &&
                (template == null || template.isVariant) && !explicit
            if (!canCalculate) return@withContext askModel()
            supervisorScope {
                // The network deadline runs independently. A failed POST must not cancel the calculation.
                val remote = if (settings.apiKey.isBlank()) null else async { askModel() }
                val local = withContext(Dispatchers.Default) { localSystem(task) }
                    ?.let { redactPayload(it, settings.apiKey) }
                if (local == null) return@supervisorScope remote?.await() ?: askModel()
                if (remote == null) return@supervisorScope local
                onCalculated(local)
                val label = if (settings.isMimo()) "MiMo" else "Нейросеть"
                val model = try {
                    remote.await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val reason = when (e) {
                        is MimoTimeout, is java.net.SocketTimeoutException -> "время ожидания истекло"
                        is ApiException -> e.httpCode?.let { "ошибка HTTP $it" } ?: "ответ не удалось обработать"
                        else -> "не удалось получить ответ"
                    }
                    return@supervisorScope local.copy(answer = "$label — $reason.\n\n" + local.answer)
                }
                fun List<StepPayload>.labelled(name: String) = map { step ->
                    step.copy(title = if (step.title.isBlank()) name else "$name · ${step.title}")
                }
                val answers = ParallelAnswers(local.answer.removePrefix("Пересчитано по условию.\n"), label, model.answer, local.steps.size)
                local.copy(
                    answer = answers.combined(),
                    parallelAnswers = answers,
                    steps = local.steps.labelled("Калькулятор") + model.steps.labelled(label),
                    agentReport = model.agentReport,
                )
            }
        }

    /**
     * Дополнительный вопрос к решённой задаче: модель получает всю цепочку — исходную задачу, свой
     * ответ, прежние дополнения с ответами — и новый вопрос. Для готового примера из библиотеки
     * передаются также фотографии: его условие и решение могли ещё не распознаваться моделью.
     */
    suspend fun followUp(
        settings: ApiSettings,
        base: Solution,
        question: String,
        template: TemplatePrompt? = null,
        libraryTools: LibraryTools? = null,
        agentProgress: suspend (LibraryAgentReport) -> Unit = {},
    ): SolutionPayload =
        withContext(Dispatchers.IO) {
            withModelLimit(settings) {
                complete(settings, followUpMessages(settings, base, question, template), libraryTools,
                    LibraryTools.explicitSearch(question), agentProgress, question)
            }
        }

    /** [template] — шаблон, по которому нужно ответить на дополнение: уходит прямо перед вопросом. */
    internal fun followUpMessages(
        settings: ApiSettings,
        base: Solution,
        question: String,
        template: TemplatePrompt? = null,
    ) = buildJsonArray {
        add(systemMessage(settings))
        add(message("user", followUpTaskContent(base)))
        add(message("assistant", JsonPrimitive(turnJson(base.problem, base.answer, base.steps))))
        base.followUps.forEach { f ->
            add(message("user", JsonPrimitive("Дополнение: ${f.question}")))
            add(message("assistant", JsonPrimitive(turnJson(f.question, f.answer, f.steps))))
        }
        val ask = "Дополнение: $question\n" +
            "Ответь тем же JSON-объектом: answer — ответ именно на это дополнение, steps — его решение " +
            "(то, что уже решено выше, не повторяй), problem — коротко, о чём дополнение."
        val content = if (template == null) {
            JsonPrimitive(ask)
        } else {
            buildJsonArray {
                templateParts(template, followUp = true).forEach { add(it) }
                add(textPart(ask))
            }
        }
        add(message("user", content))
    }

    private fun followUpTaskContent(base: Solution): JsonElement {
        val text = "Задача: ${base.problem}"
        // Generated solutions already contain the recognized problem and steps in text.
        if (base.source == null) return JsonPrimitive(text)
        val attachments = buildList {
            base.imagePath?.let { add("Фото условия" to it) }
            base.steps.forEach { step -> step.images.forEach { add("Материал шага «${step.title}»" to it) } }
            base.followUps.forEach { f ->
                f.steps.forEach { step -> step.images.forEach { add("Дополнение «${f.question}», шаг «${step.title}»" to it) } }
            }
        }
        if (attachments.isEmpty()) return JsonPrimitive(text)
        // JSON + base64 duplicate bytes in memory. Reject excessive context explicitly before POST.
        var remaining = 20L * 1024 * 1024
        val seen = mutableSetOf<File>()
        return buildJsonArray {
            add(textPart(text))
            attachments.forEach { (label, path) ->
                try {
                    val source = File(path).canonicalFile
                    if (!seen.add(source)) return@forEach
                    if (!source.isFile) throw IOException("Missing attachment")
                    if (source.length() > remaining) throw DocumentException("Фотографии решения слишком велики для дополнения (больше 20 МБ). Уменьшите изображения или добавьте условие текстом.")
                    val bytes = source.inputStream().buffered().use { input ->
                        ByteArrayOutputStream().use { output ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                remaining -= read
                                if (remaining < 0) throw DocumentException("Фотографии решения слишком велики для дополнения (больше 20 МБ).")
                                output.write(buffer, 0, read)
                            }
                            output.toByteArray()
                        }
                    }
                    add(textPart(label))
                    add(imagePart(Base64.getEncoder().encodeToString(bytes)))
                } catch (_: IOException) {
                    throw DocumentException("Не удалось прочитать фотографии решения. Восстановите вложения или добавьте условие текстом.")
                }
            }
        }
    }

    /** Прежний ответ в том виде, в каком модель его прислала: так она продолжит в том же формате. */
    private fun turnJson(problem: String, answer: String, steps: List<SolutionStep>) = buildJsonObject {
        put("problem", problem)
        put("answer", answer)
        putJsonArray("steps") {
            steps.forEach { step ->
                add(buildJsonObject {
                    put("title", step.title)
                    step.plot?.let { plot ->
                        val encoded = json.encodeToJsonElement(Plot.serializer(), plot)
                        if (encoded.toString().length <= 4000) put("plot", encoded)
                    }
                    // Код схемы большой, а для продолжения разговора хватит упоминания.
                    put("content", if (step.svg != null) step.content + "\n[схема]" else step.content)
                })
            }
        }
    }.toString()

    private fun systemMessage(settings: ApiSettings) = message(
        "system",
        JsonPrimitive(listOf(settings.systemPrompt.trimEnd(), SOLUTION_STEPS_RULE, FORMULA_RULE, PLOT_RULE, SCHEME_RULE).joinToString("\n")),
    )

    private fun message(role: String, content: JsonElement) = buildJsonObject {
        put("role", role)
        put("content", content)
    }

    private suspend fun complete(settings: ApiSettings, messages: JsonArray, libraryTools: LibraryTools? = null,
        forceSearch: Boolean, progress: suspend (LibraryAgentReport) -> Unit, task: String): SolutionPayload {
        requireImageSupport(settings, messages)
        if (libraryTools != null) {
            if (settings.apiKey.isBlank()) throw ApiConfigurationException("API-ключ не задан. Откройте настройки и введите ключ.")
            val adapter = apiAdapter(settings)
            if (!adapter.chatToolsSupported) throw ApiConfigurationException("Эта модель OpenAI не поддерживает инструменты через Chat Completions. Выберите совместимую модель или выключите поиск агентом.")
            val result = LibraryAgentLoop(settings.model, libraryTools,
                { progress(it.redact(settings.apiKey)) },
                { it.redactSecret(settings.apiKey).jsonObject },
                thinkingToolMode = adapter.thinkingToolMode(settings),
                requireReasoning = adapter.requireReasoning,
                autoToolsOnly = adapter.autoToolsOnly) { executeMessage(settings, it) }.run(messages, forceSearch)
            return checkedSolution(settings, result.content, task, result.report, progress)
        }
        fun body(jsonMode: Boolean) = buildJsonObject {
            put("model", settings.model)
            put("messages", messages)
            // Сервер сам гарантирует валидный JSON (OpenAI, Ollama, DeepSeek, Qwen это умеют).
            if (jsonMode) put("response_format", buildJsonObject { put("type", "json_object") })
        }
        val raw = try {
            execute(settings, body(jsonMode = true))
        } catch (e: ApiException) {
            // Не все OpenAI-совместимые серверы знают response_format — повторяем без него.
            if (e.httpCode == 400 || e.httpCode == 422) execute(settings, body(jsonMode = false)) else throw e
        }
        return checkedSolution(settings, raw, task, null, progress)
    }

    /** Одна попытка на все дефекты. Исправление не может заменить решение или исправные рисунки. */
    private suspend fun checkedSolution(
        settings: ApiSettings, raw: String, task: String, report: LibraryAgentReport?,
        progress: suspend (LibraryAgentReport) -> Unit,
    ): SolutionPayload {
        onStage("Проверяю решение")
        val issues = mutableListOf<DrawingIssue>()
        val parsed = redactPayload(parseSolution(raw, issues).copy(agentReport = report), settings.apiKey)
        if (parsed.steps.lastOrNull()?.title == PARTIAL_TITLE) return parsed
        val original = parsed.checkAnswer()
            .verifyContinuous(task).checkInitialValues(task).verifyState(task).verifyHarmonics(task)
        val steps = original.steps.map { step ->
            if (step.content.startsWith("Проверка вычислений.") || step.title.startsWith("Проверка по рекурсии")) step
            else step.checkEqualities()
        }.toMutableList()
        val expected = requiredDrawings(task.ifBlank { original.problem })
        for ((kind, count) in expected.groupingBy { it }.eachCount()) {
            val present = steps.indices.count { i ->
                (if (kind == "plot") steps[i].plot != null else steps[i].svg != null) ||
                    issues.any { it.index == i && it.kind == kind }
            }
            repeat((count - present).coerceAtLeast(0)) {
                issues += DrawingIssue(steps.size, kind, "Отсутствует обязательный рисунок", "")
                steps += StepPayload(if (kind == "plot") "График" else "Схема", "")
            }
        }
        if (issues.isEmpty() || (settings.apiKey.isNotBlank() && raw.contains(settings.apiKey))) return original
        var accounting = original.agentReport
        val fixes = if ((accounting?.posts ?: 0) < 4 && issues.size <= 12) {
            val prompt = buildString {
                appendLine("Исправь только перечисленные рисунки. Верни JSON {\"steps\":[...]} строго по порядку, один объект на дефект. Для plot дай поле plot, для scheme — diagram, control_system или svg. Без текста решения.")
                appendLine(task.take(2000))
                appendLine(original.problem.take(2500))
                appendLine(original.answer.take(1000))
                issues.forEachIndexed { i, issue ->
                    val step = steps[issue.index]
                    appendLine("${i+1}. ${issue.kind}: ${issue.reason}. ${step.title} ${step.content.take(1200)} ${issue.source.take(3000)}")
                }
            }
            val body = buildJsonObject {
                put("model", settings.model)
                putJsonArray("messages") {
                    add(message("system", JsonPrimitive(PLOT_RULE + "\n" + SCHEME_RULE)))
                    add(message("user", JsonPrimitive(prompt)))
                }
            }.redactSecret(settings.apiKey).jsonObject
            accounting = accounting?.copy(posts = accounting.posts + 1)
            accounting?.let { progress(it) }
            try {
                val response = execute(settings, body)
                redactPayload(parseSolution(response), settings.apiKey).steps.takeIf { it.size == issues.size }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } else null
        issues.forEachIndexed { i, issue ->
            val step = steps[issue.index]
            val fix = fixes?.get(i)
            steps[issue.index] = when {
                issue.kind == "plot" && plotError(fix?.plot) == null -> step.copy(plot = fix?.plot)
                issue.kind == "scheme" && validSvg(fix?.svg) -> step.copy(svg = fix?.svg)
                else -> {
                    val name = if (issue.kind == "plot") "график" else "схему"
                    step.copy(content = (step.content + "\n\nНе удалось проверить $name. " + issue.reason + ".").trim(),
                        plot = if (issue.kind == "plot") step.plot?.checkedAnnotations() else step.plot)
                }
            }
        }
        return original.copy(steps = steps, agentReport = accounting)
    }

    /** A provider may echo credentials in its response; none may reach history or checkpoints. */
    private fun redactPayload(payload: SolutionPayload, secret: String): SolutionPayload {
        if (secret.isBlank()) return payload
        fun clean(value: String) = value.replace(secret, "[скрыто]")
        return payload.copy(problem = clean(payload.problem), answer = clean(payload.answer),
            steps = payload.steps.map { step -> step.copy(title = clean(step.title), content = clean(step.content),
                svg = step.svg?.let(::clean), plot = step.plot?.let {
                    plotJson.decodeFromJsonElement(Plot.serializer(), json.encodeToJsonElement(Plot.serializer(), it).redactSecret(secret))
                }) }, agentReport = payload.agentReport?.redact(secret))
    }

    /**
     * Сообщение с задачей: сначала шаблон (требования и примеры), потом формат, потом сама задача.
     * Рядом с картинками примеров и образца явно сказано, какое фото — новая задача.
     */
    internal fun taskContent(
        images: List<String>,
        text: String?,
        formatText: String?,
        formatSampleBase64: String?,
        template: TemplatePrompt?,
    ): JsonArray = buildJsonArray {
        if (template != null) {
            templateParts(template).forEach { add(it) }
        }
        val hasFormat = !formatText.isNullOrBlank() || formatSampleBase64 != null
        if (hasFormat) {
            add(textPart(formatInstructions(formatText, formatSampleBase64 != null)))
            if (formatSampleBase64 != null) add(imagePart(formatSampleBase64))
        }
        val hasContext = hasFormat || template != null
        val task = when {
            text != null -> if (hasContext) "Новая задача: $text" else text
            images.size > 1 -> "Реши задачу со страниц документа на следующих изображениях."
            // Рядом с образцами нужно явно указать, какое фото — задача.
            hasContext -> "Новая задача, которую нужно решить, — на следующем фото."
            else -> "Реши задачу на фото."
        }
        add(textPart(task))
        images.forEach { add(imagePart(it)) }
    }

    /** [followUp] — шаблон к дополнению: ответить на него так же, как в примерах. */
    private fun templateParts(t: TemplatePrompt, followUp: Boolean = false): List<JsonObject> = buildList {
        add(
            textPart(
                buildString {
                    if (followUp) {
                        append("Ответ на дополнение дай по шаблону «${t.name}»: тем же способом и в том же ")
                        append("оформлении, что в примерах ниже; примеры решать не нужно.")
                    } else {
                        append("Это задача по шаблону «${t.name}». Реши её тем же способом и оформи так же, ")
                        append("как в примерах ниже; примеры решать не нужно.")
                    }
                    if (t.requirements.isNotBlank()) {
                        append("\n\nТребования к таким задачам:\n")
                        append(t.requirements)
                    }
                },
            ),
        )
        t.examples.forEachIndexed { i, ex ->
            val n = i + 1
            if (ex.condition.isNotBlank() || ex.conditionImages.isNotEmpty()) {
                add(textPart("Пример $n. Условие:" + if (ex.condition.isNotBlank()) "\n${ex.condition}" else " на фото ниже."))
                ex.conditionImages.forEach { add(imagePart(it)) }
            }
            if (ex.solution.isNotBlank() || ex.solutionImages.isNotEmpty()) {
                add(textPart("Пример $n. Решение:" + if (ex.solution.isNotBlank()) "\n${ex.solution}" else " на фото ниже."))
                ex.solutionImages.forEach { add(imagePart(it)) }
            }
        }
    }

    private fun textPart(text: String) = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    private fun imagePart(base64: String) = buildJsonObject {
        put("type", "image_url")
        put("image_url", buildJsonObject {
            put("url", "data:image/jpeg;base64,$base64")
        })
    }

    private fun formatInstructions(formatText: String?, hasSample: Boolean) = buildString {
        appendLine("Пользователь задал свой формат решения. Реши задачу именно так и оформи решение строго в этом формате:")
        appendLine("- используй тот способ решения, который указан, даже если есть более короткий;")
        appendLine("- каждый раздел или шаг формата — отдельный элемент steps: title — название раздела так, как оно записано в формате, content — его содержание;")
        appendLine("- в answer — итоговый ответ;")
        append("- ответ по-прежнему верни одним JSON-объектом.")
        if (!formatText.isNullOrBlank()) {
            appendLine()
            appendLine()
            appendLine("Требования пользователя к решению:")
            append(formatText.trim())
        }
        if (hasSample) {
            appendLine()
            appendLine()
            append(
                "Следующее изображение — образец оформления. Повтори его структуру, порядок разделов, " +
                    "обозначения и стиль записи. Задачу с образца решать не нужно.",
            )
        }
    }

    /**
     * Короткий запрос перед решением: модель читает задачу (фото, текст или документ) и называет её тип
     * и подходящие разделы [sections], чтобы найти в библиотеке похожие. Рассуждения выключены: ответ
     * нужен быстрый и дешёвый, а решать задачу здесь не нужно.
     */
    suspend fun describeTask(settings: ApiSettings, images: List<String>, text: String?, sections: List<String>): TaskDescription =
        withContext(Dispatchers.IO) {
            val quick = settings.copy(thinkingEnabled = false)
            val messages = buildJsonArray {
                add(message("system", JsonPrimitive(DESCRIBE_RULE)))
                add(message("user", buildJsonArray {
                    add(textPart(describeInstructions(sections)))
                    if (!text.isNullOrBlank()) add(textPart("Новая задача:\n" + text.take(MAX_DESCRIBE_TEXT)))
                    if (images.isNotEmpty()) add(textPart(if (text.isNullOrBlank()) "Новая задача — на фото ниже." else "Фото к новой задаче:"))
                    images.forEach { add(imagePart(it)) }
                }))
            }
            requireImageSupport(quick, messages)
            fun body(jsonMode: Boolean) = buildJsonObject {
                put("model", quick.model)
                put("messages", messages)
                if (jsonMode) put("response_format", buildJsonObject { put("type", "json_object") })
            }
            val raw = withModelLimit(quick) {
                try {
                    execute(quick, body(jsonMode = true))
                } catch (e: ApiException) {
                    if (e.httpCode == 400 || e.httpCode == 422) execute(quick, body(jsonMode = false)) else throw e
                }
            }
            val found = parseTaskDescription(raw)
            if (settings.apiKey.isBlank()) found else {
                fun clean(value: String) = value.replace(settings.apiKey, "[скрыто]")
                TaskDescription(clean(found.condition), clean(found.topic), found.keywords.map(::clean), found.sections.map(::clean))
            }
        }

    private fun describeInstructions(sections: List<String>) = buildString {
        appendLine("Прочитай новую задачу и верни JSON-объект:")
        appendLine("{\"condition\": \"условие задачи полностью, как написано; формулы — в LaTeX между $ и $\",")
        appendLine(" \"topic\": \"тип задачи одной фразой: что дано, что найти и каким методом такие задачи решают\",")
        appendLine(" \"keywords\": [\"5–12 слов и коротких терминов, которыми такие задачи называют в учебниках, включая метод решения и синонимы\"],")
        appendLine(" \"sections\": [\"до 3 разделов из списка ниже, задачи которых решаются тем же способом, — название точно как в списке; [], если подходящих нет\"]}")
        appendLine()
        appendLine("Разделы библиотеки:")
        sections.take(MAX_DESCRIBE_SECTIONS).forEach { appendLine("- " + it.take(150)) }
    }

    /** Разбор так же снисходителен, как у решения: обёртки, неэкранированный LaTeX, строка вместо списка. */
    internal fun parseTaskDescription(raw: String): TaskDescription {
        val text = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) throw ApiException("Модель вернула ответ не в формате JSON")
        val repaired = JSON_ESCAPE.replace(text.substring(start, end + 1)) { m -> if (m.groups[2] != null) m.value else "\\" + m.value }
        val obj = try {
            json.parseToJsonElement(repaired).jsonObject
        } catch (e: Exception) {
            throw ApiException("Не удалось разобрать ответ модели")
        }
        fun string(key: String, limit: Int) = (obj[key] as? JsonPrimitive)?.contentOrNull.orEmpty().replace("`", "").trim().take(limit)
        fun list(key: String, count: Int, limit: Int): List<String> = when (val value = obj[key]) {
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> value.contentOrNull.orEmpty().split(',', ';', '\n')
            else -> emptyList()
        }.map { it.trim().take(limit) }.filter { it.isNotEmpty() }.distinct().take(count)
        return TaskDescription(string("condition", 4_000), string("topic", 300), list("keywords", 20, 60), list("sections", 5, 200))
    }

    suspend fun testConnection(settings: ApiSettings): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("model", settings.model)
            put("max_tokens", 16)
            putJsonArray("messages") {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", "Ответь одним словом: ок")
                })
            }
        }
        execute(settings, body)
        "Соединение успешно: модель отвечает"
    }

    private suspend fun execute(settings: ApiSettings, body: JsonObject): String =
        (executeMessage(settings, body)["content"] as? JsonPrimitive)?.contentOrNull ?: throw ApiException("Модель вернула пустой ответ")

    private suspend fun executeMessage(settings: ApiSettings, body: JsonObject): JsonObject {
        if (settings.apiKey.isBlank()) {
            throw ApiConfigurationException("API-ключ не задан. Откройте настройки и введите ключ.")
        }
        val url = apiEndpoint(settings.baseUrl)
        val mimo = settings.isMimo()
        val payload = if (mimo) JsonObject(body + ("stream" to JsonPrimitive(true))) else body
        onStage(if (mimo) "Жду ответа MiMo" else "Жду ответа модели")
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${settings.apiKey}")
            .post(configuredApiBody(settings, payload).toString().toRequestBody("application/json".toMediaType()).oneShot())
            .build()
        val call = (if (mimo) mimoHttp else chatHttp).newCall(request)
        val resp = call.awaitResponse(if (mimo) settings.apiKey else null, onStage)
        resp.streamed?.let { return it }
        val respBody = resp.body
        if (!resp.isSuccessful) {
            val apiMessage = try {
                json.parseToJsonElement(respBody).jsonObject["error"]
                    ?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
            } catch (e: Exception) {
                null
            }
            throw ApiException("Ошибка API (HTTP ${resp.code}): ${apiMessage ?: respBody.take(300)}", resp.code)
        }
        val root = try {
            json.parseToJsonElement(respBody).jsonObject
        } catch (e: Exception) {
            throw ApiException("Сервер вернул некорректный ответ")
        }
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        return choice?.get("message") as? JsonObject ?: throw ApiException("Модель вернула пустой ответ")
    }

    // OkHttp's HTTP follow-ups (e.g. 503 Retry-After: 0) otherwise replay even with
    // retryOnConnectionFailure(false). Only the counted application fallback may send again.
    private fun RequestBody.oneShot(): RequestBody {
        val delegate = this
        return object : RequestBody() {
            override fun contentType() = delegate.contentType()
            override fun contentLength() = delegate.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
        }
    }

    internal fun parseSolution(raw: String, issues: MutableList<DrawingIssue>? = null): SolutionPayload {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```json").removePrefix("```").trim()
            if (text.endsWith("```")) text = text.dropLast(3).trim()
        }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) throw ApiException("Модель вернула ответ не в формате JSON")
        text = text.substring(start)

        // Модели нередко не экранируют «\» в LaTeX (\omega, \frac) — экранируем сами. Правильный JSON
        // от этого не меняется: допустимые escape остаются как есть.
        val repaired = JSON_ESCAPE.replace(text) { m -> if (m.groups[2] != null) m.value else "\\" + m.value }
        var partial = false
        val obj = try {
            json.parseToJsonElement(repaired.substringBeforeLast('}') + "}").jsonObject
        } catch (e: Exception) {
            val prefix = completeStepPrefix(repaired)
            partial = true
            prefix?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
                ?: throw ApiException("Не удалось разобрать ответ модели")
        }
        // Обратные кавычки markdown на экране только мешают.
        fun clean(s: String) = s.replace("`", "").trim()
        val problem = obj["problem"]?.jsonPrimitive?.contentOrNull?.let(::clean) ?: "Условие не распознано"
        val answer = obj["answer"]?.jsonPrimitive?.contentOrNull?.let(::clean) ?: "—"
        val steps = mutableListOf<StepPayload>()
        fun addStep(el: JsonObject, title: String) {
            val plotSource = el["plot"]?.takeUnless { it == JsonNull }
            val schemeSource = listOf("diagram", "control_system", "svg", "scheme").firstNotNullOfOrNull { key ->
                el[key]?.takeUnless { it == JsonNull }
            }
            val rawContent = (el["content"] as? JsonPrimitive)?.contentOrNull?.let(::clean).orEmpty()
            val embedded = extractPlots(rawContent)
            val sources = (listOfNotNull(plotSource) + (el["plots"] as? JsonArray).orEmpty() + embedded.plots).distinct()
            val graphs = sources.flatMap { source ->
                val parsed = plot(source)
                if (parsed == null) listOf(source to null)
                else parsed.separateCharacteristics().map { source to it }
            }
            val drawing = if (schemeSource is JsonObject) runCatching {
                if ("kind" in schemeSource) plotJson.decodeFromJsonElement(SignalDiagram.serializer(), schemeSource).render()
                else json.decodeFromJsonElement(ControlSystem.serializer(), schemeSource).render()
            }.getOrNull() else svg(schemeSource)
            val badScheme = issues != null && schemeSource != null && !validSvg(drawing)
            if (badScheme) issues?.add(DrawingIssue(steps.size, "scheme", "Проверь связи, знаки и формат схемы", schemeSource.toString()))
            val stepTitle = (el["title"] as? JsonPrimitive)?.contentOrNull?.let(::clean) ?: title
            repeat(maxOf(1, graphs.size)) { index ->
                val pair = graphs.getOrNull(index)
                val source = pair?.second
                // Годограф W(jω) и годограф характеристического полинома — разные рисунки.
                val response = source?.title?.contains("W(jω)", true) == true &&
                    source.x.label?.contains("Re W", true) == true && source.y.label?.contains("Im W", true) == true
                fun caption(s: String) = if (response) s.replace("Годограф Михайлова", "АФЧХ", true) else s
                val graph = if (response) source?.copy(title = source.title?.let(::caption)) else source
                val normalized = graph?.phaseTrajectory(stepTitle)
                val conflicts = normalized?.tableConflicts().orEmpty()
                val checked = normalized?.withoutConflicts(conflicts)?.checkedAnnotations()
                val dropped = graph != null && checked != null && checked.annotations.size < graph.annotations.size
                val content = listOfNotNull(
                    embedded.content.takeIf { index == 0 },
                    conflicts.values.joinToString("\n").takeIf { it.isNotBlank() },
                ).joinToString("\n\n")
                if (issues != null && pair != null) {
                    val error = if (dropped && checked?.annotations?.isEmpty() == true && graphs.size == 1)
                        plotError(graph) else plotError(checked)
                    if (error != null) issues += DrawingIssue(steps.size, "plot", error, pair.first.toString())
                }
                steps += StepPayload(
                    title = if (index == 0 && ('$' !in stepTitle || checked?.title.isNullOrBlank())) caption(stepTitle)
                        else checked?.title ?: "График",
                    content = content,
                    plot = checked, svg = drawing.takeIf { index == 0 && !badScheme },
                )
            }
        }
        (obj["steps"] as? JsonArray)?.forEach { el ->
            if (el is JsonObject) addStep(el, "Шаг")
            else if (el is JsonPrimitive) addStep(buildJsonObject { put("content", el) }, "Шаг")
        }
        for (el in listOfNotNull(obj["plot"]) + ((obj["plots"] as? JsonArray) ?: emptyList())) {
            if (el != JsonNull) addStep(buildJsonObject { put("plot", el) }, plot(el)?.title ?: "График")
        }
        val scheme = obj.filter { (k,v) -> k in setOf("diagram", "control_system", "svg", "scheme") && v != JsonNull }
        if (scheme.isNotEmpty()) addStep(JsonObject(scheme), "Схема")
        if (partial) {
            steps += StepPayload(PARTIAL_TITLE, "Сохранены только завершённые шаги. Решение может быть неполным.")
            return SolutionPayload(problem, "Неполный ответ", steps)
        }
        return SolutionPayload(problem, answer, steps)
    }
}

private data class HttpResponse(
    val code: Int,
    val isSuccessful: Boolean,
    val body: String,
    val streamed: JsonObject? = null,
)

/** Читает тело в callback OkHttp; отмена корутины закрывает сокет и освобождает response. */
private suspend fun Call.awaitResponse(streamKey: String?, onStage: (String) -> Unit): HttpResponse = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (!continuation.isActive) {
                response.close()
                return
            }
            val result = try {
                response.use {
                    val body = it.body
                    if (streamKey != null && it.isSuccessful && body != null &&
                        body.contentType()?.subtype == "event-stream") {
                        HttpResponse(it.code, true, "", readMimoStream(body.source(), streamKey, onStage))
                    } else HttpResponse(it.code, it.isSuccessful, body?.string().orEmpty())
                }
            } catch (e: Exception) {
                continuation.resumeWithException(e)
                return
            }
            continuation.resume(result)
        }
    })
}
