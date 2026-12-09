package com.tunnix.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import android.os.Build
import android.content.pm.PackageManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tunnix.core.models.AppLanguage
import com.tunnix.core.models.DownloadSettingsConfig
import com.tunnix.core.models.DownloadTlsSettings
import com.tunnix.core.models.DownloadXhttpSettings
import com.tunnix.core.models.ThemeMode
import com.tunnix.core.models.UpdateState
import com.tunnix.ui.components.GlassCard
import com.tunnix.ui.theme.EmeraldGreen
import com.tunnix.ui.theme.TunnixStyle

@Composable
fun SettingsScreen(
    currentLanguage: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    currentTheme: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    downloadSettings: DownloadSettingsConfig = DownloadSettingsConfig.DEFAULT,
    onSaveDownloadSettings: (DownloadSettingsConfig) -> Unit = {},
    perAppBypassEnabled: Boolean = false,
    bypassedPackagesCount: Int = 0,
    onNavigateToPerApp: () -> Unit = {},
    killSwitchEnabled: Boolean = false,
    onToggleKillSwitch: (Boolean) -> Unit = {},
    telemetryEnabled: Boolean = true,
    onToggleTelemetry: (Boolean) -> Unit = {},
    updateState: UpdateState = UpdateState.Idle,
    onCheckForUpdates: () -> Unit = {},
    onNavigateBack: () -> Unit
) {
    val isFa = currentLanguage == AppLanguage.PERSIAN
    val scrollState = rememberScrollState()

    val context = LocalContext.current
    val appVersion = remember(context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0)).versionName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }
        } catch (_: Exception) {
            "1.0.9"
        } ?: "1.0.9"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TunnixStyle.glass.background)
            .padding(horizontal = 20.dp)
            .verticalScroll(scrollState)
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        // Top Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = TunnixStyle.glass.textPrimary
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = if (isFa) "تنظیمات" else "Settings",
                color = TunnixStyle.glass.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Section 1: Language Selection (matches screenshot 5)
        Text(
            text = if (isFa) "زبان مورد استفاده در برنامه را انتخاب کنید." else "Choose the language used in Tunnix.",
            color = TunnixStyle.glass.textSecondary,
            fontSize = 14.sp
        )

        Spacer(modifier = Modifier.height(12.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp)) {
                // English Radio
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onLanguageChange(AppLanguage.ENGLISH) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = currentLanguage == AppLanguage.ENGLISH,
                        onClick = { onLanguageChange(AppLanguage.ENGLISH) },
                        colors = RadioButtonDefaults.colors(selectedColor = EmeraldGreen)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isFa) "انگلیسی" else "English",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 16.sp
                    )
                }

                // Persian Radio
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onLanguageChange(AppLanguage.PERSIAN) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = currentLanguage == AppLanguage.PERSIAN,
                        onClick = { onLanguageChange(AppLanguage.PERSIAN) },
                        colors = RadioButtonDefaults.colors(selectedColor = EmeraldGreen)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isFa) "فارسی" else "Persian",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 16.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Section 2: Theme Selection (System / Dark / Light)
        Text(
            text = if (isFa) "پوسته ظاهری برنامه" else "Theme Preference",
            color = TunnixStyle.glass.textSecondary,
            fontSize = 14.sp
        )

        Spacer(modifier = Modifier.height(12.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp)) {
                // System Default
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onThemeChange(ThemeMode.SYSTEM) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = currentTheme == ThemeMode.SYSTEM,
                        onClick = { onThemeChange(ThemeMode.SYSTEM) },
                        colors = RadioButtonDefaults.colors(selectedColor = EmeraldGreen)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isFa) "پیروی از گوشی (حالت پیش‌فرض خودکار)" else "System Default (Follow Phone)",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 15.sp
                    )
                }

                // Dark
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onThemeChange(ThemeMode.DARK) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = currentTheme == ThemeMode.DARK,
                        onClick = { onThemeChange(ThemeMode.DARK) },
                        colors = RadioButtonDefaults.colors(selectedColor = EmeraldGreen)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isFa) "پوسته تاریک (Dark Liquid Glass)" else "Dark Theme",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 15.sp
                    )
                }

                // Light
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onThemeChange(ThemeMode.LIGHT) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = currentTheme == ThemeMode.LIGHT,
                        onClick = { onThemeChange(ThemeMode.LIGHT) },
                        colors = RadioButtonDefaults.colors(selectedColor = EmeraldGreen)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isFa) "پوسته روشن (Light Liquid Glass)" else "Light Theme",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 15.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Section 3: Per-App Proxy (Split Tunneling)
        Text(
            text = if (isFa) "مسیریابی مجزای برنامه‌ها (Per-App)" else "Per-App Proxy & Routing",
            color = TunnixStyle.glass.textSecondary,
            fontSize = 14.sp
        )

        Spacer(modifier = Modifier.height(12.dp))

        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onNavigateToPerApp() }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isFa) "دور زدن فیلترشکن برای برنامه‌ها" else "Bypass VPN for Specific Apps",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (perAppBypassEnabled) {
                            if (isFa) "روشن · $bypassedPackagesCount برنامه از فیلترشکن عبور نمی‌کنند"
                            else "Enabled · $bypassedPackagesCount apps bypass VPN"
                        } else {
                            if (isFa) "خاموش (پیش‌فرض - ترافیک تمام برنامه‌ها از VPN عبور می‌کند)"
                            else "Disabled (Default - All apps use VPN)"
                        },
                        color = if (perAppBypassEnabled && bypassedPackagesCount > 0) EmeraldGreen else TunnixStyle.glass.textSecondary,
                        fontSize = 13.sp
                    )
                }

                Icon(
                    imageVector = if (isFa) Icons.AutoMirrored.Rounded.KeyboardArrowLeft else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "Navigate to Per-App",
                    tint = TunnixStyle.glass.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Kill Switch (Block traffic if tunnel drops with error)
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isFa) "کلید قطع اضطراری (Kill Switch)" else "Kill Switch (Block on Error)",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isFa)
                            "در صورت خطای ناگهانی تونل، تا قطع دستی اتصال، ترافیک مسدود می‌ماند"
                        else
                            "Keeps TUN open to block traffic on unexpected tunnel error until disconnected",
                        color = TunnixStyle.glass.textSecondary,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = killSwitchEnabled,
                    onCheckedChange = onToggleKillSwitch,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = EmeraldGreen
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Telemetry Opt-Out & Privacy Notice
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isFa) "تله‌متری و گزارش وضعیت ناشناس" else "Anonymous Telemetry & Diagnostics",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isFa)
                            "فقط شناسه نصب تصادفی، نسخه برنامه و کد خطای سانسورشده (بدون IP یا لینک اشتراک) در زمان باز بودن برنامه خارج از تونل ارسال می‌شود"
                        else
                            "Sends only random install ID, app version, and sanitized error codes outside the tunnel while app is open (no PII or VPN links)",
                        color = TunnixStyle.glass.textSecondary,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = telemetryEnabled,
                    onCheckedChange = onToggleTelemetry,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = EmeraldGreen
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Section 5: In-App Update Check
        Text(
            text = if (isFa) "بروزرسانی برنامه" else "App Updates",
            color = TunnixStyle.glass.textSecondary,
            fontSize = 14.sp
        )

        Spacer(modifier = Modifier.height(12.dp))

        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = updateState !is UpdateState.Checking) { onCheckForUpdates() }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isFa) "بررسی نسخه جدید" else "Check for Updates",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = when (updateState) {
                            is UpdateState.Checking -> if (isFa) "در حال بررسی..." else "Checking for updates..."
                            is UpdateState.UpToDate -> if (isFa) "شما از آخرین نسخه ($appVersion) استفاده می‌کنید" else "You are on the latest version ($appVersion)"
                            is UpdateState.Available -> if (isFa) "نسخه جدید v${updateState.info.versionName} موجود است" else "New version v${updateState.info.versionName} available"
                            else -> if (isFa) "نسخه فعلی: $appVersion · ضربه بزنید" else "Current version: $appVersion · Tap to check"
                        },
                        color = when (updateState) {
                            is UpdateState.UpToDate, is UpdateState.Available -> EmeraldGreen
                            else -> TunnixStyle.glass.textSecondary
                        },
                        fontSize = 13.sp
                    )
                }

                Icon(
                    imageVector = if (isFa) Icons.AutoMirrored.Rounded.KeyboardArrowLeft else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "Check for updates",
                    tint = TunnixStyle.glass.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(36.dp))

        // Footer: Version & Slogan
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Tunnix · Version $appVersion",
                color = TunnixStyle.glass.textMuted,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (isFa) "آزادی، فقط با یک لمس" else "Freedom, One Tap Away",
                color = TunnixStyle.glass.textMuted.copy(alpha = 0.7f),
                fontSize = 11.sp
            )
        }

        Spacer(modifier = Modifier.height(30.dp))
    }
}
