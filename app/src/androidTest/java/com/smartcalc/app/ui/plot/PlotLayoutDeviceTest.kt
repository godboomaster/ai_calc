package com.smartcalc.app.ui.plot

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.smartcalc.app.MainActivity
import com.smartcalc.app.data.plot.*
import com.smartcalc.app.ui.scheme.SchemeView
import com.smartcalc.app.ui.theme.SmartCalcTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain

class PlotLayoutDeviceTest {
    private val ui = createAndroidComposeRule<MainActivity>()
    @get:Rule val isolatedApp: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            check(InstrumentationRegistry.getInstrumentation().targetContext.packageName == "com.smartcalc.app.connectionscheck")
        }
    }).around(ui)

    @Test fun coordinatesAndFeedbackOnNarrowScreen() {
        val graph = Plot(x = PlotAxis(label = "x", from = "-2", to = "2"), y = PlotAxis("y"),
            series = listOf(PlotSeries(label = "x²", y = "x^2"), PlotSeries(label = "1", y = "1")))
        val svg = ControlSystem(listOf("K₁/(T₁s+1)", "K₂/s"), listOf(ControlSystem.Feedback(2, 1, "-", "H(s)"))).render()
        ui.runOnUiThread {
            ui.activity.setContent {
                SmartCalcTheme {
                    Surface {
                        Column(Modifier.width(320.dp).padding(horizontal = 12.dp, vertical = 40.dp)) {
                            PlotView(graph, MaterialTheme.colorScheme.surfaceVariant)
                            SchemeView(svg, Modifier.padding(top = 16.dp))
                        }
                    }
                }
            }
        }
        ui.onNodeWithText("Пересечение (−1; 1)", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Пересечение (1; 1)", substring = true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Открыть схему на весь экран").assertIsDisplayed()
        if (InstrumentationRegistry.getArguments().getString("inspect") == "true") Thread.sleep(5000)
    }

    @Test fun switchFromDetailToFullRangeAndBack() {
        val graph = Plot(series = listOf(PlotSeries(x = "2-4*t^2", y = "t-2*t^3", from = "0", to = "3")))
        ui.runOnUiThread {
            ui.activity.setContent {
                SmartCalcTheme {
                    Surface {
                        PlotView(graph, MaterialTheme.colorScheme.surfaceVariant, Modifier.padding(24.dp))
                    }
                }
            }
        }
        ui.onNodeWithText("Показать весь график").performClick()
        ui.onNodeWithText("Конец (−34; −51)", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Увеличить важные точки").performClick()
        ui.onNodeWithText("Конец (−34; −51)", substring = true).assertDoesNotExist()
    }

    @Test fun drawLineLabelUndoAndSave() {
        val graph = Plot(x = PlotAxis(from = "-2", to = "2"), series = listOf(PlotSeries(y = "x^2")))
        val owner = java.util.UUID.randomUUID().toString()
        val root = ui.activity.filesDir
        val store = PlotNotes(root, owner, "0:0:$graph")
        ui.runOnUiThread {
            ui.activity.setContent {
                SmartCalcTheme {
                    Surface { PlotView(graph, MaterialTheme.colorScheme.surfaceVariant, owner = owner) }
                }
            }
        }
        fun tap(label: String) = ui.onNodeWithText(label).performClick()
        fun field() = ui.onNodeWithContentDescription("Поле для рисования")
        ui.waitUntil(5000) { ui.onAllNodes(hasText("Рисовать") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        tap("Рисовать")
        field().performTouchInput { swipe(centerLeft + center * 0.4f, center, 300) }
        tap("Прямая")
        field().performTouchInput { swipe(center, center * 1.5f, 300) }
        tap("Текст")
        field().performTouchInput { click(center) }
        ui.onNode(hasSetTextAction()).performTextInput("Точка А")
        tap("Добавить")
        ui.onNodeWithContentDescription("Отменить действие").performClick()
        ui.onNodeWithContentDescription("Повторить действие").performClick()
        if (InstrumentationRegistry.getArguments().getString("inspect") == "true") Thread.sleep(3500)
        tap("Сохранить")
        ui.waitUntil(5000) { store.read().size == 3 }
        val marks = store.read()
        check(marks[0].points.size > 2 && marks[1].points.size == 2 && marks[2].text == "Точка А")
        tap("Рисовать")
        ui.onNodeWithContentDescription("Очистить пометки").performClick()
        tap("Сохранить")
        ui.waitUntil(5000) { store.read().isEmpty() }
    }

    @Test fun imageMarksLeaveOriginalIntact() {
        val root = ui.activity.filesDir
        val image = java.io.File.createTempFile("graph", ".png", root)
        val bitmap = android.graphics.Bitmap.createBitmap(400, 300, android.graphics.Bitmap.Config.ARGB_8888)
        image.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val original = image.readBytes()
        val store = PlotNotes(root, "image:${image.path}", "overlay")
        try {
            ui.runOnUiThread {
                ui.activity.setContent {
                    SmartCalcTheme {
                        com.smartcalc.app.ui.components.ReadableImage(image.path, "График")
                    }
                }
            }
            ui.waitUntil(5000) { ui.onAllNodes(hasText("Рисовать") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Рисовать").performClick()
            ui.onNodeWithContentDescription("Поле для рисования").performTouchInput { swipe(center, center * 1.5f) }
            ui.onNodeWithText("Сохранить").assertIsDisplayed().performClick()
            ui.waitUntil(5000) { store.read().size == 1 }
            check(original.contentEquals(image.readBytes()))
            ui.onNodeWithText("Увеличить").performClick()
            ui.onNodeWithText("100% · Сброс").assertExists()
        } finally {
            PlotNotes.deleteOwner(root, "image:${image.path}")
            image.delete()
        }
    }
}
