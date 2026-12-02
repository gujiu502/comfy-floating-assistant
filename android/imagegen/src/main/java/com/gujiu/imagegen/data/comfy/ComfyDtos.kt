package com.gujiu.imagegen.data.comfy

import com.google.gson.JsonObject

data class UploadImageResponse(
    val name: String,
    val subfolder: String? = null,
    val type: String? = null,
)

data class QueuePromptRequest(
    val prompt: JsonObject,
    val client_id: String,
)

data class QueuePromptResponse(
    val prompt_id: String? = null,
    val number: Int? = null,
    val error: Any? = null,
    val node_errors: Any? = null,
)

data class OutputImage(
    val filename: String,
    val subfolder: String,
    val type: String,
)
