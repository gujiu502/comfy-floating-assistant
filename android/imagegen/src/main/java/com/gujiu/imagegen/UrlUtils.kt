package com.gujiu.imagegen

import java.net.URI

object UrlUtils {
    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "URL is empty" }
        val uri = URI(trimmed)
        require(uri.scheme == "http" || uri.scheme == "https") { "Only http and https are supported" }
        require(!uri.host.isNullOrBlank()) { "URL has no host" }
        return if (trimmed.endsWith('/')) trimmed else "$trimmed/"
    }

    fun webSocketUrl(baseUrl: String, clientId: String): String {
        val uri = URI(normalizeBaseUrl(baseUrl))
        val scheme = if (uri.scheme == "https") "wss" else "ws"
        val port = if (uri.port == -1) "" else ":${uri.port}"
        val basePath = uri.path.trimEnd('/')
        return "$scheme://${uri.host}$port$basePath/ws?clientId=$clientId"
    }
}
