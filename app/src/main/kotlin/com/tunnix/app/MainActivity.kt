package com.tunnix.app

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

            var pendingInstallApkPath by rememberSaveable { mutableStateOf<String?>(null) }
            val installPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) {
                val path = pendingInstallApkPath
                if (path != null && AppUpdater.canInstallPackages(this)) {
                    pendingInstallApkPath = null
                    AppUpdater.installApk(this, File(path))
                }
            }

            fun triggerApkInstall(apkPath: String) {
                if (AppUpdater.canInstallPackages(this)) {
                    AppUpdater.installApk(this, File(apkPath))
                } else {
                    pendingInstallApkPath = apkPath
                    installPermissionLauncher.launch(AppUpdater.createInstallPermissionIntent(this))
                }
            }

            LaunchedEffect(uiState.updateState) {
                val uState = uiState.updateState
                if (uState is UpdateState.ReadyToInstall) {
                    triggerApkInstall(uState.apkFilePath)
                }
            }

            TunnixTheme(
                themeMode = uiState.themeMode,
                language = uiState.language
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = TunnixStyle.glass.background
                ) {
                    if (uiState.isInitialized) {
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
                                updateState = uiState.updateState,
                                onCheckForUpdates = { viewModel.checkForUpdates(silent = false) },
                                onStartUpdateDownload = { viewModel.startUpdateDownload(it) },
                                onInstallUpdateApk = { triggerApkInstall(it) },
                                onDismissUpdate = { viewModel.dismissUpdateDialog() }
                            )

                            val topAnnouncement = uiState.announcements.firstOrNull()
                            if (topAnnouncement != null) {
                                Card(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 42.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.primaryContainer
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = topAnnouncement.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = topAnnouncement.message_body,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        IconButton(onClick = { viewModel.dismissAnnouncement(topAnnouncement.id) }) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Dismiss"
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
