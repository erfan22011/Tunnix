import os
import re
import sys
import xml.etree.ElementTree as ET

print("=" * 70)
print("🚀 TUNNIX V1.1.6 NEW FEATURES & INTEGRITY VERIFICATION SUITE")
print("=" * 70)

# 1. Version Bump in app/build.gradle.kts
with open("app/build.gradle.kts", "r", encoding="utf-8") as f:
    gradle_code = f.read()
assert 'versionCode = 18' in gradle_code, "versionCode must be 18!"
assert 'versionName = "1.1.6"' in gradle_code, "versionName must be 1.1.6!"
print("✅ [TEST 1/10 PASSED] Version bumped to 1.1.6 (versionCode = 18)")

# 2. Per-App Proxy Persistence & Fast Cache
with open("settings/src/main/kotlin/com/tunnix/settings/AppSettingsDataStore.kt", "r", encoding="utf-8") as f:
    ds_code = f.read()
assert "val perAppBypassEnabled: Boolean = false" in ds_code, "perAppBypassEnabled default must be false!"
assert "val bypassedPackages: Set<String> = emptySet()" in ds_code, "bypassedPackages default must be emptySet()!"
assert "PER_APP_BYPASS_ENABLED" in ds_code, "PER_APP_BYPASS_ENABLED key must exist in Keys!"
assert "BYPASSED_PACKAGES" in ds_code, "BYPASSED_PACKAGES key must exist in Keys!"
assert "fun getCachedPerAppBypassEnabled" in ds_code, "Fast cache for per-app bypass must exist!"
assert "fun getCachedBypassedPackages" in ds_code, "Fast cache for bypassed packages must exist!"
assert "suspend fun savePerAppBypassEnabled" in ds_code, "savePerAppBypassEnabled must exist!"
assert "suspend fun saveBypassedPackages" in ds_code, "saveBypassedPackages must exist!"
print("✅ [TEST 2/10 PASSED] Per-App Bypass DataStore & Fast Cache Verified (Default OFF)")

# 3. TunInterfaceBuilder Exclude Logic & Anti-Loopback
with open("vpn-service/src/main/kotlin/com/tunnix/vpn/TunInterfaceBuilder.kt", "r", encoding="utf-8") as f:
    tun_code = f.read()
assert "builder.addDisallowedApplication(vpnService.packageName)" in tun_code, "App self-package must always be disallowed!"
assert "perAppBypassEnabled && bypassedPackages.isNotEmpty()" in tun_code, "Per-App bypass must check enabled flag and empty set!"
assert "builder.addDisallowedApplication(pkg)" in tun_code, "Bypassed packages must be added to disallowed applications!"
print("✅ [TEST 3/10 PASSED] TunInterfaceBuilder Disallowed/Bypass Application Logic Verified")

# 4. VpnTunnelManager Intent Wire-up
with open("vpn-service/src/main/kotlin/com/tunnix/vpn/VpnTunnelManager.kt", "r", encoding="utf-8") as f:
    tunnel_code = f.read()
assert 'EXTRA_BYPASS_ENABLED = "extra_bypass_enabled"' in tunnel_code, "EXTRA_BYPASS_ENABLED constant must exist!"
assert 'EXTRA_BYPASS_PACKAGES = "extra_bypass_packages"' in tunnel_code, "EXTRA_BYPASS_PACKAGES constant must exist!"
assert "fun setPerAppBypass" in tunnel_code, "setPerAppBypass method must exist!"
print("✅ [TEST 4/10 PASSED] VpnTunnelManager Per-App Bypass Wire-up Verified")

# 5. Theme Mode System Default
with open("core-models/src/main/kotlin/com/tunnix/core/models/ThemeMode.kt", "r", encoding="utf-8") as f:
    theme_code = f.read()
assert "SYSTEM" in theme_code, "ThemeMode must contain SYSTEM!"
assert "val themeMode: ThemeMode = ThemeMode.SYSTEM" in ds_code, "AppPreferences themeMode must default to SYSTEM!"
assert "ThemeMode.SYSTEM" in ds_code, "AppSettingsDataStore fallback must be SYSTEM!"
with open("ui/src/main/kotlin/com/tunnix/ui/theme/Theme.kt", "r", encoding="utf-8") as f:
    ui_theme_code = f.read()
assert "ThemeMode.SYSTEM -> isSystemInDarkTheme()" in ui_theme_code, "Theme.kt must evaluate ThemeMode.SYSTEM via isSystemInDarkTheme()!"
print("✅ [TEST 5/10 PASSED] System Theme Default & Dynamic Day/Night Evaluation Verified")

# 6. Language Follow System Default
with open("core-models/src/main/kotlin/com/tunnix/core/models/AppLanguage.kt", "r", encoding="utf-8") as f:
    lang_code = f.read()
assert "fun getSystemDefaultLanguage" in lang_code, "getSystemDefaultLanguage method must exist in AppLanguage!"
assert "AppLanguage.getSystemDefaultLanguage(context)" in ds_code, "AppSettingsDataStore must fall back to getSystemDefaultLanguage!"
print("✅ [TEST 6/10 PASSED] System Language Detection (Persian / English) Verified")

# 7. Quick Settings Tile Service & Manifest Declaration
manifest_path = "app/src/main/AndroidManifest.xml"
tree = ET.parse(manifest_path)
root_xml = tree.getroot()
app_node = root_xml.find("application")
services = app_node.findall("service")

tile_service = None
for s in services:
    if "TunnixTileService" in s.attrib.get('{http://schemas.android.com/apk/res/android}name', ''):
        tile_service = s
        break

assert tile_service is not None, "TunnixTileService must be declared in AndroidManifest.xml!"
assert tile_service.attrib.get('{http://schemas.android.com/apk/res/android}permission') == "android.permission.BIND_QUICK_SETTINGS_TILE", "BIND_QUICK_SETTINGS_TILE permission must be enforced!"
assert tile_service.attrib.get('{http://schemas.android.com/apk/res/android}exported') == "true", "Tile service must be exported=true!"

intent_filters = tile_service.findall("intent-filter")
assert len(intent_filters) > 0, "Tile service must have intent-filter!"
action = intent_filters[0].find("action")
assert action.attrib.get('{http://schemas.android.com/apk/res/android}name') == "android.service.quicksettings.action.QS_TILE", "Tile action must be QS_TILE!"

assert os.path.exists("app/src/main/kotlin/com/tunnix/app/service/TunnixTileService.kt"), "TunnixTileService.kt source file must exist!"
assert os.path.exists("app/src/main/res/drawable/ic_quick_tile.xml"), "ic_quick_tile.xml drawable must exist!"
print("✅ [TEST 7/10 PASSED] Quick Settings QS Tile Service & Manifest Wiring Verified")

# 8. Query All Packages Permission for Split Tunneling
permissions = [e.attrib.get('{http://schemas.android.com/apk/res/android}name') for e in root_xml.findall('uses-permission')]
assert "android.permission.QUERY_ALL_PACKAGES" in permissions, "QUERY_ALL_PACKAGES permission must be present for Per-App app query!"
print("✅ [TEST 8/10 PASSED] QUERY_ALL_PACKAGES Permission Declared Cleanly")

# 9. UI Screens & Navigation Integration
assert os.path.exists("ui/src/main/kotlin/com/tunnix/ui/screens/PerAppScreen.kt"), "PerAppScreen.kt must exist!"
with open("ui/src/main/kotlin/com/tunnix/ui/navigation/TunnixNavigation.kt", "r", encoding="utf-8") as f:
    nav_code = f.read()
assert 'composable("per_app")' in nav_code, "per_app route must exist in NavHost!"
assert "PerAppScreen" in nav_code, "PerAppScreen must be instantiated in NavHost!"

with open("ui/src/main/kotlin/com/tunnix/ui/screens/SettingsScreen.kt", "r", encoding="utf-8") as f:
    settings_code = f.read()
assert "onNavigateToPerApp" in settings_code, "SettingsScreen must support navigating to per_app!"
assert "ThemeMode.SYSTEM" in settings_code, "SettingsScreen must allow choosing ThemeMode.SYSTEM!"
print("✅ [TEST 9/10 PASSED] PerAppScreen UI & Navigation Routing Integration Verified")

# 10. Local Security Cryptographic Keys & Prefixes Invariance
with open("settings/src/main/kotlin/com/tunnix/settings/LocalSecurityCipher.kt", "r", encoding="utf-8") as f:
    local_cipher = f.read()
assert 'KEY_ALIAS = "tunnix_local_master_key"' in local_cipher, "Local Keystore key alias must remain tunnix_local_master_key!"
assert 'ENC_PREFIX = "ENC:GCM:"' in local_cipher, "Local storage cipher prefix must remain ENC:GCM:!"

with open("config-modifier/src/main/kotlin/com/tunnix/modifier/SecureConfigCipher.kt", "r", encoding="utf-8") as f:
    sec_cipher = f.read()
assert 'SEED_PARTS.joinToString("#")' in sec_cipher and '"Tx", "2026", "Sec", "Core", "Xhttp", "Genus", "Stream"' in sec_cipher, "XHTTP in-memory seed must remain exact!"
assert 'GCM_PREFIX = "GCM:"' in sec_cipher, "XHTTP in-memory prefix must remain GCM:!"
print("✅ [TEST 10/11 PASSED] Keystore Master Key & In-Memory Cipher Seeds Verified Untouched")

# 11. In-App Updater & FileProvider Verification
assert os.path.exists("core-models/src/main/kotlin/com/tunnix/core/models/AppUpdateModels.kt"), "AppUpdateModels.kt must exist!"
assert os.path.exists("app/src/main/kotlin/com/tunnix/app/updater/AppUpdater.kt"), "AppUpdater.kt must exist!"
assert os.path.exists("ui/src/main/kotlin/com/tunnix/ui/components/UpdateDialog.kt"), "UpdateDialog.kt must exist!"
assert os.path.exists("app/src/main/res/xml/file_paths.xml"), "file_paths.xml must exist!"
assert "android.permission.REQUEST_INSTALL_PACKAGES" in permissions, "REQUEST_INSTALL_PACKAGES must be declared for in-app updates!"
providers = app_node.findall("provider")
assert any("FileProvider" in p.attrib.get('{http://schemas.android.com/apk/res/android}name', '') for p in providers), "FileProvider must be declared in AndroidManifest.xml!"
with open("app/src/main/kotlin/com/tunnix/app/updater/AppUpdater.kt", "r", encoding="utf-8") as f:
    updater_code = f.read()
assert "https://api.github.com/repos/erfan22011/Tunnix/releases/latest" in updater_code, "GitHub releases API URL must be configured!"
assert "isAllowedDownloadUrl" in updater_code, "Download URL host validation must exist!"
print("✅ [TEST 11/11 PASSED] In-App GitHub Updater, FileProvider & Install Permission Verified")

print("=" * 70)
print("🎉 ALL 11/11 V1.1.6 VERIFICATION TESTS PASSED WITH 100% SUCCESS!")
print("=" * 70)
