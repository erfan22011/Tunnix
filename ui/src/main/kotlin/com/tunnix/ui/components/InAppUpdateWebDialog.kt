package com.tunnix.ui.components

import android.annotation.SuppressLint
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
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tunnix.core.models.AppLanguage
import com.tunnix.ui.theme.EmeraldGreen
import com.tunnix.ui.theme.TunnixStyle

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppUpdateWebDialog(
    visible: Boolean,
    url: String,
    language: AppLanguage,
    isDark: Boolean,
    isUrlAllowed: (String) -> Boolean,
    onDownloadRequested: (downloadUrl: String, fileName: String) -> Unit,
    onDismiss: () -> Unit
) {
    if (!visible) return
    val isFa = language == AppLanguage.PERSIAN
    var isPageLoading by remember(url) { mutableStateOf(true) }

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
                .fillMaxHeight(0.82f)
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

            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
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
                                    val uri = Uri.parse(target)
                                    val host = uri.host?.lowercase().orEmpty()
                                    if (host == "erfan22011.github.io" && uri.path.orEmpty().startsWith("/Tunnix")) {
                                        return false
                                    }
                                    if (isUrlAllowed(target) && target.contains(".apk", ignoreCase = true)) {
                                        val fileName = URLUtil.guessFileName(
                                            target,
                                            null,
                                            "application/vnd.android.package-archive"
                                        )
                                        onDownloadRequested(target, fileName)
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
                                    onDownloadRequested(dlUrl, fileName)
                                }
                            })

                            loadUrl(url)
                        }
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
        }
    }
}
