package com.smartcalc.app.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.smartcalc.app.data.DiagramLabel
import com.smartcalc.app.data.renderDiagram
import com.smartcalc.app.data.detectDiagramNumbers
import com.smartcalc.app.ui.components.FormActions
import com.smartcalc.app.ui.components.QuickHideButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

@Composable
internal fun DiagramBitmap(path: String, labels: List<DiagramLabel>, maxSide: Int,
    content: @Composable (ImageBitmap) -> Unit) {
    var image by remember(path, maxSide) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(path, labels, maxSide) { mutableStateOf(false) }
    LaunchedEffect(path, labels, maxSide) {
        try {
            image = withContext(Dispatchers.IO) { renderDiagram(path, labels, maxSide).asImageBitmap() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            image = null
            failed = true
        }
    }
    val loaded = image
    when {
        loaded != null -> content(loaded)
        failed -> Text("Не удалось прочитать схему.", color = MaterialTheme.colorScheme.error)
        else -> CircularProgressIndicator()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiagramLabelEditor(path: String, initial: List<DiagramLabel>, onBack: () -> Unit,
    onApply: (List<DiagramLabel>) -> Unit) {
    var labels by rememberSaveable(path) { mutableStateOf(ArrayList(initial)) }
    var selection by rememberSaveable(path) { mutableStateOf<DiagramLabel?>(null) }
    var first by remember { mutableStateOf<Offset?>(null) }
    var manual by rememberSaveable(path) { mutableStateOf(false) }
    var numbers by remember(path) { mutableStateOf<List<DiagramLabel>?>(null) }
    LaunchedEffect(path) {
        numbers = try {
            detectDiagramNumbers(path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        if (numbers.isNullOrEmpty()) manual = true
    }
    val targets = remember(labels, numbers) {
        (numbers.orEmpty().map { number -> labels.lastOrNull { it.coversCenterOf(number) } ?: number } + labels).distinct()
    }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Подписи на схеме") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад") }
        }, actions = {
            if (first != null) IconButton(onClick = { first = null }) {
                Icon(Icons.Filled.Close, contentDescription = "Сбросить точку")
            }
            QuickHideButton()
        })
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !manual, onClick = { manual = false; first = null },
                enabled = !numbers.isNullOrEmpty(), label = { Text("По числу") })
            FilterChip(selected = manual, onClick = { manual = true }, label = { Text("Выделить вручную") })
        }
        Text(when {
            manual -> "Коснитесь двух противоположных углов подписи. Для увеличения разведите пальцы."
            numbers == null -> "Ищем числа на схеме…"
            else -> "Коснитесь нужного числа на схеме. Можно изменить несколько чисел по очереди."
        },
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            DiagramBitmap(path, labels, 1568) { image ->
                DiagramSurface(image, first, selection, if (manual) emptyList() else targets) { point, hit ->
                    if (!manual) {
                        selection = hit
                        return@DiagramSurface
                    }
                    val start = first
                    if (start == null) {
                        val existing = labels.lastOrNull { point.x in it.left..it.right && point.y in it.top..it.bottom }
                        if (existing != null) selection = existing else first = point
                    } else if (abs(start.x - point.x) * image.width >= 2 && abs(start.y - point.y) * image.height >= 2) {
                        selection = DiagramLabel(path, minOf(start.x, point.x), minOf(start.y, point.y),
                            maxOf(start.x, point.x), maxOf(start.y, point.y), "")
                        first = null
                    }
                }
                selection?.let { area ->
                    LabelValueDialog(image, area, editable = area in labels, onDismiss = { selection = null },
                        onRemove = { labels = ArrayList(labels - area); selection = null },
                        onSave = { label ->
                            val updated = ArrayList(labels)
                            val index = updated.indexOf(area)
                            if (index >= 0) updated[index] = label else updated.add(label)
                            labels = updated
                            selection = null
                        })
                }
            }
        }
        FormActions {
            if (!manual && targets.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (target in targets) {
                        OutlinedButton(onClick = { selection = target }) {
                            Text(target.denominator?.let { "${target.text}/$it" } ?: target.text)
                        }
                    }
                }
            }
            Button(onClick = { onApply(labels) }, enabled = first == null, modifier = Modifier.fillMaxWidth()) { Text("Готово") }
        }
    }
}

private fun DiagramLabel.coversCenterOf(other: DiagramLabel) =
    (other.left + other.right) / 2 in left..right && (other.top + other.bottom) / 2 in top..bottom

private val typedFraction = Regex("""([+−-]?\d+(?:[.,]\d+)?)\s*/\s*([+−-]?\d+(?:[.,]\d+)?)""")

@Composable
private fun LabelValueDialog(image: ImageBitmap, area: DiagramLabel, editable: Boolean, onDismiss: () -> Unit, onRemove: () -> Unit,
    onSave: (DiagramLabel) -> Unit) {
    var fraction by rememberSaveable(area) { mutableStateOf(area.denominator != null) }
    var value by rememberSaveable(area, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(area.text, TextRange(0, area.text.length)))
    }
    var denominator by rememberSaveable(area) { mutableStateOf(area.denominator.orEmpty()) }
    val focus = remember { FocusRequester() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Замена на схеме") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val accent = MaterialTheme.colorScheme.primary
            Canvas(Modifier.fillMaxWidth().height(64.dp).clipToBounds().semantics { contentDescription = "Выбранный участок схемы" }) {
                val w = (area.right - area.left) * image.width
                val h = (area.bottom - area.top) * image.height
                val scale = min(size.width / (w * 1.6f), size.height / (h * 1.8f))
                withTransform({
                    translate(center.x - (area.left * image.width + w / 2) * scale, center.y - (area.top * image.height + h / 2) * scale)
                    scale(scale, scale, Offset.Zero)
                }) { drawImage(image) }
                val extent = Size(w * scale, h * scale)
                drawRect(accent, center - Offset(extent.width / 2, extent.height / 2), extent, style = Stroke(1.dp.toPx()))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !fraction, onClick = { fraction = false }, label = { Text("Подпись") })
                FilterChip(selected = fraction, onClick = { fraction = true }, label = { Text("Дробь") })
            }
            OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                label = { Text(if (fraction) "Числитель" else "Новое значение") })
            if (fraction) {
                HorizontalDivider()
                OutlinedTextField(denominator, { denominator = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Знаменатель") })
            }
            if (editable) TextButton(onClick = onRemove) { Text("Удалить замену") }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }, confirmButton = {
        TextButton(enabled = value.text.isNotBlank() && (!fraction || denominator.isNotBlank()), onClick = {
            val text = value.text.trim()
            val parts = if (fraction) null else typedFraction.matchEntire(text)?.groupValues
            onSave(area.copy(text = parts?.get(1) ?: text,
                denominator = if (fraction) denominator.trim() else parts?.get(2)))
        }) { Text("Применить") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } })
}

@Composable
private fun DiagramSurface(image: ImageBitmap, first: Offset?, selection: DiagramLabel?, targets: List<DiagramLabel>,
    onTap: (Offset, DiagramLabel?) -> Unit) {
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val tapped by rememberUpdatedState(onTap)
    val currentTargets by rememberUpdatedState(targets)
    val accent = MaterialTheme.colorScheme.primary

    fun fitted(size: Size) = min(size.width / image.width, size.height / image.height)
    fun frame(size: Size): Rect {
        val scale = fitted(size) * zoom
        val extent = Size(image.width * scale, image.height * scale)
        return Rect(Offset((size.width - extent.width) / 2, (size.height - extent.height) / 2) + pan, extent)
    }
    Canvas(Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = "Схема для изменения подписей" }
        .pointerInput(image.width, image.height) {
            detectTransformGestures { center, movement, factor, _ ->
                val viewport = size.toSize()
                val next = (zoom * factor).coerceIn(1f, 8f)
                val pivot = center - Offset(viewport.width / 2, viewport.height / 2)
                val moved = pivot + (pan - pivot) * (next / zoom) + movement
                val scale = fitted(viewport) * next
                val limitX = ((image.width * scale - viewport.width) / 2).coerceAtLeast(0f)
                val limitY = ((image.height * scale - viewport.height) / 2).coerceAtLeast(0f)
                pan = Offset(moved.x.coerceIn(-limitX, limitX), moved.y.coerceIn(-limitY, limitY))
                zoom = next
            }
        }.pointerInput(image.width, image.height) {
            detectTapGestures { pos ->
                val rect = frame(size.toSize())
                if (!rect.contains(pos)) return@detectTapGestures
                val point = Offset((pos.x - rect.left) / rect.width, (pos.y - rect.top) / rect.height)
                // Screen-space tolerance makes small indices tappable even before zooming.
                val hit = currentTargets.minByOrNull { target ->
                    val dx = (point.x - point.x.coerceIn(target.left, target.right)) * rect.width
                    val dy = (point.y - point.y.coerceIn(target.top, target.bottom)) * rect.height
                    dx * dx + dy * dy
                }?.takeIf {
                    val margin = 9.dp.toPx()
                    pos.x in (rect.left + it.left * rect.width - margin)..(rect.left + it.right * rect.width + margin) &&
                        pos.y in (rect.top + it.top * rect.height - margin)..(rect.top + it.bottom * rect.height + margin)
                }
                tapped(point, hit)
            }
        }) {
        val rect = frame(size)
        withTransform({
            translate(rect.left, rect.top)
            scale(rect.width / image.width, rect.height / image.height, Offset.Zero)
        }) { drawImage(image) }
        for (target in targets) {
            val origin = rect.topLeft + Offset(target.left * rect.width, target.top * rect.height)
            val extent = Size((target.right - target.left) * rect.width, (target.bottom - target.top) * rect.height)
            drawRect(accent.copy(alpha = 0.12f), origin, extent)
            drawRect(accent.copy(alpha = 0.8f), origin, extent, style = Stroke(1.dp.toPx()))
        }
        first?.let {
            val point = rect.topLeft + Offset(it.x * rect.width, it.y * rect.height)
            drawCircle(Color.White, 6.dp.toPx(), point)
            drawCircle(accent, 4.dp.toPx(), point)
        }
        selection?.let {
            drawRect(accent, rect.topLeft + Offset(it.left * rect.width, it.top * rect.height),
                Size((it.right - it.left) * rect.width, (it.bottom - it.top) * rect.height), style = Stroke(2.dp.toPx()))
        }
    }
}
