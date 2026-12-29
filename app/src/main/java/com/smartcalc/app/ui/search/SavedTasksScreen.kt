package com.smartcalc.app.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartcalc.app.SolutionViewModel
import com.smartcalc.app.data.library.source.SourceSegmentRef
import com.smartcalc.app.data.template.TaskTemplate
import com.smartcalc.app.data.template.TemplateKind
import com.smartcalc.app.ui.components.QuickHideButton

@Composable
internal fun TaskStar(vm: SolutionViewModel, id: String) {
    val ids = vm.savedTasks.ids.collectAsState().value
    val saved = id in ids
    IconToggleButton(checked = saved, onCheckedChange = { vm.savedTasks.toggle(id) }) {
        Icon(if (saved) Icons.Filled.Star else Icons.Outlined.StarBorder,
            contentDescription = if (saved) "Убрать из сохранённых" else "Добавить в сохранённые")
    }
}

private class Bookmark(val id: String, val section: TaskTemplate, val index: Int) {
    val example get() = section.examples[index]
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedTasksScreen(
    vm: SolutionViewModel, onBack: () -> Unit, onEdit: (String, Int) -> Unit,
    onUse: () -> Unit, onSource: (SourceSegmentRef) -> Unit,
) {
    val sections by vm.library.collectAsState()
    val ids = vm.savedTasks.ids.collectAsState().value
    val error by vm.storageError(TemplateKind.LIBRARY).collectAsState()
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var checked by rememberSaveable { mutableStateOf(listOf<String>()) }
    val listState = rememberLazyListState()
    // Keep the preview open even if its star is removed while reading.
    val tasks = remember(sections, ids, opened) {
        buildList {
            sections.forEach { section ->
                section.examples.forEachIndexed { index, example ->
                    val id = example.library?.id
                    if (id != null && (id in ids || id == opened)) add(Bookmark(id, section, index))
                }
            }
        }
    }
    LaunchedEffect(tasks, ids, error) {
        if (error == null) {
            val existing = tasks.mapTo(hashSetOf()) { it.id }
            vm.savedTasks.remove(ids - existing)
            if (opened !in existing) opened = null
            if (tasks.isEmpty()) { selecting = false; checked = emptyList() }
        }
    }
    val current = tasks.firstOrNull { it.id == opened }
    if (current != null) {
        LibraryTaskPreview(vm, current.section, current.example, onBack = { opened = null },
            onUse = onUse, onSource = onSource, onEdit = { onEdit(current.section.id, current.index) })
        return
    }

    fun finishSelection() { selecting = false; checked = emptyList() }
    val active = remember(checked, tasks) { checked.intersect(tasks.map { it.id }.toSet()) }
    fun back() { if (selecting) finishSelection() else onBack() }
    BackHandler(enabled = selecting) { finishSelection() }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(if (selecting) "Выбрано: ${active.size}" else "Сохранённые",
                maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = ::back) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, if (selecting) "Отменить выбор" else "Назад")
                }
            },
            actions = {
                if (selecting) {
                    TextButton(enabled = active.isNotEmpty(), onClick = {
                        vm.savedTasks.remove(active)
                        finishSelection()
                    }) { Text("Убрать") }
                } else if (tasks.isNotEmpty()) {
                    TextButton(onClick = { selecting = true }) { Text("Выбрать") }
                }
                QuickHideButton()
            },
        )
        LazyColumn(state = listState, contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (error != null) item { Text(error.orEmpty(), color = MaterialTheme.colorScheme.error) }
            else if (tasks.isEmpty()) item {
                Text("Отметьте задачу звёздочкой в библиотеке. Здесь появится задача вместе с решением.")
            }
            if (selecting) item {
                Text("Убранные задачи останутся в библиотеке.", style = MaterialTheme.typography.bodyMedium)
            }
            items(tasks, key = { it.id }) { task ->
                fun toggle() {
                    checked = if (task.id in active) checked - task.id else checked + task.id
                }
                LibraryTaskCard(task.example, "${task.section.name} · Задача ${task.index + 1}",
                    onClick = { if (selecting) toggle() else opened = task.id }) {
                    if (selecting) Checkbox(task.id in active, onCheckedChange = { toggle() })
                    else TaskStar(vm, task.id)
                }
            }
        }
    }
}
