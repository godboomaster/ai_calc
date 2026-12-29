package com.smartcalc.app.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.smartcalc.app.data.search.FoundSolution
import com.smartcalc.app.data.template.TemplateExample
import androidx.compose.ui.unit.dp
import com.smartcalc.app.SolutionViewModel
import com.smartcalc.app.data.library.source.SourceSegmentRef
import com.smartcalc.app.data.search.FoundSource
import com.smartcalc.app.data.search.SearchEntry
import com.smartcalc.app.data.template.ExampleFingerprint
import com.smartcalc.app.data.template.TaskTemplate
import com.smartcalc.app.ui.components.QuickHideButton
import com.smartcalc.app.ui.math.MathText
import com.smartcalc.app.ui.template.label

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySectionScreen(
    vm: SolutionViewModel,
    section: TaskTemplate,
    onBack: () -> Unit,
    onEdit: (Int?) -> Unit,
    onUse: () -> Unit,
    onSource: (SourceSegmentRef) -> Unit,
) {
    var selectedIndex by rememberSaveable(section.id) { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()
    val example = selectedIndex?.let { section.examples.getOrNull(it) }
    if (example != null) {
        LibraryTaskPreview(vm, section, example, onBack = { selectedIndex = null }, onUse = onUse,
            onSource = onSource, onEdit = { onEdit(selectedIndex) })
        return
    }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(section.name, maxLines = 2) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад к разделам") }
        }, actions = {
            TextButton(onClick = { onEdit(null) }) { Text("Изменить") }
            QuickHideButton()
        })
        LazyColumn(state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (section.examples.isEmpty()) item { Text("В разделе пока нет задач. Добавьте их через «Изменить».") }
            itemsIndexed(section.examples) { index, task ->
                LibraryTaskCard(task, "Задача ${index + 1}", onClick = { selectedIndex = index }) {
                    task.library?.let { TaskStar(vm, it.id) }
                }
            }
        }
    }
}

@Composable
internal fun LibraryTaskPreview(
    vm: SolutionViewModel, section: TaskTemplate, example: TemplateExample,
    onBack: () -> Unit, onUse: () -> Unit, onSource: (SourceSegmentRef) -> Unit, onEdit: () -> Unit,
) {
    val history by vm.history.collectAsState()
    // Photo fingerprints can read several files. Keep the UI responsive while opening the task.
    var fingerprint by remember(example) { mutableStateOf<String?>(null) }
    LaunchedEffect(example) {
        fingerprint = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ExampleFingerprint.key(example) }
    }
    val key = fingerprint ?: run {
        BackHandler(onBack = onBack)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val saved = remember(history, key) {
        val id = FoundSolution.idOf(key)
        history.firstOrNull { it.id == id }
    }
    val entry = remember(section.name, example, key, saved) {
        SearchEntry(key, FoundSource.BASE, section.name,
            example.condition, example.solution, example.conditionImages, example.solutionImages,
            history = saved, library = example.library, answer = example.answer, originalExample = example)
    }
    TaskPreviewScreen(vm, entry, onBack, onUse, onSource, onEdit)
}

@Composable
internal fun LibraryTaskCard(
    task: TemplateExample, title: String, onClick: () -> Unit, action: @Composable () -> Unit,
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                action()
            }
            MathText(task.condition.ifBlank { "Условие на фото" }, maxLines = 3)
            if (task.answer.isNotBlank()) MathText("Ответ: ${task.answer}", maxLines = 2)
            task.library?.let { metadata ->
                Text(metadata.verification.label + if (!metadata.enabled) " · вне поиска" else "",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
