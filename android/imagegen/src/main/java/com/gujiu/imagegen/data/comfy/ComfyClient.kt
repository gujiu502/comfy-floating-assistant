package com.gujiu.imagegen.data.comfy

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.gujiu.imagegen.SettingsStore
import com.gujiu.imagegen.UrlUtils
import com.gujiu.imagegen.data.workflow.RunOptions
import com.gujiu.imagegen.data.workflow.WorkflowAnalyzer
import com.gujiu.imagegen.data.workflow.WorkflowTemplate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class ComfyClient(
    private val context: Context,
    private val settingsStore: SettingsStore,
) {
    private val gson = Gson()
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile private var cachedBaseUrl: String? = null
    @Volatile private var cachedService: ComfyApiService? = null

    suspend fun testConnection() {
        service().systemStats()
    }

    suspend fun objectInfo(): JsonObject = service().objectInfo()

    suspend fun workflowFiles(): List<String> {
        val svc = service()
        val element = runCatching {
            svc.listUserDataV2(dir = "workflows/", recurse = true, fullInfo = true)
        }.getOrElse {
            svc.listUserDataV1(dir = "workflows/", recurse = true, fullInfo = true)
        }
        val paths = UserDataParser.workflowJsonPaths(element)
            .filterNot { it.equals("comfy.settings.json", ignoreCase = true) }
        val workflowPaths = paths.filter { it.startsWith("workflows/", ignoreCase = true) }
        return workflowPaths.ifEmpty { paths }
    }

    suspend fun userDataText(path: String): String {
        val candidates = if (path.startsWith("workflows/")) {
            listOf(path)
        } else {
            listOf("workflows/$path", path)
        }
        var lastError: IOException? = null
        for (candidate in candidates) {
            val response = service().getUserData("userdata/${encodeRelativePath(candidate)}")
            if (response.isSuccessful) {
                return response.body()?.string() ?: throw IOException("Empty workflow: $candidate")
            }
            lastError = IOException("HTTP ${response.code()} reading $candidate")
        }
        throw lastError ?: IOException("Unable to read $path")
    }

    suspend fun runWorkflow(
        template: WorkflowTemplate,
        prompt: String,
        imageUris: List<Uri?>,
        turboMode: Boolean = false,
        onProgress: (String) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        require(template.summary.runnable) { template.summary.message }
        template.summary.imageSlots.forEachIndexed { index, slot ->
            require(!slot.required || imageUris.getOrNull(index) != null) {
                "Workflow requires image ${index + 1}"
            }
        }

        onProgress("正在上传图片…")
        val uploaded = imageUris.take(template.summary.imageSlots.size).map { uri ->
            uri?.let { uploadImage(it) }
        }

        onProgress("正在提交工作流…")
        val workflow = WorkflowAnalyzer.patchWorkflow(
            template = template,
            prompt = prompt,
            uploadedImageNames = uploaded,
            options = RunOptions(turboMode = turboMode),
        )
        val clientId = UUID.randomUUID().toString()
        val queueResponse = service().queuePrompt(QueuePromptRequest(prompt = workflow, client_id = clientId))
        if (!queueResponse.isSuccessful) {
            throw IOException(comfyErrorMessage(queueResponse.code(), queueResponse.errorBody()?.string()))
        }
        val queued = queueResponse.body()
            ?: throw IOException("ComfyUI rejected workflow: empty response")
        val promptId = queued.prompt_id
            ?: throw IOException("ComfyUI rejected workflow: ${queued.error ?: queued.node_errors ?: "unknown error"}")

        onProgress("ComfyUI 正在生成…")
        awaitWebSocketCompletion(promptId, clientId, onProgress)
        val history = waitForHistory(promptId)
        val outputs = outputImages(history, promptId)
        val first = outputs.firstOrNull() ?: throw IOException("No output image found")

        onProgress("正在下载结果…")
        downloadOutput(first)
    }

    private fun service(): ComfyApiService {
        val baseUrl = settingsStore.comfyUrl
        val existing = cachedService
        if (existing != null && cachedBaseUrl == baseUrl) return existing
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttp)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ComfyApiService::class.java)
            .also {
                cachedBaseUrl = baseUrl
                cachedService = it
            }
    }

    private suspend fun uploadImage(uri: Uri): String {
        val resolver = context.contentResolver
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Cannot read selected image")
        val mimeType = resolver.getType(uri) ?: "image/png"
        val filename = displayName(uri) ?: "input_${System.currentTimeMillis()}.${extensionFor(mimeType)}"
        val body = bytes.toRequestBody(mimeType.toMediaTypeOrNull())
        val part = MultipartBody.Part.createFormData("image", filename, body)
        val overwrite = "true".toRequestBody("text/plain".toMediaType())
        val response = service().uploadImage(part, overwrite)
        val subfolder = response.subfolder.orEmpty().trim('/')
        return if (subfolder.isBlank()) response.name else "$subfolder/${response.name}"
    }

    private suspend fun awaitWebSocketCompletion(
        promptId: String,
        clientId: String,
        onProgress: (String) -> Unit,
    ) {
        val completed = CompletableDeferred<Unit>()
        val url = UrlUtils.webSocketUrl(settingsStore.comfyUrl, clientId)
        val request = Request.Builder().url(url).build()
        val socket = okHttp.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() ?: return
                when (json.get("type")?.asString) {
                    "progress" -> {
                        val data = json.getAsJsonObject("data") ?: return
                        val value = data.get("value")?.asInt ?: return
                        val max = data.get("max")?.asInt ?: return
                        onProgress("ComfyUI 正在生成… $value/$max")
                    }
                    "executing" -> {
                        val data = json.getAsJsonObject("data") ?: return
                        val node = data.get("node")
                        val currentPrompt = data.get("prompt_id")?.asString
                        if ((node == null || node.isJsonNull) && currentPrompt == promptId) {
                            completed.complete(Unit)
                        }
                    }
                    "execution_error" -> completed.complete(Unit)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                completed.complete(Unit)
            }
        })
        withTimeoutOrNull(180_000) { completed.await() }
        socket.close(1000, null)
    }

    private suspend fun waitForHistory(promptId: String): JsonObject {
        repeat(180) {
            val history = runCatching { service().history(promptId) }.getOrNull()
            if (history != null && outputImages(history, promptId).isNotEmpty()) return history
            delay(1_000)
        }
        throw IOException("Timed out waiting for ComfyUI output")
    }

    private fun outputImages(history: JsonObject, promptId: String): List<OutputImage> {
        val root = history.getAsJsonObject(promptId) ?: history
        val outputs = root.getAsJsonObject("outputs") ?: return emptyList()
        return outputs.entrySet().flatMap { (_, nodeOutput) ->
            val images = nodeOutput.asJsonObject.getAsJsonArray("images") ?: return@flatMap emptyList()
            images.mapNotNull { element ->
                val image = element.asJsonObject
                val filename = image.get("filename")?.asString ?: return@mapNotNull null
                OutputImage(
                    filename = filename,
                    subfolder = image.get("subfolder")?.asString ?: "",
                    type = image.get("type")?.asString ?: "output",
                )
            }
        }
    }

    private fun comfyErrorMessage(code: Int, rawBody: String?): String {
        val fallback = "ComfyUI HTTP $code"
        if (rawBody.isNullOrBlank()) return fallback
        val json = runCatching { JsonParser.parseString(rawBody).asJsonObject }.getOrNull()
            ?: return "$fallback: ${rawBody.take(240)}"
        val main = json.getAsJsonObject("error")
            ?.get("message")
            ?.asString
            .orEmpty()
            .ifBlank { fallback }
        val nodeMessages = json.getAsJsonObject("node_errors")
            ?.entrySet()
            .orEmpty()
            .flatMap { (nodeId, value) ->
                val node = value.asJsonObject
                val classType = node.get("class_type")?.asString.orEmpty()
                node.getAsJsonArray("errors")
                    ?.mapNotNull { error ->
                        error.asJsonObject
                            .get("details")
                            ?.asString
                            ?.takeIf { it.isNotBlank() }
                            ?.let { "$nodeId $classType: $it" }
                    }
                    .orEmpty()
            }
            .take(3)
        return (listOf(main) + nodeMessages).joinToString("; ")
    }

    private suspend fun downloadOutput(output: OutputImage): File {
        val response = service().view(output.filename, output.subfolder, output.type)
        if (!response.isSuccessful) throw IOException("HTTP ${response.code()} downloading output")
        val body = response.body() ?: throw IOException("Empty output")
        val dir = File(context.cacheDir, "generated").apply { mkdirs() }
        val target = File(dir, output.filename.substringAfterLast('/'))
        body.writeTo(target)
        return target
    }

    private fun ResponseBody.writeTo(target: File) {
        byteStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun displayName(uri: Uri): String? {
        val cursor: Cursor? = context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )
        return cursor?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.sanitizeFilename()
    }

    private fun encodeRelativePath(path: String): String =
        Uri.encode(path.trimStart('/'))

    private fun extensionFor(mimeType: String): String = when (mimeType.lowercase()) {
        "image/jpeg" -> "jpg"
        "image/webp" -> "webp"
        else -> "png"
    }

    private fun String.sanitizeFilename(): String =
        replace(Regex("[\\u0000-\\u001F<>:\"/\\\\|?*]"), "_").ifBlank { "image.png" }
}
