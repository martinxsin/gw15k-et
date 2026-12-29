package cz.gw15ket.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val releaseNotes: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val htmlUrl: String,
)

sealed interface UpdateCheckResult {
    data class UpToDate(val currentVersion: String, val latestVersion: String) : UpdateCheckResult
    data class UpdateAvailable(val currentVersion: String, val release: ReleaseInfo) : UpdateCheckResult
    data object NoReleasesYet : UpdateCheckResult
}

enum class InstallLaunchResult {
    LAUNCHED,
    NEEDS_PERMISSION,
}

/**
 * Checks GitHub Releases for newer signed APKs, downloads them with progress reporting,
 * validates the downloaded archive, and launches the Android system package installer.
 */
object AppUpdater {
    const val GITHUB_REPO = "martinxsin/gw15k-et"
    private const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
    private const val MAX_REDIRECTS = 5

    /**
     * Compares semantic version strings (e.g. "v1.2.0" vs "1.1.0" or "1.10.0" vs "1.2.0").
     * Returns true strictly when [candidate] is newer than [current].
     */
    fun isNewerVersion(candidate: String, current: String): Boolean {
        val candParts = parseVersionParts(candidate)
        val currParts = parseVersionParts(current)
        if (candParts.isEmpty() || currParts.isEmpty()) return false
        val maxLen = maxOf(candParts.size, currParts.size)
        for (i in 0 until maxLen) {
            val c = candParts.getOrElse(i) { 0 }
            val cur = currParts.getOrElse(i) { 0 }
            if (c != cur) return c > cur
        }
        return false
    }

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    internal fun parseVersionParts(version: String): List<Int> {
        val cleaned = normalizeVersion(version).substringBefore('-').substringBefore('+')
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').mapNotNull { it.toIntOrNull() }
    }

    suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        val conn = (URL(LATEST_RELEASE_API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "GW15K-ET-Android/$currentVersion")
        }
        try {
            val code = conn.responseCode
            if (code == 404) {
                return@withContext UpdateCheckResult.NoReleasesYet
            }
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw IllegalStateException("GitHub API vrátilo HTTP $code.")
            }

            val release = parseReleaseJson(body)
                ?: return@withContext UpdateCheckResult.NoReleasesYet

            if (isNewerVersion(release.versionName, currentVersion)) {
                UpdateCheckResult.UpdateAvailable(currentVersion = currentVersion, release = release)
            } else {
                UpdateCheckResult.UpToDate(currentVersion = currentVersion, latestVersion = release.versionName)
            }
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseReleaseJson(jsonBody: String): ReleaseInfo? {
        val root = JSONObject(jsonBody)
        val tagName = root.optString("tag_name", "").trim()
        if (tagName.isBlank()) return null

        val versionName = normalizeVersion(tagName)
        val releaseName = root.optString("name", "").trim().ifBlank { "GW15K-ET $tagName" }
        val body = root.optString("body", "").trim()
        val htmlUrl = root.optString("html_url", "https://github.com/$GITHUB_REPO/releases")

        val assets = root.optJSONArray("assets") ?: return null
        var fallbackApk: Triple<String, String, Long>? = null
        var versionedApk: Triple<String, String, Long>? = null

        for (i in 0 until assets.length()) {
            val obj = assets.optJSONObject(i) ?: continue
            val name = obj.optString("name", "")
            val url = obj.optString("browser_download_url", "")
            val size = obj.optLong("size", 0L)
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                val entry = Triple(name, url, size)
                if (name.contains(versionName, ignoreCase = true)) {
                    versionedApk = entry
                } else if (fallbackApk == null) {
                    fallbackApk = entry
                }
            }
        }

        val chosen = versionedApk ?: fallbackApk ?: return null
        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            releaseName = releaseName,
            releaseNotes = body,
            apkName = chosen.first,
            apkDownloadUrl = chosen.second,
            apkSizeBytes = chosen.third,
            htmlUrl = htmlUrl,
        )
    }

    suspend fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean old cached APKs before downloading
        updatesDir.listFiles()?.forEach { file ->
            if (file.extension.equals("apk", ignoreCase = true)) {
                file.delete()
            }
        }

        val safeName = release.apkName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "gw15k-et-${release.tagName}.apk" }
        val targetFile = File(updatesDir, safeName)

        val conn = openFollowingRedirects(release.apkDownloadUrl, release.versionName)
        try {
            val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var downloaded = 0L
            var lastReported = 0L

            conn.inputStream.use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastReported >= 32 * 1024 || downloaded == contentLength) {
                            lastReported = downloaded
                            onProgress(downloaded, contentLength)
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded < 100_000L || !isValidApkHeader(targetFile)) {
                targetFile.delete()
                throw IllegalStateException("Stažený soubor není platný balíček APK.")
            }
            onProgress(downloaded, if (contentLength > 0L) contentLength else downloaded)
            targetFile
        } finally {
            conn.disconnect()
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): InstallLaunchResult {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return InstallLaunchResult.NEEDS_PERMISSION
        }

        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
        return InstallLaunchResult.LAUNCHED
    }

    private fun openFollowingRedirects(initialUrl: String, versionName: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", "GW15K-ET-Android/$versionName")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val nextLocation = conn.getHeaderField("Location")
                conn.disconnect()
                if (nextLocation.isNullOrBlank()) {
                    throw IllegalStateException("Chybějící přesměrování při stahování APK.")
                }
                currentUrl = URL(URL(currentUrl), nextLocation).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                throw IllegalStateException("Stažení APK selhalo (HTTP $code).")
            }
        }
        throw IllegalStateException("Příliš mnoho přesměrování při stahování APK.")
    }

    private fun isValidApkHeader(file: File): Boolean {
        if (!file.exists() || file.length() < 4) return false
        val header = ByteArray(2)
        file.inputStream().use { it.read(header) }
        return header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() // 'P', 'K'
    }
}
