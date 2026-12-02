package com.gujiu.imagegen

import android.app.Application
import com.gujiu.imagegen.data.comfy.ComfyClient
import com.gujiu.imagegen.data.comfy.WorkflowRepository
import com.gujiu.imagegen.data.media.GeneratedHistoryStore
import com.gujiu.imagegen.data.media.ImageStore
import com.gujiu.imagegen.data.translate.TranslateClient
import com.gujiu.imagegen.data.update.GitHubUpdateChecker

class ImageGenApplication : Application() {
    val settingsStore by lazy { SettingsStore(this) }
    val comfyClient by lazy { ComfyClient(this, settingsStore) }
    val workflowRepository by lazy { WorkflowRepository(comfyClient) }
    val imageStore by lazy { ImageStore(this) }
    val generatedHistoryStore by lazy { GeneratedHistoryStore(this) }
    val translateClient by lazy { TranslateClient() }
    val updateChecker by lazy { GitHubUpdateChecker(this) }
}

val android.content.Context.imageGenApp: ImageGenApplication
    get() = applicationContext as ImageGenApplication
