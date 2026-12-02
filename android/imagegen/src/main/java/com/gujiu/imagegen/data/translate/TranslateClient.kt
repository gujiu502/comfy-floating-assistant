package com.gujiu.imagegen.data.translate

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

class TranslateClient {
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun zhToEn(text: String): String = withContext(Dispatchers.IO) {
        val url = "https://translate.googleapis.com/translate_a/single"
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "zh-CN")
            .addQueryParameter("tl", "en")
            .addQueryParameter("dt", "t")
            .addQueryParameter("q", text)
            .build()
        val request = Request.Builder().url(url).get().build()
        okHttp.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("翻译失败：HTTP ${response.code}")
            val body = response.body.string()
            parseGoogleTranslation(body).ifBlank { throw IOException("翻译结果为空") }
        }
    }

    companion object {
        fun hasChinese(text: String): Boolean =
            text.any { it in '\u4e00'..'\u9fff' }

        internal fun parseGoogleTranslation(raw: String): String {
            val root = JsonParser.parseString(raw).asJsonArray
            val sentences = root.get(0).asJsonArray
            return sentences.joinToString(separator = "") { item ->
                item.asJsonArray.get(0).asString
            }.trim()
        }
    }
}
