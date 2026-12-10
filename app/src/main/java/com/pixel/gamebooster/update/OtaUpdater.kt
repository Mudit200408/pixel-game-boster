package com.pixel.gamebooster.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.annotation.Keep
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Handles checking GitHub Releases for newer signed APK builds, downloading them
 * into app cache, and launching the Android package installer via FileProvider.
 */
object OtaUpdater {
    const val DEFAULT_RELEASE_API_URL =
        "https://api.github.com/repos/Mudit200408/pixel-game-boster/releases/latest"

    private const val UPDATES_DIR = "ota_updates"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private val gson = Gson()

    @Keep
    data class GitHubAssetDto(
        @SerializedName("name")
        val name: String = "",
        @SerializedName("browser_download_url")
        val browserDownloadUrl: String = "",
        @SerializedName("size")
        val size: Long = 0L,
        @SerializedName("content_type")
        val contentType: String = "",
    )

    @Keep
    data class GitHubReleaseDto(
        @SerializedName("tag_name")
        val tagName: String = "",
        @SerializedName("name")
        val name: String = "",
        @SerializedName("body")
        val body: String = "",
        @SerializedName("prerelease")
        val prerelease: Boolean = false,
        @SerializedName("draft")
        val draft: Boolean = false,
        @SerializedName("assets")
        val assets: List<GitHubAssetDto> = emptyList(),
    )

    data class OtaReleaseInfo(
        val versionName: String,
        val tagName: String,
        val releaseNotes: String,
        val apkUrl: String,
        val apkName: String,
        val apkSizeBytes: Long,
    )

    sealed class UpdateCheckResult {
        data class UpdateAvailable(val release: OtaReleaseInfo) : UpdateCheckResult()
        data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    }

    fun getCurrentVersionName(context: Context): String {
        return runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "1.0.0" }
    }

    suspend fun checkForUpdate(
        context: Context,
        releaseApiUrl: String = DEFAULT_RELEASE_API_URL,
        includePrereleases: Boolean = false,
    ): Result<UpdateCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            val currentVersion = getCurrentVersionName(context)
            val json = fetchString(releaseApiUrl)
            val release = parseReleaseJson(json, includePrereleases)
                ?: return@runCatching UpdateCheckResult.UpToDate(currentVersion)

            if (isNewerVersion(release.versionName, currentVersion)) {
                UpdateCheckResult.UpdateAvailable(release)
            } else {
                UpdateCheckResult.UpToDate(currentVersion)
            }
        }
    }

    fun parseReleaseJson(
        json: String,
        includePrereleases: Boolean = false,
    ): OtaReleaseInfo? {
        val dto = runCatching {
            gson.fromJson(json, GitHubReleaseDto::class.java)
        }.getOrNull() ?: return null

        if (dto.draft) return null
        if (dto.prerelease && !includePrereleases) return null

        val normalizedVersion = normalizeVersion(dto.tagName)
        if (normalizedVersion.isBlank()) return null

        val apkAsset = dto.assets.firstOrNull { asset ->
            asset.name.endsWith(".apk", ignoreCase = true) &&
                asset.browserDownloadUrl.isNotBlank()
        } ?: return null

        return OtaReleaseInfo(
            versionName = normalizedVersion,
            tagName = dto.tagName,
            releaseNotes = dto.body.trim(),
            apkUrl = apkAsset.browserDownloadUrl,
            apkName = apkAsset.name,
            apkSizeBytes = apkAsset.size,
        )
    }

    fun isNewerVersion(remoteVersion: String, currentVersion: String): Boolean {
        val remote = parseSemver(remoteVersion) ?: return false
        val current = parseSemver(currentVersion) ?: return false

        for (i in 0 until 3) {
            if (remote.core[i] != current.core[i]) {
                return remote.core[i] > current.core[i]
            }
        }

        val rPre = remote.prerelease
        val cPre = current.prerelease
        // Stable release (no prerelease tag) is newer than any prerelease of the same core version
        if (rPre == null && cPre != null) return true
        if (rPre != null && cPre == null) return false
        if (rPre == null || cPre == null) return false

        val rParts = rPre.split('.')
        val cParts = cPre.split('.')
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val rPart = rParts.getOrNull(i) ?: return false
            val cPart = cParts.getOrNull(i) ?: return true
            val rInt = rPart.toIntOrNull()
            val cInt = cPart.toIntOrNull()
            if (rInt != null && cInt != null) {
                if (rInt != cInt) return rInt > cInt
            } else {
                val cmp = rPart.compareTo(cPart, ignoreCase = true)
                if (cmp != 0) return cmp > 0
            }
        }
        return false
    }

    suspend fun downloadApk(
        context: Context,
        release: OtaReleaseInfo,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }
            updatesDir.listFiles()?.forEach { it.delete() }

            val safeFileName = release.apkName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val tempFile = File(updatesDir, "$safeFileName.part")
            val finalFile = File(updatesDir, safeFileName)

            val connection = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/octet-stream")
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    error("HTTP $code downloading APK")
                }
                val totalBytes = connection.contentLengthLong.takeIf { it > 0 } ?: release.apkSizeBytes
                var downloadedBytes = 0L
                connection.inputStream.use { input ->
                    tempFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0) {
                                onProgress((downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                        output.flush()
                    }
                }
                if (finalFile.exists()) finalFile.delete()
                check(tempFile.renameTo(finalFile)) { "Failed to finalize downloaded APK" }
                onProgress(1f)
                finalFile
            } finally {
                connection.disconnect()
            }
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun createInstallPermissionIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    private fun fetchString(urlString: String): String {
        val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        return try {
            val code = connection.responseCode
            if (code !in 200..299) {
                error("HTTP $code checking for updates")
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private data class ParsedSemver(
        val core: List<Int>,
        val prerelease: String?,
    )

    private fun normalizeVersion(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    private fun parseSemver(raw: String): ParsedSemver? {
        val cleaned = normalizeVersion(raw)
        if (cleaned.isBlank()) return null
        val parts = cleaned.split('-', limit = 2)
        val coreNums = parts[0].split('.').mapNotNull { it.toIntOrNull() }
        if (coreNums.isEmpty()) return null
        val padded = listOf(
            coreNums.getOrElse(0) { 0 },
            coreNums.getOrElse(1) { 0 },
            coreNums.getOrElse(2) { 0 },
        )
        val pre = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        return ParsedSemver(core = padded, prerelease = pre)
    }
}
