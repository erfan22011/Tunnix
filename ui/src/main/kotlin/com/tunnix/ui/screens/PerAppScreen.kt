package com.tunnix.ui.screens

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tunnix.core.models.AppLanguage
import com.tunnix.ui.components.GlassCard
import com.tunnix.ui.theme.EmeraldGreen
import com.tunnix.ui.theme.TunnixStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledAppItem(
    val packageName: String,
    val name: String,
    val isSystemApp: Boolean = false,
    val icon: Drawable? = null
)

@Composable
fun PerAppScreen(
    currentLanguage: AppLanguage,
    perAppBypassEnabled: Boolean,
    bypassedPackages: Set<String>,
    onTogglePerAppBypass: (Boolean) -> Unit,
    onTogglePackage: (String) -> Unit,
    onSelectAllPackages: (Set<String>) -> Unit,
    onClearAllPackages: () -> Unit,
    onNavigateBack: () -> Unit
) {
    val isFa = currentLanguage == AppLanguage.PERSIAN
    val context = LocalContext.current

    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var installedApps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val apps = queryInstalledApps(context)
            installedApps = apps
            isLoading = false
        }
    }

    val filteredApps = remember(installedApps, searchQuery) {
        if (searchQuery.isBlank()) {
            installedApps
        } else {
            val q = searchQuery.trim().lowercase()
            installedApps.filter {
                it.name.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TunnixStyle.glass.background)
            .padding(horizontal = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        // Top App Bar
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

            Column {
                Text(
                    text = if (isFa) "مسیریابی مجزای برنامه‌ها (Per-App)" else "Per-App Proxy (Split Tunnel)",
                    color = TunnixStyle.glass.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isFa) "دور زدن فیلترشکن برای برنامه‌های منتخب" else "Bypass VPN tunnel for selected apps",
                    color = TunnixStyle.glass.textSecondary,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Master Switch Card
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isFa) "فعال‌سازی دور زدن VPN" else "Enable Per-App Bypass",
                        color = TunnixStyle.glass.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isFa)
                            "برنامه‌های تیک‌خورده به صورت مستقیم به اینترنت وصل می‌شوند و ترافیک آن‌ها از فیلترشکن عبور نمی‌کند."
                        else
                            "Selected apps connect directly to the internet without routing through the VPN.",
                        color = TunnixStyle.glass.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Switch(
                    checked = perAppBypassEnabled,
                    onCheckedChange = { onTogglePerAppBypass(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = EmeraldGreen,
                        uncheckedThumbColor = TunnixStyle.glass.textSecondary,
                        uncheckedTrackColor = TunnixStyle.glass.cardGlass
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Search Bar & Bulk Actions
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Text(
                    text = if (isFa) "جستجوی برنامه یا نام بسته..." else "Search app or package name...",
                    color = TunnixStyle.glass.textMuted,
                    fontSize = 14.sp
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "Search",
                    tint = TunnixStyle.glass.textSecondary
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = "Clear",
                            tint = TunnixStyle.glass.textSecondary
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = EmeraldGreen,
                unfocusedBorderColor = TunnixStyle.glass.glassBorder,
                focusedTextColor = TunnixStyle.glass.textPrimary,
                unfocusedTextColor = TunnixStyle.glass.textPrimary
            )
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Selection Counters & Quick Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isFa)
                    "${bypassedPackages.size} برنامه انتخاب شده"
                else
                    "${bypassedPackages.size} apps selected",
                color = if (perAppBypassEnabled && bypassedPackages.isNotEmpty()) EmeraldGreen else TunnixStyle.glass.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )

            Row {
                TextButton(
                    onClick = {
                        val allFiltered = filteredApps.map { it.packageName }.toSet()
                        onSelectAllPackages(bypassedPackages + allFiltered)
                    }
                ) {
                    Text(
                        text = if (isFa) "انتخاب همه" else "Select All",
                        color = EmeraldGreen,
                        fontSize = 13.sp
                    )
                }

                TextButton(
                    onClick = { onClearAllPackages() }
                ) {
                    Text(
                        text = if (isFa) "لغو انتخاب" else "Clear",
                        color = TunnixStyle.glass.textSecondary,
                        fontSize = 13.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Apps List or Loading State
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = EmeraldGreen)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (isFa) "در حال بارگذاری لیست برنامه‌ها..." else "Loading installed apps...",
                        color = TunnixStyle.glass.textSecondary,
                        fontSize = 13.sp
                    )
                }
            }
        } else if (filteredApps.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isFa) "هیچ برنامه‌ای یافت نشد." else "No matching applications found.",
                    color = TunnixStyle.glass.textMuted,
                    fontSize = 14.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                items(filteredApps, key = { it.packageName }) { app ->
                    val isChecked = bypassedPackages.contains(app.packageName)
                    AppItemRow(
                        app = app,
                        isChecked = isChecked,
                        onToggle = { onTogglePackage(app.packageName) }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                item {
                    Spacer(modifier = Modifier.height(20.dp))
                }
            }
        }
    }
}

@Composable
private fun AppItemRow(
    app: InstalledAppItem,
    isChecked: Boolean,
    onToggle: () -> Unit
) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // App Icon
            AppIconRenderer(
                drawable = app.icon,
                modifier = Modifier.size(42.dp)
            )

            Spacer(modifier = Modifier.width(12.dp))

            // App Name & Package Name
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.name,
                    color = TunnixStyle.glass.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = app.packageName,
                    color = TunnixStyle.glass.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Checkbox(
                checked = isChecked,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = EmeraldGreen,
                    uncheckedColor = TunnixStyle.glass.textSecondary,
                    checkmarkColor = Color.White
                )
            )
        }
    }
}

@Composable
private fun AppIconRenderer(
    drawable: Drawable?,
    modifier: Modifier = Modifier
) {
    if (drawable == null) {
        Box(
            modifier = modifier
                .background(
                    color = TunnixStyle.glass.cardGlass,
                    shape = RoundedCornerShape(10.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Android,
                contentDescription = null,
                tint = EmeraldGreen,
                modifier = Modifier.size(24.dp)
            )
        }
    } else {
        val bitmap = remember(drawable) {
            try {
                if (drawable is BitmapDrawable) {
                    drawable.bitmap.asImageBitmap()
                } else {
                    val width = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 96
                    val height = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 96
                    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    drawable.setBounds(0, 0, canvas.width, canvas.height)
                    drawable.draw(canvas)
                    bmp.asImageBitmap()
                }
            } catch (_: Throwable) {
                null
            }
        }

        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = modifier.clip(RoundedCornerShape(10.dp))
            )
        } else {
            Box(
                modifier = modifier
                    .background(
                    color = TunnixStyle.glass.cardGlass,
                    shape = RoundedCornerShape(10.dp)
                ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Android,
                    contentDescription = null,
                    tint = EmeraldGreen,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

private fun queryInstalledApps(context: Context): List<InstalledAppItem> {
    val pm = context.packageManager
    val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.getInstalledPackages(0)
    }

    val selfPackage = context.packageName
    val items = mutableListOf<InstalledAppItem>()

    for (pkg in packages) {
        val appInfo = pkg.applicationInfo ?: continue
        if (pkg.packageName == selfPackage) continue

        val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        // Skip system packages with no launch intent to prevent cluttering list with hidden core daemons
        if (isSystem && pm.getLaunchIntentForPackage(pkg.packageName) == null) {
            continue
        }

        val name = pm.getApplicationLabel(appInfo).toString()
        val icon = try {
            pm.getApplicationIcon(appInfo)
        } catch (_: Throwable) {
            null
        }

        items.add(
            InstalledAppItem(
                packageName = pkg.packageName,
                name = name.ifBlank { pkg.packageName },
                isSystemApp = isSystem,
                icon = icon
            )
        )
    }

    return items.sortedWith(
        compareBy<InstalledAppItem> { it.isSystemApp }
            .thenBy { it.name.lowercase() }
    )
}
