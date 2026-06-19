package com.gujiu.pdf.data.files

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class LocalLibrary(private val context: Context) {
    val directory: File
        get() = File(requireNotNull(context.getExternalFilesDir(null)), "PDF").apply { mkdirs() }

    suspend fun list(): List<File> = withContext(Dispatchers.IO) {
        directory.listFiles { file -> file.isFile && file.extension.equals("pdf", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    fun targetFor(remoteName: String): File = File(directory, PathFileUtils.sanitizePdfName(remoteName))

    suspend fun rename(file: File, requestedName: String): File = withContext(Dispatchers.IO) {
        require(isInLibrary(file)) { "File is outside the library" }
        val target = File(directory, PathFileUtils.sanitizePdfName(requestedName))
        require(!target.exists() || target == file) { "A file with this name already exists" }
        if (target == file) return@withContext file

        val oldSidecar = PathFileUtils.sidecarFor(file)
        FilesMove.move(file, target)
        if (oldSidecar.exists()) FilesMove.move(oldSidecar, PathFileUtils.sidecarFor(target))
        target
    }

    suspend fun delete(file: File) = withContext(Dispatchers.IO) {
        require(isInLibrary(file)) { "File is outside the library" }
        check(!file.exists() || file.delete()) { "Unable to delete PDF" }
        PathFileUtils.sidecarFor(file).delete()
        PathFileUtils.partFor(file).delete()
    }

    fun shareIntent(file: File): Intent {
        require(isInLibrary(file)) { "File is outside the library" }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun isInLibrary(file: File): Boolean {
        val root = directory.canonicalPath.trimEnd(File.separatorChar) + File.separator
        return file.canonicalPath.startsWith(root)
    }

    private object FilesMove {
        fun move(source: File, target: File) {
            AtomicFileOps.promote(source, target)
        }
    }
}
