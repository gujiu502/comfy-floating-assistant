package com.gujiu.imagegen.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.google.gson.annotations.SerializedName
import com.gujiu.imagegen.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
        .followSslRedirects(false)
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
        val source = update.downloadUrl.toHttpUrlOrNull()
        if (source?.scheme != "https" || source.host != "github.com") {
            throw IOException("Invalid update source")
        }
        val request = Request.Builder().url(source).header("Accept", "application/octet-stream").build()
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, update.assetName.sanitizeApkName())
        val staging = File(dir, target.name + ".partial.apk")
        try {
            okHttp.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("GitHub download HTTP " + response.code)
                if (response.request.url.scheme != "https") throw IOException("Insecure update redirect")
                response.body.byteStream().use { input ->
                    staging.outputStream().use { output -> input.copyTo(output) }
                }
            }
            validateUpdate(staging)
            if (target.exists() && !target.delete()) throw IOException("Unable to replace cached update")
            if (!staging.renameTo(target)) throw IOException("Unable to stage verified update")
            target
        } finally {
            if (staging.exists()) staging.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun validateUpdate(file: File) {
        if (file.length() == 0L) throw IOException("Downloaded APK is empty")
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val apk = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw IOException("Invalid update APK")
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (apk.packageName != installed.packageName || versionCode(apk) <= versionCode(installed)) {
            throw IOException("Update APK package or version does not match")
        }
        val expected = currentCertificateSet(installed)
        val actual = currentCertificateSet(apk)
        if (expected.isEmpty() || actual != expected) throw IOException("Update APK signing certificate does not match")
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun currentCertificateSet(info: PackageInfo): Set<String> {
        val signers = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signers.orEmpty().map { it.toCharsString() }.toSet()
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
