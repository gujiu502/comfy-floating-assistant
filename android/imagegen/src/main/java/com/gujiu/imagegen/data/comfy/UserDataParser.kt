package com.gujiu.imagegen.data.comfy

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

object UserDataParser {
    fun workflowJsonPaths(element: JsonElement): List<String> {
        val paths = mutableListOf<String>()
        collectPaths(element, paths)
        return paths
            .map { it.trimStart('/') }
            .filter { it.endsWith(".json", ignoreCase = true) }
            .distinct()
            .sorted()
    }

    private fun collectPaths(element: JsonElement?, paths: MutableList<String>) {
        when {
            element == null || element.isJsonNull -> Unit
            element.isJsonPrimitive -> {
                val value = runCatching { element.asString }.getOrNull()
                if (!value.isNullOrBlank()) paths.add(value)
            }
            element.isJsonArray -> collectArray(element.asJsonArray, paths)
            element.isJsonObject -> collectObject(element.asJsonObject, paths)
        }
    }

    private fun collectArray(array: JsonArray, paths: MutableList<String>) {
        array.forEach { collectPaths(it, paths) }
    }

    private fun collectObject(obj: JsonObject, paths: MutableList<String>) {
        val isDirectory = obj.get("is_dir")?.asBooleanOrNull()
            ?: obj.get("directory")?.asBooleanOrNull()
            ?: obj.get("type")?.asStringOrNull()?.equals("directory", ignoreCase = true)
            ?: false
        val path = obj.get("path")?.asStringOrNull()
            ?: obj.get("relative_path")?.asStringOrNull()
            ?: obj.get("name")?.asStringOrNull()
        if (!isDirectory && !path.isNullOrBlank()) paths.add(path)

        listOf("files", "items", "children", "data", "entries").forEach { key ->
            obj.get(key)?.let { collectPaths(it, paths) }
        }
    }
}

private fun JsonElement.asBooleanOrNull(): Boolean? =
    runCatching { asBoolean }.getOrNull()

private fun JsonElement.asStringOrNull(): String? =
    runCatching { asString }.getOrNull()
