package com.tunnix.app

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.core.view.WindowCompat
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tunnix.app.updater.AppUpdater
import com.tunnix.core.models.ThemeMode
import com.tunnix.core.models.UpdateState
import java.io.File
import com.tunnix.settings.AppSettingsDataStore
import com.tunnix.ui.navigation.TunnixNavigation
import com.tunnix.ui.theme.TunnixStyle
import com.tunnix.ui.theme.TunnixTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onStart() {
        super.onStart()
        viewModel.setAppForeground(true)
    }

    override fun onStop() {
        viewModel.setAppForeground(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // Set native window system bars and canvas dynamically before setContent
        // to prevent any color mismatch during cold and warm startup
        try {
            val cachedTheme = AppSettingsDataStore.getCachedThemeMode(this)
            val isDark = when (cachedTheme) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> {
                    val uiMode = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
                    uiMode == android.content.res.Configuration.UI_MODE_NIGHT_YES
                }
            }
            val bgArgb = if (isDark) 0xFF0A0E17.toInt() else 0xFFF4F6F9.toInt()
            window.decorView.setBackgroundColor(bgArgb)
            window.statusBarColor = bgArgb
            window.navigationBarColor = bgArgb
        } catch (_: Throwable) {}

        setContent {
            val uiState by viewModel.uiState.collectAsState()

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { /* granted or denied */ }

            androidx.compose.runtime.LaunchedEffect(Unit) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    if (androidx.core.content.ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            android.Manifest.permission.POST_NOTIFICATIONS
                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            val vpnPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    viewModel.toggleConnection(this)
                }
            }

            var showUpdateWebDialog by rememberSaveable { mutableStateOf(false) }

            TunnixTheme(
                themeMode = uiState.themeMode,
                language = uiState.language
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .systemBarsPadding(),
                    color = TunnixStyle.glass.background
                ) {
                    if (uiState.isInitialized) {
                        if (uiState.isAccessRevoked) {
                            val isFa = uiState.language == com.tunnix.core.models.AppLanguage.PERSIAN
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(24.dp),
                                    border = BorderStroke(1.5.dp, Color(0xFFE11D48).copy(alpha = 0.5f)),
                                    colors = CardDefaults.cardColors(
                                        containerColor = TunnixStyle.glass.cardGlass
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Block,
                                            contentDescription = null,
                                            tint = Color(0xFFE11D48),
                                            modifier = Modifier.size(56.dp)
                                        )
                                        Spacer(modifier = Modifier.height(16.dp))
                                        Text(
                                            text = if (isFa) "دسترسی شما به برنامه لغو شد" else "App Access Revoked",
                                            color = TunnixStyle.glass.textPrimary,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Text(
                                            text = uiState.revocationMessage?.takeIf { it.isNotBlank() }
                                                ?: if (isFa) {
                                                    "دسترسی این دستگاه توسط مدیر غیرفعال شده است. تا زمانی که دسترسی شما دوباره از پنل فعال یا توکن جدید صادر نشود، امکان استفاده از برنامه وجود ندارد."
                                                } else {
                                                    "Access for this device has been revoked by the administrator. You cannot use the app until access is restored."
                                                },
                                            color = TunnixStyle.glass.textSecondary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            textAlign = TextAlign.Center
                                        )
                                        Spacer(modifier = Modifier.height(24.dp))
                                        Button(
                                            onClick = { viewModel.recheckPanelAccess() },
                                            enabled = !uiState.isCheckingAccess,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = Color(0xFF00E676),
                                                contentColor = Color.Black
                                            ),
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                        ) {
                                            if (uiState.isCheckingAccess) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(20.dp),
                                                    strokeWidth = 2.dp,
                                                    color = Color.Black
                                                )
                                            } else {
                                                Text(
                                                    text = if (isFa) "بررسی مجدد دسترسی" else "Check Access Again",
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Box(modifier = Modifier.fillMaxSize()) {
                            TunnixNavigation(
                                language = uiState.language,
                                onLanguageChange = { viewModel.changeLanguage(it) },
                                themeMode = uiState.themeMode,
                                onThemeChange = { viewModel.changeTheme(it) },
                                vpnState = uiState.vpnState,
                                ipv6Protected = uiState.ipv6Protected,
                                trafficStats = uiState.trafficStats,
                                servers = uiState.servers,
                                selectedServer = uiState.selectedServer,
                                onSelectServer = { viewModel.selectServer(it) },
                                onToggleConnection = {
                                    val vpnIntent = viewModel.checkVpnPermission(this@MainActivity)
                                    if (vpnIntent != null) {
                                        vpnPermissionLauncher.launch(vpnIntent)
                                    } else {
                                        viewModel.toggleConnection(this@MainActivity)
                                    }
                                },
                                onSubmitSubscription = { urlOrToken ->
                                    viewModel.loadSubscription(urlOrToken)
                                },
                                isLoading = uiState.isLoading,
                                errorMessage = uiState.errorMessage,
                                downloadSettings = uiState.downloadSettings,
                                onSaveDownloadSettings = { viewModel.saveDownloadSettings(it) },
                                onChangeSubscription = { viewModel.clearSubscription() },
                                hasSubscription = uiState.hasSubscription,
                                perAppBypassEnabled = uiState.perAppBypassEnabled,
                                bypassedPackages = uiState.bypassedPackages,
                                onTogglePerAppBypass = { viewModel.setPerAppBypassEnabled(it) },
                                onToggleBypassedPackage = { viewModel.toggleBypassedPackage(it) },
                                onSelectAllBypassedPackages = { viewModel.selectAllBypassedPackages(it) },
                                onClearAllBypassedPackages = { viewModel.clearBypassedPackages() },
                                killSwitchEnabled = uiState.killSwitchEnabled,
                                onToggleKillSwitch = { viewModel.setKillSwitchEnabled(it) },
                                updateState = uiState.updateState,
                                onCheckForUpdates = { viewModel.checkForUpdates(silent = false) },
                                onStartUpdateDownload = { info ->
                                    showUpdateWebDialog = true
                                    if (!info.isForced) {
                                        viewModel.dismissUpdateDialog()
                                    }
                                },
                                onInstallUpdateApk = {},
                                onDismissUpdate = { viewModel.dismissUpdateDialog() },
                                onOpenUpdatePwa = { showUpdateWebDialog = true }
                            )

                            val isFaUpdate = uiState.language == com.tunnix.core.models.AppLanguage.PERSIAN
                            val isDarkUpdate = when (uiState.themeMode) {
                                com.tunnix.core.models.ThemeMode.DARK -> true
                                com.tunnix.core.models.ThemeMode.LIGHT -> false
                                com.tunnix.core.models.ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
                            }
                            com.tunnix.ui.components.InAppUpdateWebDialog(
                                visible = showUpdateWebDialog,
                                url = AppUpdater.getUpdateWebUrl(this@MainActivity, isFaUpdate, isDarkUpdate),
                                language = uiState.language,
                                isDark = isDarkUpdate,
                                isUrlAllowed = { AppUpdater.isAllowedDownloadUrl(it) },
                                onDownloadRequested = { dlUrl, fileName ->
                                    AppUpdater.enqueueSystemDownload(this@MainActivity, dlUrl, fileName)
                                },
                                queryDownloadProgress = { dlId ->
                                    AppUpdater.queryDownloadProgress(this@MainActivity, dlId)?.let {
                                        listOf(it.status.toLong(), it.percent.toLong(), it.downloadedBytes, it.totalBytes)
                                    }
                                },
                                onInstallRequested = { dlId ->
                                    AppUpdater.openDownloadedApkOrDownloads(this@MainActivity, dlId)
                                },
                                onDismiss = { showUpdateWebDialog = false }
                            )

                            val topAnnouncement = uiState.announcements.firstOrNull()
                            if (topAnnouncement != null) {
                                val isFa = uiState.language == com.tunnix.core.models.AppLanguage.PERSIAN
                                val durationMs = if (topAnnouncement.type == "critical") 8000 else 6000
                                val progress = remember(topAnnouncement.id) { Animatable(1f) }

                                LaunchedEffect(topAnnouncement.id) {
                                    progress.animateTo(
                                        targetValue = 0f,
                                        animationSpec = tween(durationMillis = durationMs, easing = LinearEasing)
                                    )
                                    viewModel.dismissAnnouncement(topAnnouncement.id)
                                }

                                val (accentColor, badgeLabel, iconVector) = when (topAnnouncement.type) {
                                    "critical" -> Triple(
                                        Color(0xFFE11D48),
                                        if (isFa) "بحرانی" else "Critical",
                                        Icons.Rounded.ErrorOutline
                                    )
                                    "warning" -> Triple(
                                        Color(0xFFD97706),
                                        if (isFa) "هشدار" else "Warning",
                                        Icons.Rounded.WarningAmber
                                    )
                                    else -> Triple(
                                        Color(0xFF0284C7),
                                        if (isFa) "اطلاعیه" else "Information",
                                        Icons.Rounded.Info
                                    )
                                }

                                Dialog(
                                    onDismissRequest = { viewModel.dismissAnnouncement(topAnnouncement.id) },
                                    properties = DialogProperties(usePlatformDefaultWidth = false)
                                ) {
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 24.dp),
                                        shape = RoundedCornerShape(24.dp),
                                        border = BorderStroke(1.5.dp, accentColor.copy(alpha = 0.55f)),
                                        colors = CardDefaults.cardColors(
                                            containerColor = TunnixStyle.glass.cardGlass
                                        ),
                                        elevation = CardDefaults.cardElevation(defaultElevation = 16.dp)
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.padding(20.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Icon(
                                                            imageVector = iconVector,
                                                            contentDescription = badgeLabel,
                                                            tint = accentColor,
                                                            modifier = Modifier.size(22.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Surface(
                                                            color = accentColor.copy(alpha = 0.14f),
                                                            shape = RoundedCornerShape(10.dp)
                                                        ) {
                                                            Text(
                                                                text = badgeLabel,
                                                                color = accentColor,
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                            )
                                                        }
                                                    }
                                                    IconButton(
                                                        onClick = { viewModel.dismissAnnouncement(topAnnouncement.id) },
                                                        modifier = Modifier.size(28.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Close,
                                                            contentDescription = "Dismiss",
                                                            tint = TunnixStyle.glass.textSecondary
                                                        )
                                                    }
                                                }

                                                Spacer(modifier = Modifier.height(12.dp))

                                                Text(
                                                    text = topAnnouncement.title,
                                                    color = TunnixStyle.glass.textPrimary,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold
                                                )

                                                Spacer(modifier = Modifier.height(8.dp))

                                                Text(
                                                    text = topAnnouncement.message_body,
                                                    color = TunnixStyle.glass.textSecondary,
                                                    style = MaterialTheme.typography.bodyMedium
                                                )

                                                Spacer(modifier = Modifier.height(12.dp))

                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.End
                                                ) {
                                                    TextButton(
                                                        onClick = { viewModel.dismissAnnouncement(topAnnouncement.id) }
                                                    ) {
                                                        Text(
                                                            text = if (isFa) "بستن" else "Close",
                                                            color = accentColor,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    }
                                                }
                                            }

                                            LinearProgressIndicator(
                                                progress = { progress.value },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(4.dp)
                                                    .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)),
                                                color = accentColor,
                                                trackColor = accentColor.copy(alpha = 0.15f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
        }
    }
}
