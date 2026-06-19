package com.gujiu.pdf.data.files

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.gujiu.pdf.data.model.UploadCompleteResponse
import com.gujiu.pdf.data.model.UploadStartRequest
import com.gujiu.pdf.data.network.ApiClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.EOFException
import java.io.IOException
import java.security.MessageDigest

class UploadRepository(
    context: Context,
    private val apiClientFactory: ApiClientFactory,
) {
    private val resolver = context.contentResolver

    suspend fun upload(uri: Uri, onProgress: (Int) -> Unit): UploadCompleteResponse = withContext(Dispatchers.IO) {
        val source = describe(uri)
        require(source.name.endsWith(".pdf", ignoreCase = true)) { "Only PDF files can be uploaded" }
        require(source.size > 0) { "The selected PDF is empty" }

        val service = apiClientFactory.service()
        val session = service.startUpload(
            UploadStartRequest(filename = source.name, size = source.size),
        )
        var completed = false
        try {
            require(session.chunkSize > 0) { "Server returned an invalid chunk size" }
            resolver.openInputStream(uri)?.buffered()?.use { input ->
                var uploaded = 0L
                for (index in 0 until session.totalParts) {
                    currentCoroutineContext().ensureActive()
                    val expected = minOf(session.chunkSize.toLong(), source.size - uploaded).toInt()
                    val chunk = readExactly(input, expected)
                    uploadPartWithRetry(session.uploadId, index, chunk)
                    uploaded += chunk.size
                    onProgress(((uploaded * 100) / source.size).toInt().coerceIn(0, 100))
                }
            } ?: throw IOException("Unable to open the selected PDF")

            service.completeUpload(session.uploadId).also {
                completed = true
                onProgress(100)
            }
        } finally {
            if (!completed) runCatching { service.abortUpload(session.uploadId) }
        }
    }

    private suspend fun uploadPartWithRetry(uploadId: String, index: Int, bytes: ByteArray) {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
        val body = bytes.toRequestBody(OCTET_STREAM)
        var lastError: Throwable? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            currentCoroutineContext().ensureActive()
            try {
                val response = apiClientFactory.service().uploadPart(uploadId, index, digest, body)
                if (!response.isSuccessful) throw IOException("HTTP ${response.code()}")
                response.body()?.close()
                return
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                lastError = error
                if (attempt + 1 < MAX_ATTEMPTS) delay(RETRY_BASE_DELAY_MS * (1L shl attempt))
            }
        }
        throw IOException("Upload failed after retries", lastError)
    }

    private fun describe(uri: Uri): SourceDocument {
        var name: String? = null
        var size: Long? = null
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) name = cursor.getString(nameIndex)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        val resolvedName = PathFileUtils.sanitizePdfName(name ?: uri.lastPathSegment ?: "upload.pdf")
        val resolvedSize = size ?: resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        require(resolvedSize != null && resolvedSize >= 0) { "Unable to determine PDF size" }
        return SourceDocument(resolvedName, resolvedSize)
    }

    private fun readExactly(input: java.io.InputStream, length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(result, offset, length - offset)
            if (read < 0) throw EOFException("PDF ended before the expected size")
            offset += read
        }
        return result
    }

    private data class SourceDocument(val name: String, val size: Long)

    private companion object {
        val OCTET_STREAM = "application/octet-stream".toMediaType()
        const val MAX_ATTEMPTS = 4
        const val RETRY_BASE_DELAY_MS = 800L
    }
}
