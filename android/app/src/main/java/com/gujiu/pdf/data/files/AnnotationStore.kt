package com.gujiu.pdf.data.files

import com.google.gson.Gson
import com.gujiu.pdf.data.model.AnnotationDocument
import com.gujiu.pdf.data.model.InkStroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class AnnotationStore(private val pdf: File) {
    private val gson = Gson()
    private val sidecar = PathFileUtils.sidecarFor(pdf)
    private val saveMutex = Mutex()

    suspend fun load(): MutableList<InkStroke> = withContext(Dispatchers.IO) {
        if (!sidecar.exists()) return@withContext mutableListOf()
        runCatching {
            gson.fromJson(sidecar.readText(Charsets.UTF_8), AnnotationDocument::class.java)
                .strokes
                .toMutableList()
        }.getOrDefault(mutableListOf())
    }

    suspend fun save(strokes: List<InkStroke>) = saveMutex.withLock {
        withContext(Dispatchers.IO) {
            sidecar.parentFile?.mkdirs()
            val part = File(sidecar.parentFile, "${sidecar.name}.part")
            part.writeText(gson.toJson(AnnotationDocument(strokes = strokes)), Charsets.UTF_8)
            AtomicFileOps.promote(part, sidecar)
        }
    }
}
