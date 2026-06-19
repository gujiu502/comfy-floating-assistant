package com.gujiu.pdf.data.files

import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import android.system.Os

object PathFileUtils {
    fun normalizeServerUrl(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "Server URL is empty" }
        val uri = URI(trimmed)
        require(uri.scheme == "http" || uri.scheme == "https") { "Unsupported URL scheme" }
        require(!uri.host.isNullOrBlank()) { "Server URL has no host" }
        return if (trimmed.endsWith('/')) trimmed else "$trimmed/"
    }

    fun parentRemotePath(path: String): String = path
        .trim('/')
        .substringBeforeLast('/', missingDelimiterValue = "")

    fun sanitizePdfName(raw: String): String {
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = leaf
            .replace(Regex("[\\u0000-\\u001F<>:\"/\\\\|?*]"), "_")
            .trim()
            .trimEnd('.', ' ')
            .ifBlank { "document.pdf" }
        return if (cleaned.endsWith(".pdf", ignoreCase = true)) cleaned else "$cleaned.pdf"
    }

    fun sidecarFor(pdf: File): File = File(pdf.parentFile, "${pdf.nameWithoutExtension}.annotations.json")

    fun partFor(target: File): File = File(target.parentFile, "${target.name}.part")

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

object AtomicFileOps {
    fun promote(part: File, target: File) {
        target.parentFile?.mkdirs()
        try {
            Os.rename(part.absolutePath, target.absolutePath)
        } catch (error: Exception) {
            if (target.exists() && !target.delete()) throw IOException("Unable to replace ${target.name}", error)
            if (!part.renameTo(target)) throw IOException("Unable to promote ${part.name}", error)
        }
    }
}
