package com.tunnix.app.updater

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import com.google.gson.JsonParser
import com.tunnix.core.models.AppUpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

object AppUpdater {

    const val PWA_UPDATE_URL = "https://erfan22011.github.io/Tunnix/"

    private const val GITHUB_LATEST_RELEASE_URL =
        "https://api.github.com/repos/erfan22011/Tunnix/releases/latest"

    private val ALLOWED_DOWNLOAD_HOSTS = setOf(
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun getCurrentVersionName(context: Context): String {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                ).versionName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }
        } catch (_: Throwable) {
            null
        } ?: "1.1.8"
    }

    /**
     * Checks GitHub Releases API for a newer version of Tunnix.
     * Returns Result.success(AppUpdateInfo) if a newer version is available,
     * Result.success(null) if already up-to-date, or Result.failure on error.
     */
    suspend fun checkLatestRelease(context: Context): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(GITHUB_LATEST_RELEASE_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Tunnix-Android-Updater")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${response.code}")
                    )
                }

                val bodyStr = response.body?.string()
                    ?: return@withContext Result.failure(IllegalStateException("Empty response"))

                val json = JsonParser.parseString(bodyStr).asJsonObject
                val isDraft = json.get("draft")?.asBoolean ?: false
                val isPrerelease = json.get("prerelease")?.asBoolean ?: false
                if (isDraft || isPrerelease) {
                    return@withContext Result.success(null)
                }

                val tagName = json.get("tag_name")?.asString?.trim() ?: ""
                val remoteVersion = tagName.removePrefix("v").removePrefix("V").trim()
                val currentVersion = getCurrentVersionName(context)

                if (!isNewerVersion(remoteVersion, currentVersion)) {
                    return@withContext Result.success(null)
                }

                val releaseNotes = json.get("body")?.asString?.trim() ?: ""
                val assets = json.getAsJsonArray("assets")
                val selectedAsset = if (assets != null && assets.size() > 0) {
                    selectUniversalApkAsset(assets)
                } else {
                    null
                }

                val assetName = selectedAsset?.get("name")?.asString ?: "Tunnix-universal.apk"
                val sizeBytes = selectedAsset?.get("size")?.asLong ?: 0L

                Result.success(
                    AppUpdateInfo(
                        versionName = remoteVersion,
                        tagName = tagName,
                        releaseNotes = releaseNotes,
                        downloadUrl = PWA_UPDATE_URL,
                        apkSizeBytes = sizeBytes,
                        assetName = assetName
                    )
                )
            }
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private fun selectUniversalApkAsset(assets: com.google.gson.JsonArray): com.google.gson.JsonObject? {
        val apkAssets = assets.mapNotNull { el ->
            val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val name = obj.get("name")?.asString ?: ""
            if (name.endsWith(".apk", ignoreCase = true)) obj else null
        }
        if (apkAssets.isEmpty()) return null

        return apkAssets.firstOrNull {
            (it.get("name")?.asString ?: "").contains("universal", ignoreCase = true)
        } ?: apkAssets.firstOrNull {
            val lower = (it.get("name")?.asString ?: "").lowercase()
            !lower.contains("arm64") && !lower.contains("armeabi") && !lower.contains("x86")
        } ?: apkAssets.first()
    }

    fun getUpdateWebUrl(context: Context, isFa: Boolean, isDark: Boolean): String {
        val currentVer = getCurrentVersionName(context)
        val lang = if (isFa) "fa" else "en"
        val theme = if (isDark) "dark" else "light"
        return "${PWA_UPDATE_URL}?v=${Uri.encode(currentVer)}&embed=1&lang=$lang&theme=$theme"
    }

    data class DownloadProgressInfo(
        val status: Int,
        val percent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    )

    fun enqueueSystemDownload(context: Context, url: String, fileName: String): Long {
        if (!isAllowedDownloadUrl(url)) return -1L
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "Tunnix-update.apk" }
        return try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: return -1L
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(safeName)
                setMimeType("application/vnd.android.package-archive")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
                try {
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
                } catch (_: Throwable) {
                    // Fallback to default DownloadManager destination
                }
            }
            dm.enqueue(req)
        } catch (_: Throwable) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(intent)
            } catch (_: Throwable) {}
            -1L
        }
    }

    fun queryDownloadProgress(context: Context, downloadId: Long): DownloadProgressInfo? {
        if (downloadId <= 0L) return null
        return try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return null
            val query = DownloadManager.Query().setFilterById(downloadId)
            dm.query(query)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val dlIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val totIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val status = if (statusIdx >= 0) cursor.getInt(statusIdx) else DownloadManager.STATUS_RUNNING
                val downloaded = if (dlIdx >= 0) cursor.getLong(dlIdx).coerceAtLeast(0L) else 0L
                val total = if (totIdx >= 0) cursor.getLong(totIdx).coerceAtLeast(0L) else 0L
                val pct = when {
                    status == DownloadManager.STATUS_SUCCESSFUL -> 100
                    total > 0L -> ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                    else -> 0
                }
                DownloadProgressInfo(status, pct, downloaded, total)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun openDownloadedApkOrDownloads(context: Context, downloadId: Long): Boolean {
        return try {
            val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Opens the standalone GitHub Pages updater inside a Custom Tab (fallback).
     */
    fun openUpdatePwa(context: Context, url: String = PWA_UPDATE_URL): Boolean {
        val baseUrl = if (isAllowedDownloadUrl(url)) url else PWA_UPDATE_URL
        val currentVer = getCurrentVersionName(context)
        val sep = if (baseUrl.contains("?")) "&" else "?"
        val targetUrl = if (baseUrl.contains("v=")) baseUrl else "${baseUrl}${sep}v=${Uri.encode(currentVer)}"
        return try {
            val customTabIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                val extras = Bundle().apply {
                    putBinder("android.support.customtabs.extra.SESSION", null)
                    putInt("android.support.customtabs.extra.TOOLBAR_COLOR", Color.parseColor("#0B0E14"))
                    putBoolean("android.support.customtabs.extra.ENABLE_URLBAR_HIDING", true)
                }
                putExtras(extras)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(customTabIntent)
            true
        } catch (_: Throwable) {
            try {
                val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(fallbackIntent)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun isAllowedDownloadUrl(url: String): Boolean {
        return try {
            val uri = URI(url)
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase() ?: return false
            if (host == "github.com") {
                val rawPath = uri.rawPath ?: return false
                if (rawPath.contains("..") || rawPath.contains("%2e", ignoreCase = true)) return false
                val normPath = uri.normalize().rawPath ?: return false
                return normPath.startsWith("/erfan22011/Tunnix/releases/")
            }
            if (host == "erfan22011.github.io") {
                val rawPath = uri.rawPath ?: return false
                if (rawPath.contains("..") || rawPath.contains("%2e", ignoreCase = true)) return false
                val normPath = uri.normalize().rawPath ?: return false
                return normPath == "/Tunnix" || normPath.startsWith("/Tunnix/")
            }
            isAllowedHost(host)
        } catch (_: Throwable) {
            false
        }
    }

    private fun isAllowedHost(host: String): Boolean {
        return ALLOWED_DOWNLOAD_HOSTS.any { allowed ->
            host == allowed || host.endsWith(".$allowed")
        }
    }

    fun isNewerVersion(remote: String, current: String): Boolean {
        val rClean = remote.trim().removePrefix("v").removePrefix("V")
        val cClean = current.trim().removePrefix("v").removePrefix("V")
        val rMain = rClean.substringBefore("-")
        val cMain = cClean.substringBefore("-")
        val rPre = rClean.substringAfter("-", "")
        val cPre = cClean.substringAfter("-", "")
        val rParts = rMain.split(".", "_").mapNotNull { it.toIntOrNull() }
        val cParts = cMain.split(".", "_").mapNotNull { it.toIntOrNull() }
        if (rParts.isEmpty() || cParts.isEmpty()) return false
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        if (cPre.isNotEmpty() && rPre.isEmpty()) return true
        return false
    }
}
