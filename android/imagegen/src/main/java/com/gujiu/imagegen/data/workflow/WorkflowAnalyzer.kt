package com.gujiu.imagegen.data.workflow

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

object WorkflowAnalyzer {
    private const val TURBO_STEPS = 8
    private val turboStepInputNames = setOf(
        "steps",
        "step",
        "num_steps",
        "steps_num",
        "sample_steps",
        "sampling_steps",
        "scheduler_steps",
        "denoise_steps",
        "total_steps",
    )

    private val connectionTypes = setOf(
        "MODEL",
        "CLIP",
        "VAE",
        "LATENT",
        "LATENT_IMAGE",
        "CONDITIONING",
        "IMAGE",
        "MASK",
        "CONTROL_NET",
        "STYLE_MODEL",
        "UPSCALE_MODEL",
    )

    fun analyze(path: String, workflow: JsonObject, objectInfo: JsonObject?): WorkflowTemplate {
        val apiWorkflow = when {
            isApiFormat(workflow) -> workflow.deepCopy()
            isSaveFormat(workflow) -> convertSaveFormat(workflow, objectInfo)
            else -> null
        }
        val name = path.substringAfterLast('/').removeSuffix(".json").ifBlank { path }
        if (apiWorkflow == null) {
            return WorkflowTemplate(
                summary = WorkflowSummary(
                    path = path,
                    name = name,
                    mode = WorkflowMode.TEXT_TO_IMAGE,
                    promptSlot = null,
                    imageSlots = emptyList(),
                    runnable = false,
                    message = "需要手动导出 API 格式",
                ),
                apiWorkflow = null,
                originalWorkflow = workflow,
            )
        }

        val promptSlot = findPromptSlot(apiWorkflow)
        val imageSlots = findImageSlots(apiWorkflow)
        val mode = when (imageSlots.size) {
            0 -> WorkflowMode.TEXT_TO_IMAGE
            1 -> WorkflowMode.IMAGE_TO_IMAGE
            else -> WorkflowMode.MULTI_IMAGE
        }
        val message = when {
            promptSlot == null -> "没有找到 CLIPTextEncode 提示词节点"
            imageSlots.size > 3 -> "首版最多支持 3 张输入图"
            else -> "OK"
        }
        return WorkflowTemplate(
            summary = WorkflowSummary(
                path = path,
                name = name,
                mode = mode,
                promptSlot = promptSlot,
                imageSlots = imageSlots,
                runnable = promptSlot != null && imageSlots.size <= 3,
                message = message,
            ),
            apiWorkflow = apiWorkflow,
            originalWorkflow = workflow,
        )
    }

    fun isApiFormat(workflow: JsonObject): Boolean {
        if (workflow.has("nodes") || workflow.has("links")) return false
        return workflow.entrySet().any { (key, value) ->
            key.toIntOrNull() != null &&
                value.isJsonObject &&
                value.asJsonObject.has("class_type")
        }
    }

    fun isSaveFormat(workflow: JsonObject): Boolean =
        workflow.get("nodes")?.isJsonArray == true && workflow.get("links")?.isJsonArray == true

    fun convertSaveFormat(workflow: JsonObject, objectInfo: JsonObject?): JsonObject? {
        val expandedWorkflow = expandSubgraphs(workflow)
        val nodes = expandedWorkflow.getAsJsonArray("nodes") ?: return null
        val info = objectInfo ?: return null
        val api = JsonObject()
        val executableNodes = nodes
            .mapNotNull { it.asJsonObjectOrNull() }
            .filter { isExecutableSaveNode(it) }
            .filterNot { isUiOnlyNode(it, info) }
        val nodeById = executableNodes.mapNotNull { node ->
            node.get("id")?.asStringOrNull()?.let { id -> id to node }
        }.toMap()

        val linkTargets = buildLinkTargets(expandedWorkflow.getAsJsonArray("links"), nodeById)
        for (node in executableNodes) {
            val id = node.get("id")?.asStringOrNull() ?: continue
            val classType = node.get("type")?.asStringOrNull() ?: continue
            val converted = JsonObject()
            val inputs = JsonObject()
            linkTargets[id]?.forEach { (inputName, source) ->
                inputs.add(inputName, JsonArray().apply {
                    add(source.fromNodeId)
                    add(source.fromSlot)
                })
            }

            val widgetNames = widgetInputNames(classType, info)
            val widgetValues = node.getAsJsonArray("widgets_values")
            if (widgetValues != null) {
                widgetValues.forEachIndexed { index, value ->
                    val inputName = widgetNames.getOrNull(index) ?: return@forEachIndexed
                    if (!inputs.has(inputName)) inputs.add(inputName, value.deepCopy())
                }
            }

            converted.add("inputs", inputs)
            converted.addProperty("class_type", classType)
            val title = node.get("title")?.asStringOrNull() ?: classType
            converted.add("_meta", JsonObject().apply { addProperty("title", title) })
            optionalInputNames(node).takeIf { it.isNotEmpty() }?.let { names ->
                converted.add("_imagegen_optional_inputs", JsonArray().apply { names.forEach(::add) })
            }
            api.add(id, converted)
        }
        return if (api.size() > 0) api else null
    }

    fun findPromptSlot(apiWorkflow: JsonObject): PromptSlot? {
        val promptNodes = apiWorkflow.entrySet().mapNotNull { (id, value) ->
            val node = value.asJsonObjectOrNull() ?: return@mapNotNull null
            val classType = node.get("class_type")?.asStringOrNull() ?: return@mapNotNull null
            val inputs = node.getAsJsonObject("inputs") ?: return@mapNotNull null
            val inputName = when {
                inputs.get("text")?.isJsonPrimitive == true -> "text"
                inputs.get("prompt")?.isJsonPrimitive == true -> "prompt"
                else -> null
            } ?: return@mapNotNull null
            val looksLikeTextEncoder = classType == "CLIPTextEncode" ||
                classType.contains("TextEncode", ignoreCase = true) ||
                classType.contains("Prompt", ignoreCase = true)
            if (!looksLikeTextEncoder) return@mapNotNull null
            Triple(id, node, inputName)
        }
        val positive = promptNodes.firstOrNull { (_, node) ->
            val title = node.getAsJsonObject("_meta")?.get("title")?.asStringOrNull().orEmpty().lowercase()
            "negative" !in title && "负" !in title
        }
        return (positive ?: promptNodes.firstOrNull())?.let { (id, _, inputName) ->
            PromptSlot(id, inputName)
        }
    }

    fun findImageSlots(apiWorkflow: JsonObject): List<ImageSlot> {
        val promptSlotNodeId = findPromptSlot(apiWorkflow)?.nodeId
        val nodes = apiWorkflow.entrySet().mapNotNull { (id, value) ->
            value.asJsonObjectOrNull()?.let { id to it }
        }
        val nodeById = nodes.toMap()
        val loadImageNodeIds = nodes
            .filter { (_, node) -> node.get("class_type")?.asStringOrNull().orEmpty().contains("LoadImage", ignoreCase = true) }
            .map { (id, _) -> id }
            .toSet()
        val loadImageRequirement = mutableMapOf<String, Boolean>()

        nodes.forEach { (_, node) ->
            val inputs = node.getAsJsonObject("inputs") ?: return@forEach
            val optionalInputs = node.getAsJsonArray("_imagegen_optional_inputs")
                ?.mapNotNull { it.asStringOrNull() }
                .orEmpty()
                .toSet()
            inputs.entrySet().forEach { (inputName, inputValue) ->
                val sourceId = inputValue.asConnectionSourceId() ?: return@forEach
                if (sourceId !in loadImageNodeIds) return@forEach
                val required = inputName !in optionalInputs && isRequiredImageInput(inputName)
                loadImageRequirement[sourceId] = (loadImageRequirement[sourceId] ?: false) || required
            }
        }

        val slots = mutableListOf<ImageSlot>()
        var loadImageIndex = 0
        nodes.forEach { (id, node) ->
            val inputs = node.getAsJsonObject("inputs") ?: return@forEach
            val classType = node.get("class_type")?.asStringOrNull().orEmpty()
            if (classType.contains("LoadImage", ignoreCase = true) && inputs.has("image")) {
                slots.add(
                    ImageSlot(
                        nodeId = id,
                        inputName = "image",
                        required = loadImageRequirement[id] ?: (loadImageIndex == 0),
                        patchMode = ImageSlotPatchMode.LOAD_IMAGE,
                    ),
                )
                loadImageIndex += 1
            }
        }

        val existingTargetInputs = nodes.flatMap { (id, node) ->
            node.getAsJsonObject("inputs")?.entrySet().orEmpty().map { (inputName, value) ->
                Triple(id, inputName, value.asConnectionSourceId())
            }
        }.filter { (_, inputName, sourceId) ->
            inputName.startsWith("image", ignoreCase = true) && sourceId != null
        }.map { (id, inputName, _) -> id to inputName }.toSet()

        nodes.forEach { (id, node) ->
            if (isNegativeNode(node)) return@forEach
            imageInputNamesForClass(node.get("class_type")?.asStringOrNull().orEmpty()).forEach { inputName ->
                if (promptSlotNodeId != null && id != promptSlotNodeId) return@forEach
                if (id to inputName in existingTargetInputs) return@forEach
                slots.add(
                    ImageSlot(
                        nodeId = id,
                        inputName = inputName,
                        required = isRequiredImageInput(inputName),
                        patchMode = ImageSlotPatchMode.IMAGE_CONNECTION,
                    ),
                )
            }
        }

        return slots.mapIndexed { index, slot ->
            slot.copy(required = index == 0)
        }
    }

    fun patchWorkflow(
        template: WorkflowTemplate,
        prompt: String,
        uploadedImageNames: List<String?>,
        options: RunOptions = RunOptions(),
    ): JsonObject {
        val api = template.apiWorkflow?.deepCopy()
            ?: error("Workflow is not runnable")
        val promptSlot = template.summary.promptSlot ?: error("Workflow has no prompt slot")
        patchablePromptSlots(api, promptSlot).forEach { slot ->
            api.getAsJsonObject(slot.nodeId)
                ?.getAsJsonObject("inputs")
                ?.addProperty(slot.inputName, prompt)
        }

        val fallbackImageName = uploadedImageNames.firstOrNull { it != null }
        template.summary.imageSlots.forEachIndexed { index, slot ->
            val imageName = uploadedImageNames.getOrNull(index) ?: if (slot.required) null else fallbackImageName
            if (imageName == null) {
                if (!slot.required) disconnectOptionalSlot(api, slot)
                return@forEachIndexed
            }
            when (slot.patchMode) {
                ImageSlotPatchMode.LOAD_IMAGE -> {
                    api.getAsJsonObject(slot.nodeId)
                        ?.getAsJsonObject("inputs")
                        ?.addProperty(slot.inputName, imageName)
                }
                ImageSlotPatchMode.IMAGE_CONNECTION -> {
                    val loaderId = imageLoaderNodeId(index, slot)
                    api.add(loaderId, JsonObject().apply {
                        add("inputs", JsonObject().apply { addProperty("image", imageName) })
                        addProperty("class_type", "LoadImage")
                        add("_meta", JsonObject().apply { addProperty("title", "ImageGen input ${index + 1}") })
                    })
                    api.getAsJsonObject(slot.nodeId)
                        ?.getAsJsonObject("inputs")
                        ?.add(slot.inputName, JsonArray().apply {
                            add(loaderId)
                            add(0)
                        })
                }
            }
        }
        if (options.turboMode) applyTurboMode(api)
        return api
    }

    fun parseJsonObject(raw: String): JsonObject =
        JsonParser.parseString(raw).asJsonObject

    private data class LinkSource(val fromNodeId: String, val fromSlot: Int)
    private data class LinkSpec(
        val id: String,
        val fromNodeId: String,
        val fromSlot: Int,
        val toNodeId: String,
        val toSlot: Int,
        val type: String? = null,
    )

    private fun expandSubgraphs(workflow: JsonObject): JsonObject {
        val subgraphs = workflow.getAsJsonObject("definitions")
            ?.getAsJsonArray("subgraphs")
            ?: return workflow
        val subgraphById = subgraphs.mapNotNull { element ->
            val subgraph = element.asJsonObjectOrNull() ?: return@mapNotNull null
            val id = subgraph.get("id")?.asStringOrNull() ?: return@mapNotNull null
            id to subgraph
        }.toMap()
        if (subgraphById.isEmpty()) return workflow

        val topNodes = workflow.getAsJsonArray("nodes")
            ?.mapNotNull { it.asJsonObjectOrNull() }
            ?.filter { isExecutableSaveNode(it) }
            ?: return workflow
        val topLinks = workflow.getAsJsonArray("links")
            ?.mapNotNull { parseLinkSpec(it) }
            .orEmpty()
        val subgraphNodeIds = topNodes.mapNotNull { node ->
            val type = node.get("type")?.asStringOrNull() ?: return@mapNotNull null
            val id = node.get("id")?.asStringOrNull() ?: return@mapNotNull null
            if (subgraphById.containsKey(type)) id else null
        }.toSet()
        if (subgraphNodeIds.isEmpty()) return workflow

        val topInputSources = topLinks.associate { link ->
            (link.toNodeId to link.toSlot) to LinkSource(link.fromNodeId, link.fromSlot)
        }
        val subgraphOutputSources = mutableMapOf<Pair<String, Int>, LinkSource>()

        topNodes.forEach { node ->
            val outerId = node.get("id")?.asStringOrNull() ?: return@forEach
            val subgraph = subgraphById[node.get("type")?.asStringOrNull()] ?: return@forEach
            subgraph.getAsJsonArray("links")
                ?.mapNotNull { parseLinkSpec(it) }
                .orEmpty()
                .filter { it.toNodeId == "-20" }
                .forEach { link ->
                    subgraphOutputSources[outerId to link.toSlot] = LinkSource(namespacedId(outerId, link.fromNodeId), link.fromSlot)
                }
        }

        fun resolveSource(source: LinkSource): LinkSource =
            if (source.fromNodeId in subgraphNodeIds) {
                subgraphOutputSources[source.fromNodeId to source.fromSlot] ?: source
            } else {
                source
            }

        val expandedNodes = JsonArray()
        val expandedLinks = JsonArray()

        topNodes.forEach { node ->
            val outerId = node.get("id")?.asStringOrNull() ?: return@forEach
            val subgraph = subgraphById[node.get("type")?.asStringOrNull()]
            if (subgraph == null) {
                expandedNodes.add(node.deepCopy())
            } else {
                subgraph.getAsJsonArray("nodes")
                    ?.mapNotNull { it.asJsonObjectOrNull() }
                    .orEmpty()
                    .forEach { innerNode ->
                        expandedNodes.add(innerNode.deepCopy().apply {
                            val innerId = get("id")?.asStringOrNull() ?: return@forEach
                            addProperty("id", namespacedId(outerId, innerId))
                        })
                    }
            }
        }

        topNodes.forEach { node ->
            val outerId = node.get("id")?.asStringOrNull() ?: return@forEach
            val subgraph = subgraphById[node.get("type")?.asStringOrNull()] ?: return@forEach
            val subgraphInputs = subgraph.getAsJsonArray("inputs")
            subgraph.getAsJsonArray("links")
                ?.mapNotNull { parseLinkSpec(it) }
                .orEmpty()
                .forEach { link ->
                    if (link.toNodeId == "-20") return@forEach
                    if (link.fromNodeId == "-10") {
                        val inputType = subgraphInputs?.getOrNull(link.fromSlot)
                            ?.asJsonObjectOrNull()
                            ?.get("type")
                            ?.asStringOrNull()
                        if (!isConnectionType(inputType)) return@forEach
                        val externalSource = topInputSources[outerId to link.fromSlot] ?: return@forEach
                        val source = resolveSource(externalSource)
                        expandedLinks.add(
                            linkArray(
                                id = link.id,
                                fromNodeId = source.fromNodeId,
                                fromSlot = source.fromSlot,
                                toNodeId = namespacedId(outerId, link.toNodeId),
                                toSlot = link.toSlot,
                                type = link.type,
                            ),
                        )
                    } else {
                        expandedLinks.add(
                            linkArray(
                                id = link.id,
                                fromNodeId = namespacedId(outerId, link.fromNodeId),
                                fromSlot = link.fromSlot,
                                toNodeId = namespacedId(outerId, link.toNodeId),
                                toSlot = link.toSlot,
                                type = link.type,
                            ),
                        )
                    }
                }
        }

        topLinks.forEach { link ->
            if (link.toNodeId in subgraphNodeIds) return@forEach
            val source = resolveSource(LinkSource(link.fromNodeId, link.fromSlot))
            expandedLinks.add(
                linkArray(
                    id = link.id,
                    fromNodeId = source.fromNodeId,
                    fromSlot = source.fromSlot,
                    toNodeId = link.toNodeId,
                    toSlot = link.toSlot,
                    type = link.type,
                ),
            )
        }

        return JsonObject().apply {
            add("nodes", expandedNodes)
            add("links", expandedLinks)
        }
    }

    private fun buildLinkTargets(
        links: JsonArray?,
        nodeById: Map<String, JsonObject>,
    ): Map<String, Map<String, LinkSource>> {
        if (links == null) return emptyMap()
        val result = mutableMapOf<String, MutableMap<String, LinkSource>>()
        for (link in links) {
            val spec = parseLinkSpec(link) ?: continue
            val inputName = inputNameForLink(nodeById[spec.toNodeId], spec.id) ?: continue
            result.getOrPut(spec.toNodeId) { mutableMapOf() }[inputName] = LinkSource(spec.fromNodeId, spec.fromSlot)
        }
        return result
    }

    private fun parseLinkSpec(element: JsonElement): LinkSpec? {
        element.asJsonArrayOrNull()?.let { values ->
            if (values.size() < 5) return null
            return LinkSpec(
                id = values[0].asStringOrNull() ?: return null,
                fromNodeId = values[1].asStringOrNull() ?: return null,
                fromSlot = values[2].asIntOrNull() ?: 0,
                toNodeId = values[3].asStringOrNull() ?: return null,
                toSlot = values[4].asIntOrNull() ?: 0,
                type = values.getOrNull(5)?.asStringOrNull(),
            )
        }
        element.asJsonObjectOrNull()?.let { obj ->
            return LinkSpec(
                id = obj.get("id")?.asStringOrNull() ?: return null,
                fromNodeId = obj.get("origin_id")?.asStringOrNull() ?: return null,
                fromSlot = obj.get("origin_slot")?.asIntOrNull() ?: 0,
                toNodeId = obj.get("target_id")?.asStringOrNull() ?: return null,
                toSlot = obj.get("target_slot")?.asIntOrNull() ?: 0,
                type = obj.get("type")?.asStringOrNull(),
            )
        }
        return null
    }

    private fun linkArray(
        id: String,
        fromNodeId: String,
        fromSlot: Int,
        toNodeId: String,
        toSlot: Int,
        type: String?,
    ): JsonArray = JsonArray().apply {
        add(id)
        add(fromNodeId)
        add(fromSlot)
        add(toNodeId)
        add(toSlot)
        if (type != null) add(type)
    }

    private fun namespacedId(prefix: String, id: String): String = "$prefix:$id"

    private fun isConnectionType(type: String?): Boolean =
        type?.uppercase() in connectionTypes

    private fun optionalInputNames(node: JsonObject): List<String> =
        node.getAsJsonArray("inputs")
            ?.mapNotNull { it.asJsonObjectOrNull() }
            .orEmpty()
            .filter { input ->
                input.get("shape") != null ||
                    !isRequiredImageInput(input.get("name")?.asStringOrNull().orEmpty())
            }
            .mapNotNull { it.get("name")?.asStringOrNull() }

    private fun imageInputNamesForClass(classType: String): List<String> =
        when {
            classType == "TextEncodeQwenImageEditPlus" ||
                classType == "TextEncodeZImageOmni" -> listOf("image1", "image2", "image3")
            classType == "TextEncodeQwenImageEdit" -> listOf("image")
            else -> emptyList()
        }

    private fun isRequiredImageInput(inputName: String): Boolean {
        val normalized = inputName.lowercase()
        return normalized == "image" || normalized == "image1"
    }

    private fun isNegativeNode(node: JsonObject): Boolean {
        val title = node.getAsJsonObject("_meta")
            ?.get("title")
            ?.asStringOrNull()
            .orEmpty()
            .lowercase()
        return "negative" in title || "负" in title
    }

    private fun patchablePromptSlots(apiWorkflow: JsonObject, fallback: PromptSlot): List<PromptSlot> {
        val negativePromptNodeIds = negativePromptNodeIds(apiWorkflow)
        val slots = apiWorkflow.entrySet().mapNotNull { (id, value) ->
            val node = value.asJsonObjectOrNull() ?: return@mapNotNull null
            val classType = node.get("class_type")?.asStringOrNull() ?: return@mapNotNull null
            val inputs = node.getAsJsonObject("inputs") ?: return@mapNotNull null
            val inputName = when {
                inputs.get("text")?.isJsonPrimitive == true -> "text"
                inputs.get("prompt")?.isJsonPrimitive == true -> "prompt"
                else -> null
            } ?: return@mapNotNull null
            val looksLikeTextEncoder = classType == "CLIPTextEncode" ||
                classType.contains("TextEncode", ignoreCase = true) ||
                classType.contains("Prompt", ignoreCase = true)
            if (id in negativePromptNodeIds || !looksLikeTextEncoder || isNegativePromptNode(node)) return@mapNotNull null
            PromptSlot(id, inputName)
        }
        return slots.ifEmpty { listOf(fallback) }.distinct()
    }

    private fun negativePromptNodeIds(apiWorkflow: JsonObject): Set<String> =
        apiWorkflow.entrySet().flatMap { (_, value) ->
            val inputs = value.asJsonObjectOrNull()
                ?.getAsJsonObject("inputs")
                ?: return@flatMap emptyList()
            inputs.entrySet().mapNotNull { (inputName, inputValue) ->
                val normalized = inputName.lowercase()
                if ("negative" !in normalized) return@mapNotNull null
                inputValue.asConnectionSourceId()
            }
        }.toSet()

    private fun isNegativePromptNode(node: JsonObject): Boolean {
        val title = node.getAsJsonObject("_meta")
            ?.get("title")
            ?.asStringOrNull()
            .orEmpty()
            .lowercase()
        return "negative" in title || "\u8d1f" in title
    }

    private fun applyTurboMode(api: JsonObject) {
        api.entrySet().forEach { (_, value) ->
            val node = value.asJsonObjectOrNull() ?: return@forEach
            val inputs = node.getAsJsonObject("inputs") ?: return@forEach
            val classType = node.get("class_type")?.asStringOrNull().orEmpty()
            val title = node.getAsJsonObject("_meta")
                ?.get("title")
                ?.asStringOrNull()
                .orEmpty()
            val isSamplingNode = classType.contains("Scheduler", ignoreCase = true) ||
                classType.contains("Sampler", ignoreCase = true)
            inputs.entrySet().forEach { (inputName, inputValue) ->
                val normalized = inputName.lowercase()
                if (normalized in turboStepInputNames || (isSamplingNode && "step" in normalized)) {
                    patchTurboStepInput(api, inputs, inputName, inputValue)
                }
            }
            if (title.contains("step", ignoreCase = true) || "\u6b65" in title) {
                patchMaxIntInput(inputs, "value", TURBO_STEPS)
            }
        }
    }

    private fun patchTurboStepInput(
        api: JsonObject,
        inputs: JsonObject,
        inputName: String,
        inputValue: JsonElement,
    ) {
        if (inputValue.asIntOrNull() != null) {
            patchMaxIntInput(inputs, inputName, TURBO_STEPS)
            return
        }
        inputValue.asConnectionSourceId()?.let { sourceId ->
            patchConnectedStepSource(api, sourceId, mutableSetOf())
        }
    }

    private fun patchConnectedStepSource(api: JsonObject, nodeId: String, visited: MutableSet<String>) {
        if (!visited.add(nodeId)) return
        val node = api.getAsJsonObject(nodeId) ?: return
        val inputs = node.getAsJsonObject("inputs") ?: return
        patchMaxIntInput(inputs, "value", TURBO_STEPS)
        turboStepInputNames.forEach { patchMaxIntInput(inputs, it, TURBO_STEPS) }
        inputs.entrySet().forEach { (_, inputValue) ->
            inputValue.asConnectionSourceId()?.let { patchConnectedStepSource(api, it, visited) }
        }
    }

    private fun patchMaxIntInput(inputs: JsonObject, inputName: String, maxValue: Int) {
        val current = inputs.get(inputName)?.asIntOrNull() ?: return
        if (current > maxValue) inputs.addProperty(inputName, maxValue)
    }

    private fun isExecutableSaveNode(node: JsonObject): Boolean {
        val mode = node.get("mode")?.asIntOrNull() ?: 0
        return mode != 2 && mode != 4
    }

    private fun isUiOnlyNode(node: JsonObject, objectInfo: JsonObject): Boolean {
        val classType = node.get("type")?.asStringOrNull().orEmpty()
        if (objectInfo.has(classType)) return false
        val looksLikeNote = classType.contains("Note", ignoreCase = true)
        if (!looksLikeNote) return false
        val hasLinkedInput = node.getAsJsonArray("inputs")
            ?.mapNotNull { it.asJsonObjectOrNull() }
            .orEmpty()
            .any { it.get("link") != null && !it.get("link").isJsonNull }
        val hasLinkedOutput = node.getAsJsonArray("outputs")
            ?.mapNotNull { it.asJsonObjectOrNull() }
            .orEmpty()
            .any { output ->
                output.getAsJsonArray("links")?.size()?.let { it > 0 } == true
            }
        return !hasLinkedInput && !hasLinkedOutput
    }

    private fun disconnectOptionalSlot(api: JsonObject, slot: ImageSlot) {
        when (slot.patchMode) {
            ImageSlotPatchMode.LOAD_IMAGE -> {
                api.entrySet().forEach { (_, value) ->
                    val inputs = value.asJsonObjectOrNull()?.getAsJsonObject("inputs") ?: return@forEach
                    val toRemove = inputs.entrySet()
                        .filter { (_, inputValue) -> inputValue.asConnectionSourceId() == slot.nodeId }
                        .map { (inputName, _) -> inputName }
                    toRemove.forEach(inputs::remove)
                }
            }
            ImageSlotPatchMode.IMAGE_CONNECTION -> {
                api.getAsJsonObject(slot.nodeId)
                    ?.getAsJsonObject("inputs")
                    ?.remove(slot.inputName)
            }
        }
    }

    private fun imageLoaderNodeId(index: Int, slot: ImageSlot): String {
        val safeNode = slot.nodeId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val safeInput = slot.inputName.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return "__imagegen_${index + 1}_${safeNode}_$safeInput"
    }

    private fun inputNameForLink(node: JsonObject?, linkId: String): String? {
        val inputs = node?.getAsJsonArray("inputs") ?: return null
        return inputs.mapNotNull { it.asJsonObjectOrNull() }
            .firstOrNull { input -> input.get("link")?.asStringOrNull() == linkId }
            ?.get("name")
            ?.asStringOrNull()
    }

    private fun widgetInputNames(classType: String, objectInfo: JsonObject): List<String> {
        val nodeInfo = objectInfo.getAsJsonObject(classType) ?: return emptyList()
        val input = nodeInfo.getAsJsonObject("input") ?: return emptyList()
        val names = mutableListOf<String>()
        listOf("required", "optional").forEach { groupName ->
            val group = input.getAsJsonObject(groupName) ?: return@forEach
            group.entrySet().forEach { (name, definition) ->
                val type = definition.asJsonArrayOrNull()?.getOrNull(0)?.asStringOrNull()
                if (type == null || type !in connectionTypes) names.add(name)
            }
        }
        return names
    }
}

private fun JsonElement.asJsonObjectOrNull(): JsonObject? =
    if (isJsonObject) asJsonObject else null

private fun JsonElement.asJsonArrayOrNull(): JsonArray? =
    if (isJsonArray) asJsonArray else null

private fun JsonElement.asStringOrNull(): String? =
    runCatching {
        if (isJsonPrimitive && asJsonPrimitive.isString) asString else asString
    }.getOrNull()

private fun JsonElement.asIntOrNull(): Int? =
    runCatching { asInt }.getOrNull()

private fun JsonElement.asConnectionSourceId(): String? {
    val values = asJsonArrayOrNull() ?: return null
    if (values.size() < 2) return null
    return values[0].asStringOrNull()
}

private fun JsonArray.getOrNull(index: Int): JsonElement? =
    if (index in 0 until size()) get(index) else null
