package com.tunnix.app.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.gson.JsonParser
import com.tunnix.core.models.AppUpdateInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object AppUpdater {

    private const val GITHUB_LATEST_RELEASE_URL =
        "https://api.github.com/repos/erfan22011/Tunnix/releases/latest"

    private val ALLOWED_DOWNLOAD_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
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
        } ?: "1.1.6"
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
                if (assets == null || assets.size() == 0) {
                    return@withContext Result.success(null)
                }

                val selectedAsset = selectBestApkAsset(assets)
                    ?: return@withContext Result.success(null)

                val downloadUrl = selectedAsset.get("browser_download_url")?.asString?.trim() ?: ""
                if (!isAllowedDownloadUrl(downloadUrl)) {
                    return@withContext Result.failure(SecurityException("Untrusted download URL"))
                }

                val assetName = selectedAsset.get("name")?.asString ?: "Tunnix-update.apk"
                val sizeBytes = selectedAsset.get("size")?.asLong ?: 0L

                Result.success(
                    AppUpdateInfo(
                        versionName = remoteVersion,
                        tagName = tagName,
                        releaseNotes = releaseNotes,
                        downloadUrl = downloadUrl,
                        apkSizeBytes = sizeBytes,
                        assetName = assetName
                    )
                )
            }
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private fun selectBestApkAsset(assets: com.google.gson.JsonArray): com.google.gson.JsonObject? {
        val apkAssets = assets.mapNotNull { el ->
            val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val name = obj.get("name")?.asString ?: ""
            if (name.endsWith(".apk", ignoreCase = true)) obj else null
        }
        if (apkAssets.isEmpty()) return null

        val abis = Build.SUPPORTED_ABIS.toList()
        if (abis.any { it.contains("arm64-v8a", ignoreCase = true) }) {
            apkAssets.firstOrNull {
                (it.get("name")?.asString ?: "").contains("arm64-v8a", ignoreCase = true)
            }?.let { return it }
        }
        if (abis.any { it.contains("armeabi-v7a", ignoreCase = true) }) {
            apkAssets.firstOrNull {
                (it.get("name")?.asString ?: "").contains("armeabi-v7a", ignoreCase = true)
            }?.let { return it }
        }

        return apkAssets.firstOrNull {
            (it.get("name")?.asString ?: "").contains("universal", ignoreCase = true)
        } ?: apkAssets.first()
    }

    /**
     * Downloads the APK into app cache/updates/ with real-time progress callbacks.
     */
    suspend fun downloadApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (progress: Float, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var tempFileRef: File? = null
        try {
            if (!isAllowedDownloadUrl(info.downloadUrl)) {
                return@withContext Result.failure(SecurityException("Untrusted download URL"))
            }

            val updatesDir = File(context.cacheDir, "updates").apply {
                if (!exists()) mkdirs()
            }
            // Clean up older downloaded APKs to save storage
            updatesDir.listFiles()?.forEach { oldFile ->
                try { oldFile.delete() } catch (_: Throwable) {}
            }

            val safeVersion = info.versionName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val tempFile = File(updatesDir, "tunnix_${safeVersion}.apk.tmp")
            tempFileRef = tempFile
            val finalFile = File(updatesDir, "tunnix_${safeVersion}.apk")

            val request = Request.Builder()
                .url(info.downloadUrl)
                .header("User-Agent", "Tunnix-Android-Updater")
                .get()
                .build()

            val call = httpClient.newCall(request)
            val completionHandle = coroutineContext.job.invokeOnCompletion { cause ->
                if (cause != null) {
                    call.cancel()
                }
            }

            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            IllegalStateException("Download failed: HTTP ${response.code}")
                        )
                    }

                    // Verify final redirect host is also HTTPS and trusted
                    val finalHost = response.request.url.host.lowercase()
                    if (!response.request.url.isHttps || !isAllowedHost(finalHost)) {
                        return@withContext Result.failure(
                            SecurityException("Redirected to untrusted host: $finalHost")
                        )
                    }

                    val body = response.body
                        ?: return@withContext Result.failure(IllegalStateException("Empty download body"))

                    val totalBytes = if (body.contentLength() > 0) body.contentLength() else info.apkSizeBytes
                    var downloadedBytes = 0L
                    var lastReportTime = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                coroutineContext.ensureActive()
                                output.write(buffer, 0, read)
                                downloadedBytes += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportTime >= 100L) {
                                    lastReportTime = now
                                    val progress = if (totalBytes > 0) {
                                        (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        0f
                                    }
                                    onProgress(progress, downloadedBytes, totalBytes)
                                }
                            }
                            output.flush()
                        }
                    }

                    coroutineContext.ensureActive()
                    onProgress(1f, downloadedBytes, if (totalBytes > 0) totalBytes else downloadedBytes)

                    if (info.apkSizeBytes > 0 && downloadedBytes != info.apkSizeBytes) {
                        return@withContext Result.failure(
                            IllegalStateException("Incomplete APK download ($downloadedBytes / ${info.apkSizeBytes} bytes)")
                        )
                    }

                    if (finalFile.exists()) finalFile.delete()
                    if (!tempFile.renameTo(finalFile)) {
                        tempFile.copyTo(finalFile, overwrite = true)
                    }

                    Result.success(finalFile)
                }
            } finally {
                completionHandle.dispose()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            try {
                if (tempFileRef?.exists() == true) {
                    tempFileRef.delete()
                }
            } catch (_: Throwable) {}
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createInstallPermissionIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        return try {
            if (!apkFile.exists() || apkFile.length() == 0L) return false
            if (!verifyDownloadedApk(context, apkFile)) {
                apkFile.delete()
                return false
            }
            val authority = "${context.packageName}.fileprovider"
            val apkUri = FileProvider.getUriForFile(context, authority, apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    @Suppress("DEPRECATION")
    fun verifyDownloadedApk(context: Context, apkFile: File): Boolean {
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }

            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false
            if (archiveInfo.packageName != context.packageName) return false

            val currentInfo = pm.getPackageInfo(context.packageName, flags) ?: return false
            val archiveVersion = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archiveInfo.longVersionCode
            } else {
                archiveInfo.versionCode.toLong()
            }
            val currentVersion = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                currentInfo.longVersionCode
            } else {
                currentInfo.versionCode.toLong()
            }
            if (archiveVersion <= currentVersion) return false

            val archiveCerts = extractCertHashes(archiveInfo)
            val currentCerts = extractCertHashes(currentInfo)
            archiveCerts.isNotEmpty() && archiveCerts == currentCerts
        } catch (_: Throwable) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun extractCertHashes(pkgInfo: android.content.pm.PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.signingInfo?.apkContentsSigners
        } else {
            pkgInfo.signatures
        } ?: return emptySet()

        val digest = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            digest.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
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
        val rParts = remote.split(".", "-", "_").mapNotNull { it.toIntOrNull() }
        val cParts = current.split(".", "-", "_").mapNotNull { it.toIntOrNull() }
        if (rParts.isEmpty() || cParts.isEmpty()) return false
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }
}
