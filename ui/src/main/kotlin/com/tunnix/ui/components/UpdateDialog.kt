package com.tunnix.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tunnix.core.models.AppLanguage
import com.tunnix.core.models.AppUpdateInfo
import com.tunnix.core.models.UpdateState
import com.tunnix.ui.theme.EmeraldGreen
import com.tunnix.ui.theme.TunnixStyle
import java.util.Locale

@Composable
fun UpdateDialog(
    updateState: UpdateState,
    language: AppLanguage,
    onStartDownload: (AppUpdateInfo) -> Unit,
    onInstallApk: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isFa = language == AppLanguage.PERSIAN
    val showDialog = updateState is UpdateState.Available ||
        updateState is UpdateState.Downloading ||
        updateState is UpdateState.ReadyToInstall ||
        updateState is UpdateState.Error

    if (!showDialog) return

    val isForcedUpdate = updateState is UpdateState.Available && updateState.info.isForced
    val canDismiss = updateState !is UpdateState.Downloading && !isForcedUpdate

    Dialog(
        onDismissRequest = {
            if (canDismiss) {
                onDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = canDismiss,
            dismissOnClickOutside = canDismiss
        )
    ) {
        AnimatedVisibility(
            visible = true,
            enter = fadeIn(tween(320, easing = FastOutSlowInEasing)) + scaleIn(
                initialScale = 0.94f,
                animationSpec = tween(320, easing = FastOutSlowInEasing)
            ),
            exit = fadeOut(tween(200))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(TunnixStyle.glass.surface.copy(alpha = 0.96f))
                    .border(
                        width = 1.dp,
                        color = TunnixStyle.glass.glassBorder,
                        shape = RoundedCornerShape(24.dp)
                    )
                    .padding(20.dp)
            ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(EmeraldGreen.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = EmeraldGreen,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Text(
                        text = when (updateState) {
                            is UpdateState.Available -> if (isFa) "بروزرسانی جدید موجود است" else "New Update Available"
                            is UpdateState.Downloading -> if (isFa) "در حال دانلود نسخه جدید..." else "Downloading Update..."
                            is UpdateState.ReadyToInstall -> if (isFa) "آماده نصب" else "Ready to Install"
                            is UpdateState.Error -> if (isFa) "خطا در بروزرسانی" else "Update Error"
                            else -> ""
                        },
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )

                    val info = when (updateState) {
                        is UpdateState.Available -> updateState.info
                        is UpdateState.Downloading -> updateState.info
                        is UpdateState.ReadyToInstall -> updateState.info
                        is UpdateState.Error -> updateState.info
                        else -> null
                    }
                    if (info != null) {
                        val sizeText = if (info.apkSizeBytes > 0L) {
                            String.format(Locale.US, " · %.1f MB", info.apkSizeBytes / (1024f * 1024f))
                        } else ""
                        Text(
                            text = "v${info.versionName}$sizeText",
                            color = EmeraldGreen,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Body
            when (updateState) {
                is UpdateState.Available -> {
                    val notes = updateState.info.releaseNotes.ifBlank {
                        if (isFa) "بهبود عملکرد، رفع باگ‌ها و ارتقای امنیت برنامه." else "Performance improvements, bug fixes, and security enhancements."
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(TunnixStyle.glass.cardGlass)
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = notes,
                            color = TunnixStyle.glass.textSecondary,
                            fontSize = 13.sp,
                            lineHeight = 20.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        if (!isForcedUpdate) {
                            TextButton(onClick = onDismiss) {
                                Text(
                                    text = if (isFa) "یادآوری فردا" else "Remind Later",
                                    color = TunnixStyle.glass.textSecondary
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Button(
                            onClick = { onStartDownload(updateState.info) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldGreen,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = if (isFa) "دریافت و نصب از صفحه وب" else "Open Download Page",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                is UpdateState.Downloading -> {
                    val percent = (updateState.progress * 100).toInt().coerceIn(0, 100)
                    val downloadedMb = updateState.downloadedBytes / (1024f * 1024f)
                    val totalMb = updateState.totalBytes / (1024f * 1024f)

                    LinearProgressIndicator(
                        progress = { updateState.progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = EmeraldGreen,
                        trackColor = TunnixStyle.glass.cardGlass
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "$percent%",
                            color = EmeraldGreen,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (updateState.totalBytes > 0L) {
                            Text(
                                text = String.format(Locale.US, "%.1f / %.1f MB", downloadedMb, totalMb),
                                color = TunnixStyle.glass.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(
                                text = if (isFa) "لغو دانلود" else "Cancel",
                                color = TunnixStyle.glass.textSecondary
                            )
                        }
                    }
                }

                is UpdateState.ReadyToInstall -> {
                    Text(
                        text = if (isFa)
                            "فایل نصب نسخه جدید با موفقیت دانلود شد. برای تکمیل بروزرسانی روی دکمه نصب بزنید."
                        else
                            "The new version has been downloaded. Tap Install to complete the update.",
                        color = TunnixStyle.glass.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(
                                text = if (isFa) "بستن" else "Close",
                                color = TunnixStyle.glass.textSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { onInstallApk(updateState.apkFilePath) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldGreen,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = if (isFa) "نصب نسخه جدید" else "Install Now",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                is UpdateState.Error -> {
                    Text(
                        text = updateState.message,
                        color = Color(0xFFFF6B6B),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(
                                text = if (isFa) "بستن" else "Close",
                                color = TunnixStyle.glass.textSecondary
                            )
                        }
                        val retryInfo = updateState.info
                        if (retryInfo != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { onStartDownload(retryInfo) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = EmeraldGreen,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = if (isFa) "تلاش مجدد" else "Retry",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                else -> {}
            }
        }
        }
    }
}
