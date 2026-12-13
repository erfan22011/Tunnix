package com.tunnix.ui.components

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tunnix.core.models.AppLanguage
import com.tunnix.ui.theme.EmeraldGreen
import com.tunnix.ui.theme.TunnixStyle
import kotlinx.coroutines.delay

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppUpdateWebDialog(
    visible: Boolean,
    url: String,
    language: AppLanguage,
    isDark: Boolean,
    isUrlAllowed: (String) -> Boolean,
    onDownloadRequested: (downloadUrl: String, fileName: String) -> Long,
    queryDownloadProgress: (downloadId: Long) -> List<Long>?,
    onInstallRequested: (downloadId: Long) -> Unit,
    onDismiss: () -> Unit
) {
    if (!visible) return
    val isFa = language == AppLanguage.PERSIAN
    var isPageLoading by remember(url) { mutableStateOf(true) }
    var activeDownloadId by remember(url) { mutableLongStateOf(-1L) }
    var isDownloadComplete by remember(url) { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(activeDownloadId) {
        if (activeDownloadId <= 0L) return@LaunchedEffect
        isDownloadComplete = false
        while (true) {
            val info = withContext(Dispatchers.IO) {
                queryDownloadProgress(activeDownloadId)
            }
            if (info != null && info.size >= 4) {
                val statusCode = info[0].toInt()
                val pct = info[1].toInt()
                val dl = info[2]
                val tot = info[3]
                val statusStr = when (statusCode) {
                    DownloadManager.STATUS_SUCCESSFUL -> "success"
                    DownloadManager.STATUS_FAILED -> "failed"
                    else -> "running"
                }
                webViewRef?.evaluateJavascript(
                    "window.onNativeDownloadProgress && window.onNativeDownloadProgress($pct, $dl, $tot, '$statusStr')",
                    null
                )
                if (statusCode == DownloadManager.STATUS_SUCCESSFUL) {
                    isDownloadComplete = true
                    break
                }
                if (statusCode == DownloadManager.STATUS_FAILED) {
                    activeDownloadId = -1L
                    break
                }
            }
            delay(300L)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.84f)
                .clip(RoundedCornerShape(24.dp))
                .background(TunnixStyle.glass.surface)
                .border(1.dp, TunnixStyle.glass.glassBorder, RoundedCornerShape(24.dp))
        ) {
            // Minimal in-app header (zero browser URL bar)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TunnixStyle.glass.cardGlass)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(EmeraldGreen.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = EmeraldGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isFa) "مرکز دریافت بروزرسانی" else "Update Center",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(TunnixStyle.glass.surface.copy(alpha = 0.6f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = if (isFa) "بستن" else "Close",
                        tint = TunnixStyle.glass.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewRef = this
                            setBackgroundColor(
                                if (isDark) AndroidColor.parseColor("#0B0E14")
                                else AndroidColor.parseColor("#F1F5F9")
                            )
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.cacheMode = WebSettings.LOAD_DEFAULT
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val target = request?.url?.toString().orEmpty()
                                    if (target.isBlank()) return true
                                    if (target.startsWith("tunnix-install://")) {
                                        onInstallRequested(activeDownloadId)
                                        return true
                                    }
                                    val uri = Uri.parse(target)
                                    val scheme = uri.scheme?.lowercase().orEmpty()
                                    val host = uri.host?.lowercase().orEmpty()
                                    val path = uri.path.orEmpty()
                                    val isSafeUpdatePage = scheme == "https" &&
                                        host == "erfan22011.github.io" &&
                                        !path.contains("..") &&
                                        (path == "/Tunnix" || path.startsWith("/Tunnix/"))
                                    if (isSafeUpdatePage) {
                                        return false
                                    }
                                    if (isUrlAllowed(target) && target.contains(".apk", ignoreCase = true)) {
                                        val fileName = URLUtil.guessFileName(
                                            target,
                                            null,
                                            "application/vnd.android.package-archive"
                                        )
                                        val id = onDownloadRequested(target, fileName)
                                        if (id > 0L) activeDownloadId = id
                                        return true
                                    }
                                    return true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isPageLoading = false
                                }
                            }

                            setDownloadListener(DownloadListener { dlUrl, _, contentDisposition, mimeType, _ ->
                                if (isUrlAllowed(dlUrl)) {
                                    val fileName = URLUtil.guessFileName(
                                        dlUrl,
                                        contentDisposition,
                                        mimeType ?: "application/vnd.android.package-archive"
                                    )
                                    val id = onDownloadRequested(dlUrl, fileName)
                                    if (id > 0L) activeDownloadId = id
                                }
                            })

                            loadUrl(url)
                        }
                    },
                    onRelease = { wv ->
                        wv.stopLoading()
                        wv.clearHistory()
                        wv.removeAllViews()
                        wv.setDownloadListener(null)
                        wv.destroy()
                        webViewRef = null
                    }
                )

                if (isPageLoading) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = EmeraldGreen,
                            modifier = Modifier.size(34.dp),
                            strokeWidth = 3.dp
                        )
                    }
                }
            }

            if (isDownloadComplete) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(TunnixStyle.glass.cardGlass)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Button(
                        onClick = { onInstallRequested(activeDownloadId) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldGreen,
                            contentColor = Color.Black
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.InstallMobile,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isFa) "نصب نسخه جدید (باز کردن دانلودها)" else "Install Update (Open Downloads)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }
}
