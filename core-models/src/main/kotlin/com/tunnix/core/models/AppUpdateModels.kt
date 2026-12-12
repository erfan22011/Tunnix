package com.tunnix.core.models

data class AppUpdateInfo(
    val versionName: String,
    val tagName: String,
    val releaseNotes: String,
    val downloadUrl: String,
    val apkSizeBytes: Long = 0L,
    val assetName: String = "",
    val isForced: Boolean = false
)

sealed class UpdateState {
    data object Idle : UpdateState()
    data object Checking : UpdateState()
    data class Available(val info: AppUpdateInfo) : UpdateState()
    data class Downloading(
        val info: AppUpdateInfo,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateState()
    data class ReadyToInstall(
        val info: AppUpdateInfo,
        val apkFilePath: String
    ) : UpdateState()
    data object UpToDate : UpdateState()
    data class Error(
        val message: String,
        val info: AppUpdateInfo? = null
    ) : UpdateState()
}
