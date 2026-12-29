package com.smartcalc.app.ui.solution

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.smartcalc.app.MainActivity
import com.smartcalc.app.SolutionViewModel
import com.smartcalc.app.data.history.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain

class SolutionVersionDeviceTest {
    private val ui = createAndroidComposeRule<MainActivity>()
    @get:Rule val isolated = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            check(InstrumentationRegistry.getInstrumentation().targetContext.packageName == "com.smartcalc.app.connectionscheck")
        }
    }).around(ui)

    @Test fun switchWholeVersionFromCalculatorStepsAndFullSolution() {
        val pair = ParallelAnswers("Локальный итог", "MiMo", "Итог модели")
        val steps = (1..3).map { SolutionStep("Калькулятор · Расчёт $it", "Локально $it") } +
            (1..4).map { SolutionStep("MiMo · Вывод $it", "Модель $it") }
        val original = Solution(problem = "Линеаризация", answer = pair.combined(), steps = steps, parallelAnswers = pair)
        ui.runOnIdle { ViewModelProvider(ui.activity)[SolutionViewModel::class.java].open(original) }
        fun visible(label: String) {
            ui.waitUntil(5000) { ui.onNodeWithText(label).isDisplayed() }
        }
        fun tap(label: String) = ui.onNodeWithText(label).performClick()
        fun hold(label: String) = ui.onNodeWithText(label).performTouchInput { longClick() }
        fun back() = ui.onNodeWithContentDescription("Назад").performClick()
        tap("MiMo")
        ui.runOnIdle {
            val version = ViewModelProvider(ui.activity)[SolutionViewModel::class.java].version.value!!
            check(version.showModel && version.solution.answer == pair.model && version.solution.steps.size == 4) {
                "selected=${version.showModel}, answer=${version.solution.answer}, steps=${version.solution.steps.size}"
            }
        }
        visible("Итог модели")
        hold("2")
        visible("Модель 2")
        tap("Шаг 2 из 4")
        visible("Вывод 4")
        ui.onNodeWithText("Расчёт 1").assertDoesNotExist()
        tap("Ответ")
        visible("Итог модели")
        tap("Калькулятор")
        visible("Шаг 1 из 3")
        visible("Локально 1")
        back()
        visible("Локальный итог")
        hold("=")
        ui.onNodeWithText("Расчёт 1").assertExists()
        tap("MiMo")
        visible("Вывод 1")
        ui.onNodeWithText("Расчёт 1").assertDoesNotExist()
        back()
        visible("Итог модели")
    }
}
