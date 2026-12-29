package com.smartcalc.app.data.request

import android.content.Context
import android.net.Uri
import com.smartcalc.app.GenerationService
import com.smartcalc.app.data.DocumentException
import com.smartcalc.app.data.DocumentReader
import com.smartcalc.app.data.DiagramLabel
import com.smartcalc.app.data.ImageUtils
import com.smartcalc.app.data.renderDiagram
import com.smartcalc.app.data.api.ApiException
import com.smartcalc.app.data.api.ApiConfigurationException
import com.smartcalc.app.data.api.LibraryAgentException
import com.smartcalc.app.data.library.agent.LibraryCatalog
import com.smartcalc.app.data.library.agent.LibrarySearchIndex
import com.smartcalc.app.data.library.agent.LibraryAgentReport
import com.smartcalc.app.data.api.OpenAiClient
import com.smartcalc.app.data.api.SolutionPayload
import com.smartcalc.app.data.api.TemplatePrompt
import com.smartcalc.app.data.format.FormatStore
import com.smartcalc.app.data.format.SolutionFormat
import com.smartcalc.app.data.history.FollowUp
import com.smartcalc.app.data.history.HistoryStore
import com.smartcalc.app.data.history.Solution
import com.smartcalc.app.data.history.SolutionVersion
import com.smartcalc.app.data.history.SolutionStep
import com.smartcalc.app.data.search.SimilarTasks
import com.smartcalc.app.data.session.SessionStore
import com.smartcalc.app.data.session.SolutionSession
import com.smartcalc.app.data.settings.ApiSettings
import com.smartcalc.app.data.template.TaskTemplate
import com.smartcalc.app.data.template.TemplateExample
import com.smartcalc.app.data.template.TemplateStore
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Новая задача до отправки: подбор похожих задач читает её заранее, запрос получает уже прочитанное. */
sealed interface TaskInput {
    data class Text(val problem: String) : TaskInput
    class Image(val jpeg: ByteArray) : TaskInput
    data class Gallery(val uri: Uri) : TaskInput
    data class Document(val uri: Uri) : TaskInput
}

/** Application-owned input preparation, execution and recovery. Credentials never enter the journal. */
class GenerationController internal constructor(
    scope: CoroutineScope,
    private val history: HistoryStore,
    sessions: SessionStore,
    private val currentFormat: () -> SolutionFormat,
    private val readFormatSample: suspend (SolutionFormat) -> ByteArray?,
    private val loadTemplatePrompt: suspend (TaskTemplate) -> TemplatePrompt,
    private val libraryCatalog: suspend () -> LibraryCatalog,
    requestDirectory: File,
    private val startService: () -> Unit,
    private val loadGallery: suspend (Uri) -> ByteArray,
    private val loadDocument: suspend (Uri) -> PreparedRequest,
    private val sessionActions: SolutionSession = SolutionSession(sessions),
) {
    constructor(context: Context, scope: CoroutineScope, history: HistoryStore, sessions: SessionStore,
        formats: FormatStore, templates: TemplateStore,
        libraryCatalog: suspend () -> LibraryCatalog,
        sessionActions: SolutionSession = SolutionSession(sessions),
    ) : this(scope, history, sessions, { formats.format.value }, { formats.readSample(it) },
        { templatePrompt(templates, it) }, libraryCatalog, context.noBackupFilesDir,
        { GenerationService.start(context) }, { ImageUtils.compressUri(context, it) }, { uri ->
            val document = DocumentReader.read(context, uri)
            PreparedRequest(text = document.text?.let { "Задача из документа «${document.name}»:\n$it" },
                images = document.images.map(::encode))
        }, sessionActions)

    private val libraryIndex = LibrarySearchIndex()
    private val files = RequestFiles(File(requestDirectory, "request"))
    private val journal = RequestJournal(File(requestDirectory, "request.json"))
    val runner = RequestRunner<Solution>(scope, journal,
        commit = { id, solution ->
            files.saveResult(id, solution)
            publishResult(id, solution)
        },
        recoverResult = { record ->
            files.readResult(record.id)?.takeIf {
                !record.followUp || history.items.value.any { it.id == record.baseSolutionId }
            }?.let { publishResult(record.id, it) }
        },
        describeError = ::requestError,
        cleanup = files::clear,
    )
    val state = runner.state

    init {
        scope.launch {
            state.collect { record ->
                if (record != null) {
                    val id = if (record.status == RequestStatus.SUCCEEDED) record.resultSolutionId else record.baseSolutionId
                    val solution = history.items.value.firstOrNull { it.id == id }
                    sessionActions.updateFromRequest(solution, record.unread)
                }
            }
        }
    }

    /** Подпись на дисплее, пока задача решается. */
    fun caption(input: TaskInput) = when (input) {
        is TaskInput.Text -> input.problem
        is TaskInput.Image, is TaskInput.Gallery -> "Задача с фото"
        is TaskInput.Document -> "Задача из документа"
    }

    suspend fun load(input: TaskInput): PreparedRequest = withContext(Dispatchers.IO) {
        when (input) {
            is TaskInput.Text -> PreparedRequest(text = input.problem)
            is TaskInput.Image -> PreparedRequest(images = listOf(encode(input.jpeg)))
            is TaskInput.Gallery -> PreparedRequest(images = listOf(encode(loadGallery(input.uri))))
            is TaskInput.Document -> loadDocument(input.uri)
        }
    }

    /** [prepared] — задача, уже прочитанная при подборе примеров: второй раз её не читаем. */
    fun solve(input: TaskInput, template: TaskTemplate?, config: ApiSettings?, prepared: PreparedRequest? = null) =
        submit(config, caption(input), (input as? TaskInput.Text)?.problem, template = template) { prepared ?: load(input) }

    fun solveVariant(problem: String, original: TemplateExample, includeReferenceImages: Boolean,
        labels: List<DiagramLabel>, config: ApiSettings?) {
        val template = SimilarTasks.variantTemplate(original, includeReferenceImages)
        val text = problem.trim().ifEmpty { "Реши задачу по изменённой схеме." }
        submit(config, text, text, template = template) {
            val edits = labels.groupBy { it.path }
            val images = if (edits.isEmpty()) emptyList() else {
                val paths = (original.conditionImages + original.solutionImages.filter { it in edits }).distinct()
                paths.map { path ->
                    val bitmap = renderDiagram(path, edits[path].orEmpty())
                    try { encode(ImageUtils.compressBitmap(bitmap)) } finally { bitmap.recycle() }
                }
            }
            val task = if (images.isEmpty()) text else "$text\nИспользуй обозначения на приложенных схемах этого варианта."
            PreparedRequest(text = task, images = images)
        }
    }

    fun followUp(question: String, base: Solution, template: TaskTemplate?, config: ApiSettings?) {
        val reading = sessionActions.state.value.reading
        val model = reading.solutionId == base.id && reading.showModel == true
        submit(config, question, question, base, template) {
            PreparedRequest(text = question, base = base, useModelSteps = model)
        }
    }

    internal fun submit(
        config: ApiSettings?,
        caption: String,
        retry: String? = null,
        base: Solution? = null,
        template: TaskTemplate? = null,
        load: suspend () -> PreparedRequest,
    ) {
        // The caller supplies its loaded immutable settings synchronously at the submit boundary.
        // Credentials remain only in this attempt's closure, never in input/checkpoint/journal.
        val format = currentFormat()
        val record = RequestRecord(UUID.randomUUID().toString(), RequestStatus.PREPARING, caption,
            retryText = retry, followUp = base != null, baseSolutionId = base?.id,
            requiresChosenExamples = template?.id == SimilarTasks.TEMPLATE_ID)
        runner.start(record, startService) {
            val attemptSettings = requireAttemptSettings(config)
            val input = withContext(Dispatchers.IO) {
                load().copy(
                    template = template?.let { loadTemplatePrompt(it) }, templateId = template?.id,
                    formatText = format.text.takeIf { it.isNotBlank() },
                    formatSample = if (base == null) readFormatSample(format)?.let(::encode) else null,
                    formatSummary = format.summary.takeIf { format.isSet },
                )
            }
            files.saveInput(record.id, input)
            execute(record, input, attemptSettings)
        }
    }

    fun retry(config: ApiSettings?) {
        val previous = state.value?.takeIf { !it.active && it.error != null } ?: return
        // The caller supplies a fresh snapshot for this explicit retry.
        // Keep the logical ID so a process death cannot strand an older payload/checkpoint.
        val record = previous.copy(status = RequestStatus.PREPARING, error = null,
            resultSolutionId = null, unread = false,
            startedAt = maxOf(System.currentTimeMillis(), previous.startedAt + 1))
        runner.start(record, startService) {
            // A server response may already be checkpointed even if saving history failed.
            // Finish local publication instead of sending another paid POST.
            val checkpoint = files.readResult(previous.id)
            if (checkpoint != null) {
                files.readInput(previous.id)?.let { files.saveInput(record.id, it) }
                return@start checkpoint
            }
            val attemptSettings = requireAttemptSettings(config)
            val savedInput = files.readInput(previous.id)
            if (savedInput == null && previous.requiresChosenExamples) {
                throw DocumentException("Не удалось сохранить выбранный пример. Выберите его заново.")
            }
            val input = savedInput ?: previous.retryText?.let { text ->
                val base = previous.baseSolutionId?.let { id -> history.items.value.firstOrNull { it.id == id } }
                if (previous.followUp && base == null) throw DocumentException("Исходное решение удалено. Создайте новую задачу.")
                PreparedRequest(text = text, base = base)
            } ?: throw DocumentException("Не удалось сохранить вложение. Выберите фото или документ заново.")
            if (input.base != null && history.items.value.none { it.id == input.base.id }) {
                throw DocumentException("Исходное решение удалено. Создайте новую задачу.")
            }
            files.saveInput(record.id, input)
            execute(record, input, attemptSettings)
        }
    }

    private suspend fun execute(record: RequestRecord, input: PreparedRequest, config: ApiSettings): Solution {
        val id = record.id
        fun SolutionPayload.toSolution() = Solution(id = id, problem = problem, answer = answer,
            steps = steps.map { SolutionStep(it.title, it.content, it.plot, it.svg) },
            format = input.formatSummary, template = input.template?.name, templateId = input.templateId,
            agentReport = agentReport, parallelAnswers = parallelAnswers)
        val client = OpenAiClient(onCalculated = { calculated ->
            // Keep one history ID across both results, even if the user cancels while MiMo is working.
            val preview = calculated.toSolution()
            history.update(preview)
            runner.showPreview(record, preview)
        }, onStage = { runner.report(record, it) })
        val base = input.base
        // Примеры уже выбраны пользователем: агенту искать их ещё раз незачем.
        val tools = if (input.templateId == SimilarTasks.TEMPLATE_ID) null else withContext(Dispatchers.IO) {
            libraryToolsForRequest(config.libraryToolsEnabled, input.text.orEmpty(), libraryIndex, libraryCatalog)
        }
        files.saveAgentReport(id, LibraryAgentReport())
        val progress: suspend (LibraryAgentReport) -> Unit = { files.saveAgentReport(id, it) }
        val payload = if (base != null) client.followUp(config, SolutionVersion(base, input.useModelSteps).solution, input.text.orEmpty(), input.template, tools, progress)
        else client.solve(config, input.images, input.text, input.formatText, input.formatSample, input.template, tools, progress)
        runner.report(record, "Сохраняю решение")
        return if (base != null) {
            val steps = payload.steps.map { SolutionStep(it.title, it.content, it.plot, it.svg) }
            if (history.items.value.none { it.id == base.id }) throw DocumentException("Исходное решение удалено.")
            base.copy(followUps = base.followUps + FollowUp(input.text.orEmpty(), payload.answer, steps,
                template = input.template?.name, agentReport = payload.agentReport), templateId = input.templateId ?: base.templateId)
        } else payload.toSolution()
    }

    private suspend fun publishResult(id: String, solution: Solution): String {
        val ready = if (solution.imagePath == null && solution.followUps.isEmpty()) {
            val image = files.readInput(id)?.images?.firstOrNull()
            if (image == null) solution else solution.copy(imagePath =
                history.saveImage(Base64.getDecoder().decode(image), stableId = solution.id))
        } else solution
        try {
            if (!history.update(ready, requireExisting = ready.followUps.isNotEmpty())) {
                throw DocumentException("Исходное решение удалено. Создайте новую задачу.")
            }
        } catch (error: Exception) {
            // Input + response remain checkpointed, so an unreferenced thumbnail is reproducible.
            if (solution.imagePath == null) ready.imagePath?.let { history.removeImageIfUnreferenced(it) }
            throw error
        }
        return ready.id
    }
}

internal suspend fun templatePrompt(templates: TemplateStore, template: TaskTemplate): TemplatePrompt {
    suspend fun load(paths: List<String>) = paths.mapNotNull { path ->
        val bytes = templates.readImage(path)
        if (bytes == null && template.id == SimilarTasks.TEMPLATE_ID) {
            throw DocumentException("Не удалось прочитать изображение выбранного примера.")
        }
        bytes?.let(::encode)
    }
    return TemplatePrompt(template.name, template.requirements, template.examples.map {
        TemplatePrompt.Example(it.condition, load(it.conditionImages), exampleSolutionText(it), load(it.solutionImages))
    }, isVariant = template.isVariant)
}

private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

private fun requireAttemptSettings(config: ApiSettings?) = config
    ?: throw ApiConfigurationException("Настройки ещё загружаются. Повторите запрос.")

internal fun exampleSolutionText(example: com.smartcalc.app.data.template.TemplateExample): String =
    listOf(example.solution, example.answer.takeIf { it.isNotBlank() }?.let { "Ответ: $it" }.orEmpty())
        .filter { it.isNotBlank() }.joinToString("\n\n")

internal fun requestError(error: Throwable): String = when (error) {
    is DocumentException -> error.message ?: "Не удалось прочитать вложение"
    is ApiConfigurationException -> error.message ?: "Проверьте настройки API."
    is LibraryAgentException -> error.message ?: "Не удалось выполнить поиск агентом. Проверьте поддержку инструментов API."
    is ApiException -> when (error.httpCode) {
        401, 403 -> "Сервер отклонил доступ. Проверьте API-ключ и выбранную модель в настройках."
        429 -> "Лимит запросов исчерпан. Повторите позже."
        null -> "Не удалось получить корректный ответ модели. Проверьте настройки и повторите запрос."
        else -> "Ошибка сервера (HTTP ${error.httpCode}). Можно повторить запрос."
    }
    is UnknownHostException -> "Нет соединения с интернетом"
    is ConnectException -> "Не удалось подключиться к серверу. Проверьте base URL в настройках."
    is com.smartcalc.app.data.api.MimoTimeout -> error.message.orEmpty()
    is SocketTimeoutException -> "Сервер не отвечает (тайм-аут). Можно повторить запрос."
    else -> "Не удалось выполнить запрос. Проверьте соединение и свободное место."
}
