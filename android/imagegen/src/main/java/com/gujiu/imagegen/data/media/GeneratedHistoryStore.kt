package com.gujiu.imagegen.data.media

import android.content.Context
import java.io.File

class GeneratedHistoryStore(
    private val directory: File,
    private val legacyDirectories: List<File> = emptyList(),
) {
    constructor(context: Context) : this(
        directory = File(context.filesDir, "generated"),
        legacyDirectories = listOf(File(context.cacheDir, "generated")),
    )

    fun remember(file: File): File {
        if (!file.exists()) return file
        directory.mkdirs()
        val target = if (file.isInside(directory)) {
            file
        } else {
            file.copyTo(uniqueTarget(file.name), overwrite = true)
        }
        target.setLastModified(System.currentTimeMillis())
        if (target != file && legacyDirectories.any { file.isInside(it) }) {
            runCatching { file.delete() }
        }
        return target
    }

    fun images(): List<File> {
        return (listOf(directory) + legacyDirectories)
            .flatMapIndexed { rank, dir ->
                dir.listFiles().orEmpty().asIterable().map { HistoryFile(it, rank) }
            }
            .filter { it.file.isFile && it.file.length() > 0L && isSupportedImage(it.file) }
            .sortedWith(
                compareBy<HistoryFile> { it.sourceRank }
                    .thenByDescending { it.file.lastModified() }
                    .thenBy { it.file.name },
            )
            .distinctBy { it.file.name }
            .map { it.file }
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenBy { it.name })
    }

    private data class HistoryFile(val file: File, val sourceRank: Int)

    private fun uniqueTarget(filename: String): File {
        val cleanName = filename.ifBlank { "comfy_${System.currentTimeMillis()}.png" }
        val first = File(directory, cleanName)
        if (!first.exists()) return first
        val stem = first.nameWithoutExtension.ifBlank { "comfy" }
        val ext = first.extension.ifBlank { "png" }
        var index = 1
        while (true) {
            val candidate = File(directory, "${stem}_$index.$ext")
            if (!candidate.exists()) return candidate
            index += 1
        }
    }

    private fun File.isInside(parent: File): Boolean =
        runCatching { canonicalFile.parentFile == parent.canonicalFile }.getOrDefault(false)

    companion object {
        fun isSupportedImage(file: File): Boolean =
            file.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp")
    }
}
