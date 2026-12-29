package com.smartcalc.app.ui.plot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartcalc.app.data.plot.*
import com.smartcalc.app.ui.components.ReadingDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class Tool(val title: String) { Pen("Карандаш"), Line("Прямая"), Text("Текст") }
private val colors = listOf(Color(0xFFE5484D), Color(0xFF2085E9), Color(0xFF199765), Color(0xFF9952CC))
private val colorNames = listOf("Красный", "Синий", "Зелёный", "Фиолетовый")

internal class InkState(val store: PlotNotes) {
    var saved by mutableStateOf(emptyList<InkMark>())
    var ready by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var draft by mutableStateOf(emptyList<InkMark>())
    var tool by mutableStateOf(Tool.Pen)
    var color by mutableIntStateOf(0)
    var saving by mutableStateOf(false)
    private val past = mutableStateListOf<List<InkMark>>()
    private val future = mutableStateListOf<List<InkMark>>()
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()
    fun open() {
        past.clear()
        future.clear()
        draft = saved
        editing = true
    }
    fun change(next: List<InkMark>) {
        past.add(draft)
        if (past.size > 80) past.removeAt(0)
        future.clear()
        draft = next
    }
    fun undo() { if (canUndo) { future.add(draft); draft = past.removeAt(past.lastIndex) } }
    fun redo() { if (canRedo) { past.add(draft); draft = future.removeAt(future.lastIndex) } }
}

@Composable
internal fun rememberInk(owner: String, key: String): InkState {
    val root = LocalContext.current.filesDir
    val ink = remember(owner, key) { InkState(PlotNotes(root, owner, key)) }
    LaunchedEffect(ink) {
        try {
            ink.saved = withContext(Dispatchers.IO) { ink.store.read() }
            ink.ready = true
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { ink.failed = true }
    }
    return ink
}

@Composable
internal fun InkButton(ink: InkState, canvas: @Composable BoxScope.() -> Unit) {
    TextButton(onClick = ink::open, enabled = ink.ready) {
        Text(if (ink.failed) "Не удалось открыть пометки" else "Рисовать")
    }
    if (!ink.editing) return
    val scope = rememberCoroutineScope()
    var discard by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    ReadingDialog("Пометки", onBack = {
        if (!ink.saving) {
            if (ink.draft != ink.saved) discard = true else ink.editing = false
        }
    }, actions = {
        TextButton(enabled = !ink.saving, onClick = {
            ink.saving = true
            val result = ink.draft
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { ink.store.write(result) }
                    ink.saved = result
                    ink.editing = false
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = true }
                finally { ink.saving = false }
            }
        }) { Text("Сохранить") }
    }) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tool.entries.forEach { tool ->
                FilterChip(selected = ink.tool == tool, onClick = { ink.tool = tool }, label = { Text(tool.title) })
            }
        }
        Text(when (ink.tool) {
            Tool.Pen -> "Рисуйте пальцем по графику"
            Tool.Line -> "Проведите от начала до конца прямой"
            Tool.Text -> "Коснитесь графика. Подпись можно перетащить или нажать для правки."
        }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            colors.forEachIndexed { i, color ->
                IconToggleButton(checked = ink.color == i, onCheckedChange = { ink.color = i }) {
                    Box(Modifier.size(28.dp).semantics { contentDescription = colorNames[i] }
                        .then(if (ink.color == i) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                        .padding(4.dp).background(color, CircleShape))
                }
            }
            IconButton(onClick = ink::undo, enabled = ink.canUndo && !ink.saving) {
                Icon(Icons.AutoMirrored.Filled.Undo, "Отменить действие")
            }
            IconButton(onClick = ink::redo, enabled = ink.canRedo && !ink.saving) {
                Icon(Icons.AutoMirrored.Filled.Redo, "Повторить действие")
            }
            IconButton(onClick = { ink.change(emptyList()) }, enabled = ink.draft.isNotEmpty() && !ink.saving) {
                Icon(Icons.Outlined.Delete, "Очистить пометки")
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp).navigationBarsPadding().padding(bottom = 12.dp),
            contentAlignment = Alignment.Center, content = canvas)
        if (error) Text("Не удалось сохранить пометки. Попробуйте ещё раз.", color = MaterialTheme.colorScheme.error)
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false },
        title = { Text("Выйти без сохранения?") },
        confirmButton = { TextButton(onClick = { ink.editing = false }) { Text("Выйти") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Продолжить") } })
}

private data class LabelEdit(val point: InkPoint, val index: Int)

@Composable
internal fun BoxScope.InkLayer(
    ink: InkState, edit: Boolean, model: PlotModel? = null,
    margins: Rect = Rect.Zero,
) {
    val measurer = rememberTextMeasurer()
    val paper = MaterialTheme.colorScheme.surface
    val labels = remember(ink, model) { mutableMapOf<Int, Rect>() }
    var prompt by remember(ink) { mutableStateOf<LabelEdit?>(null) }
    val pending = remember(ink, model) { mutableStateListOf<InkPoint>() }
    fun bounds(size: Size) = Rect(margins.left, margins.top, size.width - margins.right, size.height - margins.bottom)
    val input = if (!edit || ink.saving) Modifier else Modifier
        .semantics { contentDescription = "Поле для рисования" }
        .pointerInput(ink, ink.tool, model, margins) {
            try {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val area = bounds(Size(size.width.toFloat(), size.height.toFloat()))
                    if (!area.contains(down.position)) return@awaitEachGesture
                    down.consume()
                    fun point(pos: Offset): InkPoint {
                        val x = ((pos.x - area.left) / area.width).toDouble().coerceIn(0.0, 1.0)
                        val y = ((area.bottom - pos.y) / area.height).toDouble().coerceIn(0.0, 1.0)
                        return InkPoint(model?.x?.valueAt(x) ?: x, model?.y?.valueAt(y) ?: y)
                    }
                    var last = down.position
                    val start = point(last)
                    val tool = ink.tool
                    if (tool != Tool.Text) pending.add(start)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.singleOrNull()?.takeIf { it.id == down.id && !it.isConsumed } ?: break
                        change.consume()
                        val end = point(change.position)
                        if (tool != Tool.Text && ((change.position - last).getDistance() >= 1.dp.toPx() || !change.pressed)) {
                            if (tool == Tool.Line && pending.size > 1) pending[1] = end
                            else if (pending.last() != end) pending.add(end)
                            last = change.position
                        }
                        if (!change.pressed) {
                            if (tool == Tool.Text) {
                                val index = labels.keys.lastOrNull { labels.getValue(it).contains(down.position) } ?: -1
                                val mark = ink.draft.getOrNull(index)
                                if (mark != null && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    ink.change(ink.draft.toMutableList().apply { set(index, mark.copy(points = listOf(end))) })
                                } else prompt = LabelEdit(mark?.points?.first() ?: start, index)
                            } else ink.change(ink.draft + InkMark(pending.toList(), ink.color))
                            break
                        }
                    }
                    pending.clear()
                }
            } finally { pending.clear() }
        }
    Canvas(Modifier.matchParentSize().then(input)) {
        val area = bounds(size)
        if (area.width <= 0 || area.height <= 0) return@Canvas
        fun position(p: InkPoint) = Offset(
            area.left + (model?.x?.fraction(p.x) ?: p.x).toFloat() * area.width,
            area.bottom - (model?.y?.fraction(p.y) ?: p.y).toFloat() * area.height)
        labels.clear()
        val width = 2.5.dp.toPx()
        fun stroke(points: List<InkPoint>, color: Color) {
            if (points.size == 1) drawCircle(color, width / 2, position(points.first()))
            else {
                val path = Path()
                points.forEachIndexed { i, p ->
                    val pos = position(p)
                    if (i == 0) path.moveTo(pos.x, pos.y) else path.lineTo(pos.x, pos.y)
                }
                drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        clipRect(area.left, area.top, area.right, area.bottom) {
            (if (edit) ink.draft else ink.saved).forEachIndexed { i, mark ->
                val color = colors[mark.color]
                if (mark.text == null) stroke(mark.points, color)
                else {
                    val pos = position(mark.points.first())
                    if (!area.inflate(1f).contains(pos)) return@forEachIndexed
                    val pad = 4.dp.toPx()
                    val text = measurer.measure(mark.text, TextStyle(color = color, fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold),
                        constraints = Constraints(maxWidth = (area.width - pad * 2).toInt().coerceAtLeast(1)))
                    val box = Size(text.size.width + pad * 2, text.size.height + pad * 2)
                    val top = Offset(pos.x.coerceIn(area.left, maxOf(area.left, area.right - box.width)),
                        (pos.y - box.height / 2).coerceIn(area.top, maxOf(area.top, area.bottom - box.height)))
                    labels[i] = Rect(top, box)
                    drawRoundRect(paper.copy(alpha = 0.9f), top, box, CornerRadius(pad))
                    drawText(text, topLeft = top + Offset(pad, pad))
                }
            }
            if (pending.isNotEmpty()) stroke(pending, colors[ink.color])
        }
    }
    prompt?.let { editLabel ->
        val old = ink.draft.getOrNull(editLabel.index)
        var text by remember { mutableStateOf(old?.text.orEmpty()) }
        AlertDialog(onDismissRequest = { prompt = null }, title = { Text("Подпись") },
            text = { OutlinedTextField(text, { text = it }, label = { Text("Текст на графике") }, maxLines = 5) },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    val mark = InkMark(listOf(editLabel.point), old?.color ?: ink.color, text.trim())
                    ink.change(if (old == null) ink.draft + mark else ink.draft.toMutableList().apply { set(editLabel.index, mark) })
                    prompt = null
                }) { Text(if (old == null) "Добавить" else "Готово") }
            }, dismissButton = {
                if (old != null) TextButton(onClick = {
                    ink.change(ink.draft.filterIndexed { i, _ -> i != editLabel.index })
                    prompt = null
                }) { Text("Удалить") }
                TextButton(onClick = { prompt = null }) { Text("Отмена") }
            })
    }
}
