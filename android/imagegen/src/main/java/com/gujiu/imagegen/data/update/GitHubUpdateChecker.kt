package com.gujiu.imagegen.data.update

import android.content.Context
import com.google.gson.annotations.SerializedName
import com.gujiu.imagegen.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class GitHubUpdateChecker(private val context: Context) {
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val api = Retrofit.Builder()
        .baseUrl("https://api.github.com/")
        .client(okHttp)
        .addConverterFactory(GsonConverterFactory.create())
        .build()
        .create(GitHubReleaseApi::class.java)

    suspend fun latestUpdate(): AppUpdate? = withContext(Dispatchers.IO) {
        val release = api.latestRelease(BuildConfig.GITHUB_REPO_OWNER, BuildConfig.GITHUB_REPO_NAME)
        if (release.draft || release.prerelease) return@withContext null
        val latestVersion = AppVersion.parse(release.tagName)
        val currentVersion = AppVersion.parse(BuildConfig.VERSION_NAME)
        if (latestVersion <= currentVersion) return@withContext null
        val apk = release.assets.firstOrNull { asset ->
            asset.name.endsWith(".apk", ignoreCase = true)
        } ?: throw IOException("Release has no APK asset")
        AppUpdate(
            versionName = release.tagName,
            title = release.name.orEmpty().ifBlank { release.tagName },
            downloadUrl = apk.downloadUrl,
            assetName = apk.name,
        )
    }

    suspend fun download(update: AppUpdate): File = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(update.downloadUrl)
            .header("Accept", "application/octet-stream")
            .build()
        val response = okHttp.newCall(request).execute()
        if (!response.isSuccessful) throw IOException("GitHub download HTTP ${response.code}")
        val body = response.body
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles().orEmpty().forEach { runCatching { it.delete() } }
        val target = File(dir, update.assetName.sanitizeApkName())
        body.byteStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        if (target.length() == 0L) throw IOException("Downloaded APK is empty")
        target
    }

    private fun String.sanitizeApkName(): String =
        replace(Regex("[\\u0000-\\u001F<>:\"/\\\\|?*]"), "_")
            .takeIf { it.endsWith(".apk", ignoreCase = true) }
            ?: "ComfyFloat-update.apk"
}

data class AppUpdate(
    val versionName: String,
    val title: String,
    val downloadUrl: String,
    val assetName: String,
)

private interface GitHubReleaseApi {
    @GET("repos/{owner}/{repo}/releases/latest")
    suspend fun latestRelease(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
    ): GitHubRelease
}

private data class GitHubRelease(
    @SerializedName("tag_name") val tagName: String,
    val name: String?,
    val draft: Boolean,
    val prerelease: Boolean,
    val assets: List<GitHubAsset>,
)

private data class GitHubAsset(
    val name: String,
    @SerializedName("browser_download_url") val downloadUrl: String,
)

private data class AppVersion(private val parts: List<Int>) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        val max = maxOf(parts.size, other.parts.size)
        repeat(max) { index ->
            val left = parts.getOrNull(index) ?: 0
            val right = other.parts.getOrNull(index) ?: 0
            if (left != right) return left.compareTo(right)
        }
        return 0
    }

    companion object {
        fun parse(raw: String): AppVersion {
            val cleaned = raw.trim().removePrefix("v").removePrefix("V")
            val parts = cleaned.split('.', '-', '_')
                .mapNotNull { token -> token.takeWhile { it.isDigit() }.toIntOrNull() }
            return AppVersion(parts.ifEmpty { listOf(0) })
        }
    }
}
