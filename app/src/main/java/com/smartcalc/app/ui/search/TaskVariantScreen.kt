package com.smartcalc.app.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.smartcalc.app.data.template.TemplateExample
import com.smartcalc.app.data.DiagramLabel
import com.smartcalc.app.ui.math.MathText
import com.smartcalc.app.ui.math.SystemNotation
import com.smartcalc.app.ui.components.FormActions
import com.smartcalc.app.ui.components.QuickHideButton
import com.smartcalc.app.ui.components.ReadableImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskVariantScreen(
    original: TemplateExample,
    solving: Boolean,
    onBack: () -> Unit,
    onSend: (condition: String, includeImages: Boolean, labels: List<DiagramLabel>) -> Unit,
) {
    var condition by rememberSaveable(original) { mutableStateOf(original.condition) }
    val hasImages = original.conditionImages.isNotEmpty() || original.solutionImages.isNotEmpty()
    val needsImages = (original.condition.isBlank() && original.conditionImages.isNotEmpty()) ||
        (original.solution.isBlank() && original.solutionImages.isNotEmpty())
    var includeImages by rememberSaveable(original) { mutableStateOf(needsImages) }
    var labels by rememberSaveable(original) { mutableStateOf(arrayListOf<DiagramLabel>()) }
    var editingPath by rememberSaveable(original) { mutableStateOf<String?>(null) }
    var showSolutionImages by rememberSaveable(original) { mutableStateOf(false) }
    val scroll = rememberScrollState()
    editingPath?.let { path ->
        DiagramLabelEditor(path, labels.filter { it.path == path }, onBack = { editingPath = null }) { updated ->
            labels = ArrayList(labels.filterNot { it.path == path } + updated)
            editingPath = null
        }
        return
    }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().imePadding()) {
        TopAppBar(title = { Text("Свой вариант") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад") }
        }, actions = { QuickHideButton() })
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = condition, onValueChange = { condition = it },
                label = { Text("Условие вашего варианта") },
                modifier = Modifier.fillMaxWidth(), minLines = 4,
            )
            remember(condition) { SystemNotation.find(condition) }?.let { system ->
                MathText("\$\$${system.latex}\$\$")
            }
            Text("Исходное условие и решение будут приложены как пример.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (hasImages && !needsImages) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(includeImages, role = Role.Checkbox, onValueChange = { includeImages = it }),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(checked = includeImages, onCheckedChange = null)
                    Text("Приложить изображения примера")
                }
            } else if (needsImages) {
                Text("Часть примера записана на фото. Для отправки нужно подключение с поддержкой изображений.",
                    style = MaterialTheme.typography.bodySmall)
            }
            original.conditionImages.distinct().forEach { path ->
                VariantDiagram(path, "Изображение условия", labels.filter { it.path == path }) { editingPath = path }
            }
            val solutionImages = original.solutionImages.distinct() - original.conditionImages.toSet()
            if (solutionImages.isNotEmpty()) {
                TextButton(onClick = { showSolutionImages = !showSolutionImages }) {
                    Text(if (showSolutionImages) "Скрыть изображения решения" else "Изображения решения (${solutionImages.size})")
                }
                if (showSolutionImages) solutionImages.forEach { path ->
                    VariantDiagram(path, "Изображение решения", labels.filter { it.path == path }) { editingPath = path }
                }
            }
        }
        FormActions {
            if (labels.isNotEmpty()) Text("Схема варианта будет отправлена с новыми подписями. Нужно подключение с поддержкой изображений.",
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = { onSend(condition, includeImages, labels) }, enabled = (condition.isNotBlank() || labels.isNotEmpty()) && !solving,
                modifier = Modifier.fillMaxWidth()) { Text("Решить вариант") }
        }
    }
}

@Composable
private fun VariantDiagram(path: String, description: String, labels: List<DiagramLabel>, onEdit: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (labels.isEmpty()) ReadableImage(path, description, Modifier.fillMaxWidth())
        else DiagramBitmap(path, labels, 768) { image ->
            Image(image, "Схема варианта", Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height),
                contentScale = ContentScale.Fit)
        }
        OutlinedButton(onClick = onEdit) { Text("Изменить подписи") }
    }
}
