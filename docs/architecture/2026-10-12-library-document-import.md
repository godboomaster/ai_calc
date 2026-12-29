# Устройство импорта документов

Проект интерфейсов от 12 октября 2026 года. Приведены исходные контракты модулей.
[Схема импорта](2026-10-12-library-document-import-design.md) · [Результаты проверок](../library-quality/import-check-2026-10-12.md)

## Ограничения

- Оригинал: 100 МиБ на файл; до 100 выбранных страниц за один импорт; превышение объясняется до обработки.
- DOCX: 8 МиБ XML на часть, 64 МиБ суммарно распакованных данных. Текст: 2 МиБ на единицу локального чтения.
- Растр: до 4 мегапикселей на декодированную страницу; последовательная обработка без загрузки всех страниц.
- Пакет: до 2 растровых страниц или 12 000 Unicode-символов текста, включая перенос незаконченной задачи.
- Запуск: до 10 внешних POST, включая fallback; тайм-аут одного POST — 120 секунд, активного запуска — 8 минут.
- Библиотека: до 500 опубликованных задач в новом сценарии; прежний больший набор не обрезается при миграции.
- Подтверждение разбора не равно «Проверено мной». Неясные знаки/границы блокируют включение, пока замечание не разрешено.
- TXT/Markdown структурированный импорт доступен без сети. При неизвестной поддержке изображений vision-обработка выключена.
- DOCX имеет ссылки на блоки, PDF — реальные страницы от 1, фото — изображения; неизвестные ссылки из ответа модели отклоняются.

## Восстановление после сбоев

- Удаление раздела после публикации и до отметки журнала: восстановление не возвращает удалённые задачи благодаря постоянной квитанции.
- SHA256 совпал, но исходник удалён или повреждён: повторная загрузка восстанавливает байты явно, не считает отсутствующий файл пригодным.
- Край пакета внутри многостраничного решения: перенос входит в общий бюджет, задача остаётся целой либо требует проверки.
- Оригинал выключен после открытия задачи в истории: сохранённый снимок не возвращается в новый поиск, история остаётся читаемой.
- Процесс остановлен после получения ответа, но до checkpoint: никакого автоматического повторного POST.

## Файлы и общие решения

Новые области: `data/library/source/`, `data/library/extract/`, `data/library/importer/`, `ui/library/`.
Модели хранятся в `*Models.kt`, операции с файлами выполняет хранилище, а жизненным циклом
импорта управляют контроллер и служба. `DocumentReader` по-прежнему читает документы для решения одной задачи.

`TemplateExample.answer` хранит отдельный ответ. У `ExampleDraft.answer` значение `null`
сохраняет прежний ответ, пустая строка очищает его. Ключи `ExampleFingerprint` меняются
только для непустых ответов. Экспорт переносит ответ отдельным полем без локальных ссылок.

Локальное хранение: `filesDir/library/sources/<uuid>/original`, производные файлы рядом;
журнал: `filesDir/library/imports/<uuid>/job.json` и приватные файлы черновиков.
Оригиналы и журнал находятся в одной области резервного копирования с библиотекой;
ключи остаются в уже исключённом DataStore. Манифест/журнал с неизвестной схемой или ошибкой чтения
блокирует изменения, а не восстанавливается пустым списком.

Чтобы квитанции переживали последующее удаление задачи, библиотечный `templates.json` мигрирует
из массива в envelope `LibrarySnapshot(schemaVersion=1, sections, importReceipts)` атомарно.
Обычный TemplateStore для шаблонов сохраняет прежний массив. Публичный `items` остаётся списком разделов;
экспорт использует прежний переносимый bundle, а не внутренний envelope. Все библиотечные записи
после миграции сохраняют квитанции.

## Источники и ссылки на фрагменты

- `SourceFormat { PDF, DOCX, JPEG, PNG, TEXT, MARKDOWN }`; `SourceStatus { ACTIVE, DISABLED, DELETED }`.
- `LibrarySource(id, name, format, sizeBytes, sha256, relativePath, segmentCount: Int?, status)`; модели сериализуемы, id — UUID.
- `SourceSegmentRef(sourceId: String, segmentId: String, kind: SegmentKind, ordinal: Int, region: SourceRect? = null)`; `SegmentKind { PDF_PAGE, DOCUMENT_BLOCK, IMAGE }`, ordinal от 1.
- `SourceRect(left: Float, top: Float, right: Float, bottom: Float)` — нормированные 0..1, непустые границы; region отсутствует, если точность не подтверждена.
- `SourceInput(name: String, mime: String?, open: () -> InputStream)`; `SourceCopyResult(source: LibrarySource, duplicate: Boolean)`.
- `LibrarySourceStore(root: File)`: `state: StateFlow<SourceCatalog>`, `suspend fun copy(input: SourceInput): SourceCopyResult`, `suspend fun setEnabled(id: String, enabled: Boolean)`, `suspend fun deleteOriginal(id: String)`, `fun originalFile(id: String): File`, `suspend fun setSegmentCount(id: String, count: Int)`.
- `SourceCatalog(sources: List<LibrarySource>, error: String? = null)`; чтение оригинала проверяет canonical containment и состояние, не принимает пути снаружи.
- `LibraryMetadata.sourceRefs: List<SourceSegmentRef> = emptyList()` и тот же default в `LibraryRevision`; обычная правка сохраняет происхождение и архивирует старые ссылки.

## Текст, DOCX, таблицы и формулы OMML

- `ExtractedSegment(ref: SourceSegmentRef, text: String, imagePaths: List<String>, warnings: List<ExtractionWarning>)`.
- `ExtractionWarning(code: String, detail: String, blocking: Boolean)`; `ExtractionResult(segments: List<ExtractedSegment>, totalSegments: Int, remainingOrdinals: List<Int>)`.
- `TextExtractor.extract(source: LibrarySource, input: InputStream): ExtractionResult`.
- `DocxExtractor.extract(source: LibrarySource, original: File, mediaRoot: File): ExtractionResult`.
- `OmmlText.convert(xml: String): OmmlResult(text: String, warnings: List<ExtractionWarning>)`.
- `StructuredTaskParser.parse(segments: List<ExtractedSegment>): StructuredParseResult`;
  `StructuredParseResult(tasks: List<ParsedTask>, unresolvedSegmentIds: List<String>)`,
  `ParsedTask(condition: String, solution: String, answer: String, refs: List<SourceSegmentRef>, warnings: List<ExtractionWarning>)`.

## PDF, фотографии и диапазоны страниц

- `PageSelection(ordinals: List<Int>)`: непустой, уникальный, возрастающий список от 1, максимум 100.
- `DocumentExtractor`: `suspend fun inspect(source: LibrarySource): Int`,
  `suspend fun extract(source: LibrarySource, selection: PageSelection, onSegment: suspend (ExtractedSegment) -> Unit): ExtractionResult`.
- `PdfExtractor` и `ImageExtractor` реализуют подготовку сегмента с теми же `SourceSegmentRef` и ограничениями размера;
  `DocumentExtractor` маршрутизирует SourceFormat и сохраняет результат до вызова onSegment.

## Распознавание

- `ApiSettings.supportsImages: Boolean = false`, сохраняется отдельно от systemPrompt/ключа.
- `ImportDraft(id: String, revision: Int, condition: String, solution: String, answer: String,
  conditionImages: List<String>, solutionImages: List<String>, refs: List<SourceSegmentRef>,
  warnings: List<ExtractionWarning>, excluded: Boolean)`; `ImportDraft` и ссылки сериализуемы.
- `RecognitionCarry(text: String, refs: List<SourceSegmentRef>)`; `RecognitionBatch(segments: List<ExtractedSegment>, carry: RecognitionCarry?)`.
- `RecognitionResult(drafts: List<ImportDraft>, carry: RecognitionCarry?, warnings: List<ExtractionWarning>)`.
- `RecognitionBatcher.next(segments: List<ExtractedSegment>, carry: RecognitionCarry?): RecognitionBatch?`:
  raster-пакеты до 2 страниц или текстовые до 12_000 символов, без смешения несовместимых режимов;
  полученный текстовый слой raster-страницы служит подсказкой в пределах тех же 12_000 символов.
- `RecognitionHttpResponse(code: Int, body: String)`; `RecognitionTransport.post(settings: ApiSettings, body: JsonObject): RecognitionHttpResponse` — suspend, один вызов = один POST.
- `DocumentRecognizer(transport: RecognitionTransport).recognize(settings: ApiSettings, batch: RecognitionBatch,
  beforePost: suspend () -> Unit, afterPost: suspend (RecognitionHttpResponse) -> Unit): RecognitionResult`:
  beforePost перед КАЖДЫМ POST, afterPost сохраняет ответ до разбора JSON, в том числе при fallback.
- `DocumentRecognizer.parseSaved(batch: RecognitionBatch, response: RecognitionHttpResponse): RecognitionResult`:
  только локальный разбор успешного checkpoint, без settings и сети. Сохранённый HTTP error требует явного process.

## Журнал и контроллер импорта

- `ImportStatus { COPIED, EXTRACTING, RECOGNIZING, REVIEW_REQUIRED, PUBLISHING, READY, PAUSED, FAILED, INTERRUPTED, CANCELLED }`.
- `ImportJob(id, sourceIds: List<String>, selections: Map<String, PageSelection>, status, attempt: Long,
  postsUsed: Int, segments: List<ExtractedSegment>, processedSegmentIds: Set<String>,
  drafts: List<ImportDraft>, carry: RecognitionCarry?,
  activeBatch: RecognitionBatch?, inFlightPost: PostAttempt?, publication: PublicationIntent?,
  receipt: ImportReceipt?, error: String?)`.
- `PostAttempt(number: Int, segmentIds: List<String>, responseRelativePath: String?)`;
  HTTP response сохраняется отдельным атомарным файлом максимум 2 МиБ в каталоге job,
  без URL/ключа/заголовков. Наличие validated responseRelativePath означает завершённый checkpoint.
- `LibraryImportJournal(root: File)`: `jobs: StateFlow<ImportCatalog>`, `suspend fun save(job: ImportJob)`,
  `suspend fun recover()`; `ImportCatalog(jobs: List<ImportJob>, error: String? = null)`.
- `PublicationIntent(commitId: String, jobId: String, sectionId: String, sectionName: String,
  expectedSection: TaskTemplate?, items: List<PublicationItem>)`;
  `PublicationItem(exampleId: String, draftId: String, draftRevision: Int, condition: String, solution: String,
  answer: String, conditionImages: List<String>, solutionImages: List<String>, refs: List<SourceSegmentRef>)`.
- `ImportReceipt(commitId: String, intentSha256: String, sectionId: String, exampleIds: List<String>)`.
- `ImportPublisher`: `suspend fun publish(intent: PublicationIntent): ImportReceipt`, `fun receipt(commitId: String): ImportReceipt?`.
- `LibraryImportController` получает stores/extractor/recognizer/publisher/settings supplier/applicationScope/clock,
  `solutionActive: StateFlow<Boolean>`, hooks `startForeground: () -> Unit` / `stopForeground: () -> Unit`;
  `jobs: StateFlow<ImportCatalog>`; suspend `create(sourceIds: List<String>, selections: Map<String, PageSelection>): String`,
  `process(jobId: String)`, `cancel(jobId: String)`, `saveDraft(jobId: String, draft: ImportDraft, expectedRevision: Int)`,
  `publish(jobId: String, draftIds: List<String>, sectionId: String?, sectionName: String)`;
  process ставит запуск в applicationScope и возвращает управление; это новое явное действие
  с новым лимитом, не автоматический retry. Ограничение 100 страниц применяется суммарно ко всем selections job.
- `ImportDraftEditor.merge(drafts: List<ImportDraft>): ImportDraft`,
  `split(draft: ImportDraft, parts: List<ImportDraft>): List<ImportDraft>` — refs только исходного набора,
  перекрытие ссылок допустимо для разных задач на одной странице, сомнительная граница создаёт warning.

## Публикация задач и фильтрация источников

- `TemplateStore.publishImport(intent: PublicationIntent): ImportReceipt` — suspend, LIBRARY only;
  `TemplateStore.importReceipt(commitId: String): ImportReceipt?` — чтение постоянной квитанции.
- `TemplateImportPublisher` реализует интерфейс `ImportPublisher`, проверяет source refs по текущему каталогу,
  источник не удалён, изображения доступны, затем вызывает TemplateStore.
- `TemplateExample.answer`, `ExampleDraft.answer` из общих решений; `LibraryRevision.answer: String = ""`.
  `LibraryOrigin` получает optional `importJobId/draftId`; обычная правка сохраняет происхождение.
- `TaskSearch.entries(base, templates, history, sources: SourceCatalog = SourceCatalog(emptyList()))`;
  типы первых трёх параметров прежние. Библиотечные refs допускают поиск только по известным ACTIVE sources;
  error каталога исключает только связанные примеры, старые без refs сохраняют прежнюю политику.
- `SearchEntry.answer: String = ""` в конце; FoundSolution предпочитает непустой отдельный ответ,
  иначе использует текущий разбор строки «Ответ». Индексируемый текст включает отдельный ответ.

## Файлы, проверка разбора и просмотр оригинала

- Routes: `library/files`, `library/import`, `library/review/{jobId}`, `library/source/{sourceId}?ordinal={ordinal}`;
  UUID источника и номер выбранного фрагмента, не filesystem path. Навигация использует URI encoding.
- `LibraryImportViewModel` предоставляет state каталогов и suspend-команды controller/source store;
  экран хранит выбранную вкладку/ожидающее действие/camera target через SavedStateHandle,
  долгие операции — applicationScope controller. Состояние решения не используется как UI импорта.
- CameraScreen получает `onImportInput: (suspend (SourceInput) -> Unit)? = null`; callback
  копирует исходный camera-файл до finally/delete. Выбор галереи также передаёт исходный поток
  и имя через SourceInput, до сжатия. Обычный режим решения сохраняет прежний default.
- `ImportReviewState.selectedDraftIds: Set<String>` и `canPublish: Boolean` вычисляются по excluded,
  пустым условиям/решениям, unresolved warnings и доступности ссылок; confirm не ставит verification.

## Проверки

- Повторное копирование исходника сохраняет идентификатор. После перезапуска доступен тот же файл.
- Текст в UTF-8 и Windows-1251, таблицы и формулы DOCX сохраняют порядок. Неподдерживаемые формулы требуют проверки.
- Выбор 100 страниц допустим, 101 — отклоняется. Для многостраничного PDF проверяются ссылки вплоть до последней страницы.
- Отказ HTTP 422 и повтор без `response_format` учитываются как два запроса. Для растрового документа с текстовой моделью запросов нет.
- При перезапуске прерванная операция не отправляется повторно. После десяти попыток обработка приостанавливается.
- Повтор публикации по квитанции не создаёт дубликатов и не восстанавливает удалённую задачу.
- Спорные символы блокируют публикацию до исправления. Правка ответа снимает прежнюю отметку проверки.

Фактические результаты по файлам I01–I14, ограничения API 26 и сценарии восстановления
собраны в [отчёте об импорте](../library-quality/import-check-2026-10-12.md).
