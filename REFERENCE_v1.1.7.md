# Tunnix Android Reference Summary (Base: v1.1.7)

> Compact architectural reference for v1.1.8+ development. Avoids re-scanning v1.1.6/v1.1.7 history.

## Modules & Responsibilities
- `core-models`: `ServerConfig`, `ProtocolType`, `NetworkType`, `VpnState`, `SubscriptionDomainRules` (dynamic panel-synced allowed domains), `RemotePanelModels` (`RemoteRoutingSanitizer` blocks global `direct` bypasses), `DownloadSettingsConfig`.
- `subscription-parser`: `SubscriptionFetcher` (HTTPS-only, 2MB cap, max 5 redirects, domain allowlist), `SubscriptionParser` (URI lines, Base64, and 3x-ui JSON subscriptions), protocol URI parsers (`VlessParser`, `VmessParser`, `TrojanParser`, `ShadowsocksParser`), `XrayJsonSubscriptionParser`.
- `config-modifier`: `XhttpConfigModifier`, `CentralConfigRepository` (handles asymmetric `downloadSettings` / `stream-up` / `xPaddingBytes` for ports `2053` and `6793`).
- `xray-core`: `XrayConfigGenerator` (VLESS/VMess/Trojan/SS + 3x-ui remote routing + `allowInsecure=false`), `XrayConfigValidator`, `XrayCoreController` (mutex-guarded `libv2ray`, marks `isCoreRunning=false` before `stopNativeCore()`).
- `vpn-service`: `TunnixVpnService` (mutex + `shouldFinalizeStop` race guard, optional `killSwitchEnabled`, `CancellationException` rethrown, `establishTun` on `Dispatchers.IO`, clears `onUnexpectedShutdown` & `unregisterNetworkCallback()` on server switch), `TunInterfaceBuilder`, `VpnTunnelManager`.
- `settings`: `AppSettingsDataStore`, `LocalSecurityCipher` (AES-GCM Keystore encryption).
- `ui`: Jetpack Compose UI (`MainScreen`, `SettingsScreen`, `PerAppScreen`, `RedeemScreen`, `ServerItemCard` with cached `SweepGradient` border for ports `2053`/`6793`, `LiquidPowerButton`).
- `app`: `MainActivity` (IME animations, centered auto-dismissing announcements, blocking `AccessRevokedScreen`), `MainViewModel`, `TunnixPanelClient` (Cloudflare Worker panel sync, always-on telemetry paused in background, `DEVICE_REVOKED` lock & restore), `AppUpdater` (GitHub `/erfan22011/Tunnix/releases/` path + packageName/signature/versionCode verification).

## Key Invariants (Do Not Break)
- Never modify `v1.1.6` or `v1.1.7` folders.
- Preserve Xray core behavior: VLESS/VMess/Trojan/SS parsing, XHTTP `stream-up`, `xPaddingBytes`, `downloadSettings` on ports `2053` & `6793`, and TUN setup.
- Never allow `allowInsecure=true` or global `direct` routing bypasses.
- Keep `SUPPORTS_ALWAYS_ON=false` unless full system-start intent handling is added.
