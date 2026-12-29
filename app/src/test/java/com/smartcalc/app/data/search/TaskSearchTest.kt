package com.smartcalc.app.data.search

import com.smartcalc.app.data.history.Solution
import com.smartcalc.app.data.template.ExampleDraft
import com.smartcalc.app.data.template.ImageDraft
import com.smartcalc.app.data.template.TaskTemplate
import com.smartcalc.app.data.template.TemplateExample
import com.smartcalc.app.data.template.TemplateKind
import com.smartcalc.app.data.template.TemplateMarkdown
import com.smartcalc.app.data.template.TemplateStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.io.path.createTempDirectory

class TaskSearchTest {

    private fun section(name: String, vararg tasks: Pair<String, String>) = TaskTemplate(
        id = name,
        name = name,
        examples = tasks.map { (condition, solution) -> TemplateExample(condition = condition, solution = solution) },
    )

    private val base = listOf(
        section(
            "Кинематика",
            "Автомобиль проехал 120 км за 1,5 ч. Найдите среднюю скорость." to "120 / 1.5 = 80\nОтвет: 80 км/ч",
            "Тело падает с высоты 45 м. Найдите время падения." to "t = sqrt(2h/g) = 3\nОтвет: 3 с",
            "Поезд шёл 2 ч со скоростью 60 км/ч. Найдите путь." to "60 * 2 = 120\nОтвет: 120 км",
        ),
        section(
            "Динамика",
            "На тело массой 2 кг действует сила 10 Н. Найдите ускорение." to "a = F/m = 5\nОтвет: 5 м/с²",
        ),
    )

    private fun search(query: String, type: String? = null) =
        TaskSearch.search(TaskSearch.entries(base, emptyList(), emptyList()), query, type)

    @Test
    fun numbersAreNormalized() {
        assertEquals("3.5", TaskSearch.normalizeNumber("3,50"))
        assertEquals("7", TaskSearch.normalizeNumber("007"))
        assertEquals("0.25", TaskSearch.normalizeNumber("0,25"))
        assertEquals("10", TaskSearch.normalizeNumber("10"))
        assertEquals("3", TaskSearch.normalizeNumber("3.0"))
    }

    @Test
    fun wordFormsShareStem() {
        val forms = listOf("скорость", "скорости", "скоростью").map(TaskSearch::stem).toSet()
        assertEquals(1, forms.size)
        assertEquals(TaskSearch.stem("массой"), TaskSearch.stem("масса"))
        assertEquals(TaskSearch.stem("ускорения"), TaskSearch.stem("ускорение"))
    }

    @Test
    fun findsTaskByNumbersFromCondition() {
        val hits = search("120 1,5")
        assertTrue(hits.first().entry.condition.startsWith("Автомобиль"))
        assertEquals(listOf("120", "1,5"), hits.first().matched)
    }

    @Test
    fun conditionNumbersBeatNumbersInsideSolution() {
        // 120 есть в условии первой задачи и только в решении третьей.
        val hits = search("120")
        assertTrue(hits.first().entry.condition.startsWith("Автомобиль"))
        assertTrue(hits.any { it.entry.condition.startsWith("Поезд") })
    }

    @Test
    fun findsByWhatIsAsked() {
        val hits = search("время падения")
        assertTrue(hits.first().entry.condition.startsWith("Тело падает"))
        // Другая форма слова — та же задача.
        assertTrue(search("ускорением").first().entry.condition.contains("ускорение"))
    }

    @Test
    fun typeLimitsResultsAndMatchesByName() {
        val dynamics = search("тело", type = "Динамика")
        assertEquals(listOf("Динамика"), dynamics.map { it.entry.type }.distinct())
        assertEquals(4, search("").size)
        assertEquals(3, search("", type = "Кинематика").size)
        assertTrue(search("динамика").first().entry.type == "Динамика")
    }

    @Test
    fun nothingMatchesNothingFound() {
        assertTrue(search("интеграл 999").isEmpty())
    }

    @Test
    fun taskAttachedToTemplateIsListedOnce() {
        val template = section("Шаблон скорости", base[0].examples[0].condition to base[0].examples[0].solution)
        val entries = TaskSearch.entries(base, listOf(template), emptyList())
        assertEquals(4, entries.size)
        assertEquals(FoundSource.BASE, entries.first().source)
    }

    @Test
    fun repositoryBaseExampleIsSearchable() {
        val examples = File("../examples").takeIf { it.exists() } ?: File("examples")
        val sections = TemplateMarkdown.parse(File(examples, "example-base.md").readText())
        assertEquals(listOf("Кинематика", "Динамика"), sections.map { it.name })
        val entries = TaskSearch.entries(sections, emptyList(), emptyList())

        val fall = FoundSolution.of(TaskSearch.search(entries, "45").first().entry)
        assertEquals("3 с", fall.answer)
        assertEquals(2, fall.steps.size)
        assertEquals("Библиотека · Кинематика", fall.source)

        val block = TaskSearch.search(entries, "ускорение бруска").first().entry
        assertTrue(block.condition.startsWith("Брусок"))
        assertEquals("2 м/с²", FoundSolution.of(block).answer)
    }

    @Test
    fun markdownTasksAreSearchableByNumberWordsAndFormula() {
        val sections = TemplateMarkdown.parse("""
            # Производные
            ## Задача 1
            8.1. Найти производную натурального логарифма $ f(t) = \ln t $.
            ### Решение
            1) Область определения — положительные числа.
            2) Применяем формулу производной логарифма.
            3) Проверяем, что знаменатель не равен нулю.
            Ответ: $ \dfrac{1}{t} $
            ## Задача 2
            8.2. Найти производную показательной функции $ f(t) = e^{\alpha t} $.
            ## Задача 3
            8.3. Найти производную функции $ f(t) = t^2 $.
            ## Задача 4
            8.4. Найти производную функции $ f(t) = t $.
        """.trimIndent())
        assertEquals("Производные", sections.single().name)
        val entries = TaskSearch.entries(sections, emptyList(), emptyList())
        fun first(query: String) = TaskSearch.search(entries, query).first().entry

        val log = first("8.1")
        assertEquals(log, first("натуральный логарифм"))
        val solution = FoundSolution.of(log)
        assertEquals("$ \\dfrac{1}{t} $", solution.answer)
        assertEquals(3, solution.steps.size)
        assertEquals(4, TaskSearch.search(entries, "f(t)").size)
        assertTrue(first("f(t) = t").condition.startsWith("8.4."))
        assertTrue(first("e^(alpha t)").condition.startsWith("8.2."))
    }

    @Test
    fun completeRightHandSideOutranksLongerExpression() {
        val tasks = section("Системы", "x2′=−x1−2x2+u+v" to "", "x2′=−x1−2x2+u" to "")
        val entries = TaskSearch.entries(listOf(tasks), emptyList(), emptyList())
        val hits = TaskSearch.search(entries, "-x1-2x2+u")
        assertEquals("x2′=−x1−2x2+u", hits.first().entry.condition)
        assertTrue(hits.first().score > hits.last().score)
    }

    @Test
    fun discretizationQueriesRankMatchingSystemsAndDistinguishInputSigns() {
        val systems = TaskTemplate(name = "Дискретизация", examples = (4..10).map { k ->
            TemplateExample(condition = "Выполните дискретизацию системы x1′=x2; x2′=−x1−${k}x2+u.")
        })
        val other = section("Уравнения", "Решение системы x1′=x2; x2′=−x1−4x2−u." to "")
        val entries = TaskSearch.entries(base + other + systems, emptyList(), emptyList())
        for (query in listOf("-x1-4x2+u", "−x₁ − 4x₂ + u", "-x_1-4*x_2+u")) {
            val hits = TaskSearch.search(entries, query)
            assertEquals(query, systems.examples.first().condition, hits.first().entry.condition)
            assertTrue(query, hits.none { it.entry.type == other.name })
        }
        for (query in listOf("дискритизацию системы", "дискретизацию системы", "дискритизация")) {
            val hits = TaskSearch.search(entries, query).take(systems.examples.size)
            assertEquals(query, systems.examples.map { it.condition }, hits.map { it.entry.condition })
            assertTrue(hits.all { it.matched == query.split(" ") })
        }
    }

    @Test
    fun zipImportPreservesSearchableSectionsAnswersAndImages() = runBlocking {
        val root = createTempDirectory("library-search").toFile()
        try {
            val source = TemplateStore(File(root, "source"))
            val photos = (1..3).map { ImageDraft(bytes = byteArrayOf(it.toByte())) }
            source.save(null, "Геометрия", "", listOf(
                ExampleDraft("Найдите площадь квадрата со стороной 6.", photos.take(1),
                    "Возводим сторону в квадрат.", photos, answer = "36"),
            ))
            source.save(null, "Функции", "", listOf(
                ExampleDraft("Найдите значение $ y = \\dfrac{1}{x^{2}+x+1} $ при x = 0.",
                    emptyList(), "Подставляем ноль.\nОтвет: 1", emptyList()),
                ExampleDraft("Найдите четвёртую производную $ y^{(4)} $ для $ y = x^4 $.",
                    emptyList(), "Ответ: 24", emptyList()),
            ))
            val archive = ByteArrayOutputStream()
            source.export(null, archive)
            val library = TemplateStore(File(root, "library"), TemplateKind.LIBRARY)
            val result = library.import(archive.toByteArray().inputStream(), "examples.zip")
            assertEquals(2, result.added)
            val sections = library.items.value
            assertEquals(source.items.value.map { it.id }.toSet(), sections.map { it.id }.toSet())

            val entries = TaskSearch.entries(sections, emptyList(), emptyList())
            assertEquals(3, entries.size)
            fun find(query: String) = FoundSolution.of(TaskSearch.search(entries, query).first().entry)
            val square = find("площадь квадрата")
            assertEquals("36", square.answer)
            assertTrue(File(requireNotNull(square.imagePath)).isFile)
            val images = square.steps.last().images
            assertEquals(3, images.size)
            assertTrue(images.all { File(it).isFile })
            assertEquals("1", find("1/(x^2+x+1)").answer)
            assertEquals("24", find("y^(4)").answer)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun openedBaseTaskIsNotRepeatedFromHistory() {
        val entry = TaskSearch.entries(base, emptyList(), emptyList()).first()
        val opened = FoundSolution.of(entry)
        val other = Solution(problem = "Своя задача 77", answer = "1")
        val entries = TaskSearch.entries(base, emptyList(), listOf(opened, other))
        assertEquals(5, entries.size)
        val history = entries.single { it.source == FoundSource.HISTORY }
        assertEquals(other.id, history.history?.id)
        assertEquals("Своя задача 77", TaskSearch.search(entries, "77").single().entry.condition)
    }
}
