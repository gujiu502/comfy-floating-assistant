package com.gujiu.imagegen.data.comfy

import com.gujiu.imagegen.data.workflow.WorkflowAnalyzer
import com.gujiu.imagegen.data.workflow.WorkflowTemplate

class WorkflowRepository(private val client: ComfyClient) {
    @Volatile private var cachedWorkflows: List<WorkflowTemplate> = emptyList()

    fun cached(): List<WorkflowTemplate> = cachedWorkflows

    suspend fun testConnection(): Result<Unit> =
        runCatching { client.testConnection() }

    suspend fun refreshWorkflows(): List<WorkflowTemplate> {
        val objectInfo = runCatching { client.objectInfo() }.getOrNull()
        val files = client.workflowFiles()
        val workflows = files.mapNotNull { path ->
            runCatching {
                val workflow = WorkflowAnalyzer.parseJsonObject(client.userDataText(path))
                WorkflowAnalyzer.analyze(path, workflow, objectInfo)
            }.getOrNull()
        }.sortedBy { it.summary.name.lowercase() }
        cachedWorkflows = workflows
        return workflows
    }
}
