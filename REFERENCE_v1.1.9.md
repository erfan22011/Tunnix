# Tunnix Android v1.1.9 — Canonical Reference

- **App Version:** `versionName = "1.1.9"`, `versionCode = 21` (`app/build.gradle.kts`)
- **Central Panel URL:** `https://tunnix-central-admin.filmoplus.workers.dev/api/v1` (`TunnixPanelClient.kt`)
- **Update Web Page:** `https://erfan22011.github.io/Tunnix/` (`gh-pages` branch, embed-only without standalone PWA install prompt)

## Critical Architectural Rules
1. **XHTTP 2053 / 6793 Preserved:** `XhttpConfigModifier` + `XrayConfigGenerator` (`stream-up`, `xPaddingBytes`, `downloadSettings`) and rotating green border UI (`ServerItemCard.kt`) must remain untouched.
2. **VPN & IPv6 Stability:**
   - `TunInterfaceBuilder.kt`: matches `v1.1.7` IPv6 TUN setup (`VPN_MTU = 1400`, dual-stack DNS, no broken `2000::/3` fallback).
   - `TunnixVpnService.kt`: auto-restarts `XrayCoreController` on real network changes/recovery (`scheduleCoreRestartOnNetworkChange`), `100ms` socket release guard in `XrayCoreController.stopInternal()`, `sockopt.tcpKeepAliveInterval = 30` in `XrayConfigGenerator.kt`, Kill Switch + `TunnixTileService` fast-cache sync.
3. **In-App Update Modal & Real Download Progress:**
   - `MainViewModel.checkForUpdates(silent = true)`: checks both panel `/app/version` and GitHub `/releases/latest`, tracks `last_prompted_version` so any new version prompts immediately on launch (24h cooldown per version).
   - `UpdateDialog.kt` -> opens `InAppUpdateWebDialog.kt` (clean in-app WebView modal, no browser URL bar), passes `?v=<ver>&embed=1&lang=<fa|en>&theme=<dark|light>`.
   - Real `DownloadManager` byte/percent progress is polled every `300ms` (`AppUpdater.queryDownloadProgress`) and synced into WebView (`window.onNativeDownloadProgress`), then presents **Install Update** (`ACTION_VIEW_DOWNLOADS`) without `REQUEST_INSTALL_PACKAGES`.
4. **Subscriptions, QR & Device Binding:**
   - Supports URI, Base64, 3X-UI JSON (`XrayJsonSubscriptionParser.kt`), offline portrait Camera QR (`ScanContract`), Gallery QR, and automatic short-code fallback (`sb.tootcloud.shop:2096/sub/<token>`).
   - Sends `X-Tunnix-Install-Id` + one-way SHA-256 `X-Tunnix-Device-Fingerprint` so uninstall/reinstall on the same physical phone never triggers false single-user lockouts.
5. **Security & Panel Sync:**
   - ECDSA P-256 config signature verification (fail-closed) + monotonic `issued_at`, `RemoteRoutingSanitizer`, encrypted `AndroidKeyStore` token storage, Play-safe telemetry, and localized single-language error messages.
