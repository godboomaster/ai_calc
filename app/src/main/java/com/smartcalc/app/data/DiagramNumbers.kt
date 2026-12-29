package com.smartcalc.app.data

import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val diagramNumber = Regex("""[0-9]+(?:[.,][0-9]+)?""")

/** Keep each occurrence at its own position, including coefficients inside a formula such as 3s+5. */
internal suspend fun detectDiagramNumbers(path: String): List<DiagramLabel> = withContext(Dispatchers.IO) {
    val bitmap = ImageUtils.decodeFile(path, 1568)
    try {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).use { reader ->
            val page = Tasks.await(reader.process(InputImage.fromBitmap(bitmap, 0)))
            buildList {
                for (block in page.textBlocks) for (line in block.lines) for (element in line.elements) {
                    for ((number, estimate) in numberBoxes(element)) {
                        if (!estimate.intersect(0, 0, bitmap.width, bitmap.height)) continue
                        val box = numberInkBounds(bitmap, estimate, number) ?: continue
                        add(DiagramLabel(path, box.left.toFloat() / bitmap.width, box.top.toFloat() / bitmap.height,
                            box.right.toFloat() / bitmap.width, box.bottom.toFloat() / bitmap.height, number))
                    }
                }
            }
        }
    } finally {
        bitmap.recycle()
    }
}

private fun numberBoxes(element: Text.Element): List<Pair<String, Rect>> {
    val symbols = element.symbols
    if (symbols.isEmpty()) {
        val box = element.boundingBox ?: return emptyList()
        return if (diagramNumber.matches(element.text)) listOf(element.text to Rect(box)) else emptyList()
    }
    val text = symbols.joinToString("") { it.text }
    val boxes = symbols.flatMap { symbol -> List(symbol.text.length) { symbol.boundingBox } }
    return diagramNumber.findAll(text).mapNotNull { match ->
        val box = Rect()
        for (i in match.range) box.union(boxes[i] ?: return@mapNotNull null)
        match.value to box
    }.toList()
}
