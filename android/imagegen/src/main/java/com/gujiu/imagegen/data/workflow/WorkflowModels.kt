package com.gujiu.imagegen.data.workflow

import com.google.gson.JsonObject

enum class WorkflowMode {
    TEXT_TO_IMAGE,
    IMAGE_TO_IMAGE,
    MULTI_IMAGE,
}

data class ImageSlot(
    val nodeId: String,
    val inputName: String,
    val required: Boolean = true,
    val patchMode: ImageSlotPatchMode = ImageSlotPatchMode.LOAD_IMAGE,
)

enum class ImageSlotPatchMode {
    LOAD_IMAGE,
    IMAGE_CONNECTION,
}

data class PromptSlot(
    val nodeId: String,
    val inputName: String = "text",
)

data class WorkflowSummary(
    val path: String,
    val name: String,
    val mode: WorkflowMode,
    val promptSlot: PromptSlot?,
    val imageSlots: List<ImageSlot>,
    val runnable: Boolean,
    val message: String,
) {
    val imageCount: Int = imageSlots.size
    val requiredImageCount: Int = imageSlots.count { it.required }

    fun displayMode(): String = when (mode) {
        WorkflowMode.TEXT_TO_IMAGE -> "文生图"
        WorkflowMode.IMAGE_TO_IMAGE -> "图生图"
        WorkflowMode.MULTI_IMAGE -> "${imageSlots.size} 图生图"
    }

    override fun toString(): String {
        val suffix = if (runnable) displayMode() else "不可运行"
        return "$name · $suffix"
    }
}

data class WorkflowTemplate(
    val summary: WorkflowSummary,
    val apiWorkflow: JsonObject?,
    val originalWorkflow: JsonObject,
)

data class RunOptions(
    val turboMode: Boolean = false,
)
