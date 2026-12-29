package com.smartcalc.app.ui.library

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.smartcalc.app.MainActivity
import com.smartcalc.app.SmartCalcApplication
import com.smartcalc.app.data.library.SavedTasks
import com.smartcalc.app.data.template.ExampleDraft
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain

class SavedTasksDeviceTest {
    private val ui = createAndroidComposeRule<MainActivity>()
    @get:Rule val isolatedApp: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            check(InstrumentationRegistry.getInstrumentation().targetContext.packageName == "com.smartcalc.app.connectionscheck")
        }
    }).around(ui)

    @Test fun decimalKeyOpensSavedTasksOnlyInAssistantMode() {
        ui.onNodeWithText("C").performClick()
        for (key in listOf("1", ".", "5")) ui.onNodeWithText(key).performClick()
        ui.onNode(hasText("1.5") or hasText("1,5")).assertIsDisplayed()
        ui.onNodeWithContentDescription("ИИ-помощник").performClick()
        ui.onNodeWithText(".").assertDoesNotExist()
        ui.onNodeWithText("Сохранённые").performClick()
        ui.onNodeWithContentDescription("Назад").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("К калькулятору").performClick()
        ui.onNodeWithText(".").assertIsDisplayed()
        ui.onNode(hasText("1.5") or hasText("1,5")).assertIsDisplayed()
        ui.onNodeWithText("C").performClick()
    }

    @Test fun bookmarkPreviewVariantAndBulkRemoval() {
        val app = ui.activity.application as SmartCalcApplication
        val store = app.libraryStore
        val name = "Закладки ${System.nanoTime()}"
        val drafts = listOf("Первая", "Вторая").map {
            ExampleDraft("$it контрольная", emptyList(), "Ход решения", emptyList(), answer = "42")
        }
        runBlocking { store.save(null, name, "", drafts) }
        val section = store.items.value.first { it.name == name }
        val ids = section.examples.map { it.library!!.id }.toSet()
        val initial = SavedTasks(app).ids.value
        fun tap(label: String) = ui.onNodeWithText(label).performClick()
        fun icon(label: String) = ui.onNodeWithContentDescription(label).performClick()
        try {
            icon("ИИ-помощник")
            tap("Библиотека")
            tap("Задачи")
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(name))
            tap(name)
            repeat(2) { ui.onAllNodesWithContentDescription("Добавить в сохранённые")[0].performClick() }
            ui.runOnIdle { check(SavedTasks(app).ids.value == initial + ids) }
            icon("Назад к разделам")
            icon("Сохранённые")
            tap("Первая контрольная")
            ui.onNodeWithText("Ход решения").assertExists()
            ui.onNodeWithText("Изменить").assertExists()
            ui.onNodeWithText("На калькулятор").assertExists()
            tap("Решить свой вариант")
            ui.onNode(hasSetTextAction()).assertTextContains("Первая контрольная")
            icon("Назад")
            icon("Убрать из сохранённых")
            icon("Добавить в сохранённые")
            icon("Назад к списку")
            tap("Выбрать")
            tap("Первая контрольная")
            tap("Вторая контрольная")
            ui.onNodeWithText("Выбрано: 2").assertExists()
            tap("Убрать")
            ui.runOnIdle {
                check(SavedTasks(app).ids.value == initial)
                check(store.items.value.contains(section))
            }
        } finally {
            ui.runOnIdle { SavedTasks(app).remove(ids) }
            runBlocking { store.delete(section.id, section) }
        }
    }
}
