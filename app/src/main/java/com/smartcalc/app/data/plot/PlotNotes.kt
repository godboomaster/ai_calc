package com.smartcalc.app.data.plot

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.log10
import kotlin.math.pow

@Serializable internal data class InkPoint(val x: Double, val y: Double)
@Serializable internal data class InkMark(val points: List<InkPoint>, val color: Int, val text: String? = null)

internal fun AxisRange.valueAt(fraction: Double): Double {
    val f = fraction.coerceIn(0.0, 1.0)
    return when {
        f == 0.0 -> min
        f == 1.0 -> max
        log -> 10.0.pow(log10(min) * (1 - f) + log10(max) * f)
        else -> min * (1 - f) + max * f
    }
}

/** Separate from the solution, model requests, exported library and original image bytes. */
internal class PlotNotes(root: File, owner: String, key: String) {
    private val file = File(directory(root, owner), digest(key) + ".json")

    fun read(): List<InkMark> = if (file.exists()) Json.decodeFromString(file.readText()) else emptyList()

    fun write(marks: List<InkMark>) {
        if (marks.isEmpty()) {
            Files.deleteIfExists(file.toPath())
            return
        }
        file.parentFile!!.mkdirs()
        val temp = File.createTempFile("ink", ".tmp", file.parentFile)
        try {
            temp.writeText(Json.encodeToString(marks))
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    companion object {
        private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
        private fun directory(root: File, owner: String) = File(root, "plot-notes/" + digest(owner))
        fun deleteOwner(root: File, owner: String) = directory(root, owner).deleteRecursively()
    }
}
