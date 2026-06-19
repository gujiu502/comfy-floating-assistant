package com.gujiu.pdf.data.files

import com.gujiu.pdf.data.model.RemoteFileItem
import com.gujiu.pdf.data.network.ApiClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class DownloadRepository(
    private val apiClientFactory: ApiClientFactory,
    private val localLibrary: LocalLibrary,
) {
    suspend fun download(item: RemoteFileItem, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        require(!item.isDirectory) { "Cannot download a directory" }
        val target = localLibrary.targetFor(item.name)
        val part = PathFileUtils.partFor(target)
        part.parentFile?.mkdirs()

        var lastError: Throwable? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            currentCoroutineContext().ensureActive()
            try {
                downloadAttempt(item, part, onProgress)
                check(part.length() > 0) { "Downloaded file is empty" }
                AtomicFileOps.promote(part, target)
                onProgress(100)
                return@withContext target
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                lastError = error
                if (attempt + 1 < MAX_ATTEMPTS) delay(RETRY_BASE_DELAY_MS * (1L shl attempt))
            }
        }
        throw IOException("Download failed after retries", lastError)
    }

    private suspend fun downloadAttempt(
        item: RemoteFileItem,
        part: File,
        onProgress: (Int) -> Unit,
    ) {
        var offset = part.takeIf { it.exists() }?.length() ?: 0L
        var response = apiClientFactory.service().download(
            path = item.path,
            range = offset.takeIf { it > 0 }?.let { "bytes=$it-" },
        )
        if (response.code() == 416) {
            part.delete()
            offset = 0L
            response = apiClientFactory.service().download(item.path)
        }

        check(response.isSuccessful) { "HTTP ${response.code()}" }
        val body = requireNotNull(response.body()) { "Empty response body" }
        val append = response.code() == 206 && offset > 0
        if (!append) offset = 0L
        val contentLength = body.contentLength().coerceAtLeast(0L)
        val total = item.size?.takeIf { it > 0 } ?: (offset + contentLength)

        body.use { responseBody ->
            responseBody.byteStream().use { input ->
                FileOutputStream(part, append).buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var written = offset
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (total > 0) onProgress(((written * 100) / total).toInt().coerceIn(0, 100))
                    }
                    output.flush()
                }
            }
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 4
        const val RETRY_BASE_DELAY_MS = 800L
    }
}
