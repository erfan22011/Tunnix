package com.tunnix.app.panel

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonObject
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import com.tunnix.app.BuildConfig
import com.tunnix.core.models.AppUpdateInfo
import com.tunnix.core.models.RemoteBypassDomainsHolder
import com.tunnix.core.models.RemoteRoutingConfig
import com.tunnix.core.models.RemoteRoutingHolder
import com.tunnix.core.models.RemoteSniffingHolder
import com.tunnix.core.models.SubscriptionDomainRules
import com.tunnix.settings.AppSettingsDataStore
import com.tunnix.settings.LocalSecurityCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

data class PanelAnnouncement(
    val id: String = "",
    val title: String = "",
    val message_body: String = "",
    val type: String = "information",
    val max_displays: Int = 1
)

data class PanelAccessState(
    val isRevoked: Boolean = false,
    val message: String? = null
)

data class PanelSyncResult(
    val configVersion: Int = 1,
    val group: String = "default",
    val forceUpdate: Boolean = false,
    val minimumVersionCode: Int = 1,
    val announcementsEnabled: Boolean = true,
    val sniffingEnabled: Boolean = true
)

/**
 * Privacy-first & Google Play-Safe client for Tunnix Central Admin (Cloudflare Workers).
 * Uses a random UUID installation_id, an independently revocable Bearer token,
 * and a one-way SHA-256 hash of the app-scoped SSAID (ANDROID_ID) for subscription slot binding.
 * Never collects PII, IMEI, MAC, location, installed packages, or VPN credentials.
 */
class TunnixPanelClient(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val _accessState = MutableStateFlow(
        PanelAccessState(
            isRevoked = prefs.getBoolean(KEY_IS_REVOKED, false),
            message = prefs.getString(KEY_REVOCATION_MESSAGE, null)
        )
    )
    val accessState: StateFlow<PanelAccessState> = _accessState.asStateFlow()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    init {
        loadCachedConfig()
    }

    fun getOrCreateInstallationId(): String {
        val existing = prefs.getString(KEY_INSTALLATION_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "inst_${UUID.randomUUID().toString().replace("-", "")}"
        prefs.edit().putString(KEY_INSTALLATION_ID, created).apply()
        return created
    }

    /**
     * Generates a one-way SHA-256 device fingerprint from the app-scoped SSAID (ANDROID_ID)
     * and device hardware model. Requires zero permissions and persists across uninstall/reinstall
     * on the same physical device so single-user subscriptions do not lock out the same phone.
     */
    fun getDeviceFingerprintHash(): String {
        val ssaid = try {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID
            ).orEmpty()
        } catch (_: Throwable) {
            ""
        }
        val seed = "tunnix-fp-v1:$ssaid|${Build.MANUFACTURER}|${Build.MODEL}|${Build.DEVICE}"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }.take(32)
        return "fp_$hex"
    }

    private fun getRawStoredToken(): String? {
        val raw = prefs.getString(KEY_DEVICE_TOKEN, null) ?: return null
        if (!raw.startsWith(LocalSecurityCipher.ENC_PREFIX)) {
            prefs.edit().remove(KEY_DEVICE_TOKEN).apply()
            return null
        }
        return try {
            LocalSecurityCipher.decrypt(raw)
        } catch (_: Throwable) {
            null
        }
    }

    private fun getDeviceToken(): String? {
        if (prefs.getBoolean(KEY_IS_REVOKED, false)) return null
        return getRawStoredToken()
    }

    private fun saveDeviceToken(token: String) {
        val stored = try {
            LocalSecurityCipher.encrypt(token)
        } catch (_: Throwable) {
            // Fail-closed: never persist device_token in plaintext if encryption fails
            return
        }
        prefs.edit()
            .putString(KEY_DEVICE_TOKEN, stored)
            .putBoolean(KEY_IS_REVOKED, false)
            .remove(KEY_REVOCATION_MESSAGE)
            .apply()
        _accessState.value = PanelAccessState(isRevoked = false, message = null)
    }

    private fun clearRevoked() {
        if (prefs.getBoolean(KEY_IS_REVOKED, false)) {
            prefs.edit()
                .putBoolean(KEY_IS_REVOKED, false)
                .remove(KEY_REVOCATION_MESSAGE)
                .apply()
        }
        _accessState.value = PanelAccessState(isRevoked = false, message = null)
    }

    private fun markRevoked(message: String? = null) {
        val cleanMsg = message?.trim()?.takeIf { it.isNotEmpty() }
        // Keep KEY_DEVICE_TOKEN stored so if admin restores access in the panel, syncConfig() can re-verify and unlock
        prefs.edit()
            .putBoolean(KEY_IS_REVOKED, true)
            .putString(KEY_REVOCATION_MESSAGE, cleanMsg)
            .apply()
        _accessState.value = PanelAccessState(isRevoked = true, message = cleanMsg)
    }

    private fun handleUnauthorizedResponse(bodyStr: String?) {
        var code: String? = null
        var msg: String? = null
        if (!bodyStr.isNullOrBlank()) {
            try {
                val root = gson.fromJson(bodyStr, JsonObject::class.java)
                val errObj = root?.getAsJsonObject("error")
                code = errObj?.get("code")?.asString
                msg = errObj?.get("message")?.asString
            } catch (_: Throwable) {}
        }
        if (code == "INVALID_DEVICE_TOKEN") {
            // Device was deleted from panel DB; clear token so next sync can re-register cleanly
            prefs.edit()
                .remove(KEY_DEVICE_TOKEN)
                .putBoolean(KEY_IS_REVOKED, false)
                .remove(KEY_REVOCATION_MESSAGE)
                .apply()
            _accessState.value = PanelAccessState(isRevoked = false, message = null)
        } else if (code == "DEVICE_REVOKED" || code == "DEVICE_TOKEN_REVOKED") {
            markRevoked(msg)
        }
    }

    private fun loadCachedConfig() {
        try {
            val cachedDomainsJson = prefs.getString(KEY_CACHED_DOMAINS, null)
            if (!cachedDomainsJson.isNullOrBlank()) {
                val list = gson.fromJson(cachedDomainsJson, Array<String>::class.java)?.toList()
                if (!list.isNullOrEmpty()) {
                    SubscriptionDomainRules.updateAllowedDomains(list)
                }
            }
            val cachedSubBaseUrl = prefs.getString(KEY_CACHED_SUB_BASE_URL, null)
            if (!cachedSubBaseUrl.isNullOrBlank()) {
                SubscriptionDomainRules.updateSubBaseUrl(cachedSubBaseUrl)
            }
            val cachedRoutingJson = prefs.getString(KEY_CACHED_ROUTING, null)
            if (!cachedRoutingJson.isNullOrBlank()) {
                val routing = gson.fromJson(cachedRoutingJson, RemoteRoutingConfig::class.java)
                if (routing != null) {
                    RemoteRoutingHolder.update(routing)
                }
            }
            val cachedBypassJson = prefs.getString(KEY_CACHED_BYPASS_DOMAINS, null)
            if (!cachedBypassJson.isNullOrBlank()) {
                val list = gson.fromJson(cachedBypassJson, Array<String>::class.java)?.toList()
                if (list != null) {
                    RemoteBypassDomainsHolder.domains = list
                }
            }
            RemoteSniffingHolder.enabled = prefs.getBoolean(KEY_CACHED_SNIFFING, true)
        } catch (_: Throwable) {}
    }

    suspend fun ensureRegistered(): Boolean = withContext(Dispatchers.IO) {
        if (prefs.getBoolean(KEY_IS_REVOKED, false)) return@withContext false
        if (!getDeviceToken().isNullOrBlank()) return@withContext true

        suspend fun attemptRegister(installId: String): Pair<Int, JsonObject?> {
            val payload = JsonObject().apply {
                addProperty("installation_id", installId)
                addProperty("device_model", Build.MODEL?.take(64) ?: "Android")
                addProperty("android_version", Build.VERSION.RELEASE?.take(24) ?: "")
                addProperty("app_version_name", BuildConfig.VERSION_NAME)
                addProperty("app_version_code", BuildConfig.VERSION_CODE)
            }
            val req = Request.Builder()
                .url("$BASE_URL/device/register")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            return httpClient.newCall(req).execute().use { res ->
                val bodyStr = res.body?.string()
                val root = if (!bodyStr.isNullOrBlank()) gson.fromJson(bodyStr, JsonObject::class.java) else null
                res.code to root
            }
        }

        return@withContext try {
            val (code, root) = attemptRegister(getOrCreateInstallationId())
            if (code in 200..299 && root?.get("success")?.asBoolean == true) {
                val token = root.getAsJsonObject("data")?.get("device_token")?.asString
                if (!token.isNullOrBlank()) {
                    saveDeviceToken(token)
                    return@withContext true
                }
            }
            val errCode = root?.getAsJsonObject("error")?.get("code")?.asString
            // Recover once if local encrypted token was lost/corrupted while installation_id is already registered
            if (code == 409 && errCode == "DEVICE_ALREADY_REGISTERED" &&
                !prefs.getBoolean(KEY_IS_REVOKED, false) &&
                getRawStoredToken().isNullOrBlank()
            ) {
                val rotatedId = "inst_${UUID.randomUUID().toString().replace("-", "")}"
                prefs.edit().putString(KEY_INSTALLATION_ID, rotatedId).apply()
                val (retryCode, retryRoot) = attemptRegister(rotatedId)
                if (retryCode in 200..299 && retryRoot?.get("success")?.asBoolean == true) {
                    val token = retryRoot.getAsJsonObject("data")?.get("device_token")?.asString
                    if (!token.isNullOrBlank()) {
                        saveDeviceToken(token)
                        return@withContext true
                    }
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun syncConfig(): PanelSyncResult? = withContext(Dispatchers.IO) {
        // If already registered with a stored token (even if revoked), use it so admin restore can unlock
        var token = getRawStoredToken()
        if (token.isNullOrBlank()) {
            if (!ensureRegistered()) return@withContext null
            token = getRawStoredToken() ?: return@withContext null
        }

        val req = Request.Builder()
            .url("$BASE_URL/app/config")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        return@withContext try {
            httpClient.newCall(req).execute().use { res ->
                val bodyStr = res.body?.string()
                if (res.code == 401) {
                    handleUnauthorizedResponse(bodyStr)
                    return@use null
                }
                if (!res.isSuccessful || bodyStr.isNullOrBlank()) return@use null
                val root = gson.fromJson(bodyStr, JsonObject::class.java) ?: return@use null
                if (root.get("success")?.asBoolean != true) return@use null
                clearRevoked()
                val rawData = root.getAsJsonObject("data") ?: return@use null
                val signedJson = rawData.get("signed_config_json")?.asString
                val configSig = rawData.get("config_signature")?.asString
                if (signedJson.isNullOrBlank() || configSig.isNullOrBlank()) {
                    return@use null
                }
                if (!verifyConfigSignature(signedJson, configSig)) {
                    return@use null
                }
                val data = gson.fromJson(signedJson, JsonObject::class.java) ?: return@use null
                val issuedAt = data.get("issued_at")?.asLong ?: 0L
                val lastIssuedAt = prefs.getLong(KEY_LAST_CONFIG_ISSUED_AT, 0L)
                val configVersion = data.get("config_version")?.asInt ?: 1
                val lastConfigVersion = prefs.getInt(KEY_LAST_CONFIG_VERSION, 0)
                if (issuedAt <= 0L || issuedAt < lastIssuedAt || configVersion < lastConfigVersion) {
                    return@use null
                }
                prefs.edit()
                    .putLong(KEY_LAST_CONFIG_ISSUED_AT, issuedAt)
                    .putInt(KEY_LAST_CONFIG_VERSION, configVersion)
                    .apply()

                // Update dynamic allowed domains
                data.getAsJsonArray("allowed_domains")?.let { arr ->
                    val domains = arr.mapNotNull { it.asString }
                    if (domains.isNotEmpty()) {
                        SubscriptionDomainRules.updateAllowedDomains(domains)
                        prefs.edit().putString(KEY_CACHED_DOMAINS, gson.toJson(domains)).apply()
                    }
                }

                // Update active subscription base URL for redeem codes
                data.get("sub_base_url")?.asString?.takeIf { it.isNotBlank() }?.let { subUrl ->
                    SubscriptionDomainRules.updateSubBaseUrl(subUrl)
                    prefs.edit().putString(KEY_CACHED_SUB_BASE_URL, subUrl).apply()
                }

                // Update 3x-ui style remote routing rules
                data.getAsJsonObject("routing")?.let { routingObj ->
                    val routing = gson.fromJson(routingObj, RemoteRoutingConfig::class.java)
                    if (routing != null) {
                        RemoteRoutingHolder.update(routing)
                        prefs.edit().putString(KEY_CACHED_ROUTING, gson.toJson(routing)).apply()
                    }
                }

                val features = data.getAsJsonObject("features")
                val update = data.getAsJsonObject("update")

                val sniffingEnabled = features?.get("sniffing_enabled")?.asBoolean ?: true
                RemoteSniffingHolder.enabled = sniffingEnabled
                prefs.edit().putBoolean(KEY_CACHED_SNIFFING, sniffingEnabled).apply()

                features?.getAsJsonArray("bypass_domains")?.let { arr ->
                    val bypassList = arr.mapNotNull { it.asString }
                    RemoteBypassDomainsHolder.domains = bypassList
                    prefs.edit().putString(KEY_CACHED_BYPASS_DOMAINS, gson.toJson(bypassList)).apply()
                }

                PanelSyncResult(
                    configVersion = data.get("config_version")?.asInt ?: 1,
                    group = data.get("group")?.asString ?: "default",
                    forceUpdate = update?.get("force_update")?.asBoolean ?: false,
                    minimumVersionCode = update?.get("minimum_version_code")?.asInt ?: 1,
                    announcementsEnabled = features?.get("announcements_enabled")?.asBoolean ?: true,
                    sniffingEnabled = sniffingEnabled
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetchLatestVersionFromPanel(): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$BASE_URL/app/version?current_version_code=${BuildConfig.VERSION_CODE}")
            .get()
            .build()

        return@withContext try {
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val bodyStr = res.body?.string() ?: return@use null
                val root = gson.fromJson(bodyStr, JsonObject::class.java) ?: return@use null
                if (root.get("success")?.asBoolean != true) return@use null
                val data = root.getAsJsonObject("data") ?: return@use null
                val updateAvailable = data.get("update_available")?.asBoolean ?: false
                val forceUpdate = data.get("force_update")?.asBoolean ?: false
                if (!updateAvailable && !forceUpdate) return@use null

                val latest = data.getAsJsonObject("latest_version") ?: return@use null
                val apkUrl = latest.get("apk_download_url")?.asString
                    ?.takeIf { com.tunnix.app.updater.AppUpdater.isAllowedDownloadUrl(it) }
                    ?: com.tunnix.app.updater.AppUpdater.PWA_UPDATE_URL
                val versionName = latest.get("version_name")?.asString ?: return@use null
                val releaseNotes = latest.get("release_notes")?.asString ?: ""

                AppUpdateInfo(
                    versionName = versionName,
                    tagName = "v$versionName",
                    releaseNotes = releaseNotes,
                    downloadUrl = apkUrl,
                    assetName = "Tunnix-v$versionName.apk",
                    apkSizeBytes = 0L,
                    isForced = forceUpdate
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetchAnnouncements(): List<PanelAnnouncement> = withContext(Dispatchers.IO) {
        val token = getDeviceToken() ?: return@withContext emptyList()
        val req = Request.Builder()
            .url("$BASE_URL/app/announcements")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        return@withContext try {
            httpClient.newCall(req).execute().use { res ->
                if (res.code == 401) {
                    handleUnauthorizedResponse(res.body?.string())
                    return@use emptyList()
                }
                if (!res.isSuccessful) return@use emptyList()
                val bodyStr = res.body?.string() ?: return@use emptyList()
                val root = gson.fromJson(bodyStr, JsonObject::class.java) ?: return@use emptyList()
                if (root.get("success")?.asBoolean != true) return@use emptyList()
                val arr = root.getAsJsonObject("data")?.getAsJsonArray("announcements") ?: return@use emptyList()
                arr.mapNotNull { elem ->
                    try {
                        val ann = gson.fromJson(elem, PanelAnnouncement::class.java)
                        if (ann != null && canDisplayAnnouncement(ann)) ann else null
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun canDisplayAnnouncement(ann: PanelAnnouncement): Boolean {
        if (ann.id.isBlank()) return false
        if (ann.max_displays == 0) return true
        val shown = prefs.getInt("ann_shown_${ann.id}", 0)
        return shown < ann.max_displays
    }

    fun markAnnouncementShown(id: String) {
        if (id.isBlank()) return
        val current = prefs.getInt("ann_shown_$id", 0)
        prefs.edit().putInt("ann_shown_$id", current + 1).apply()
    }

    suspend fun sendHeartbeat(vpnStatus: String) = withContext(Dispatchers.IO) {
        val token = getDeviceToken() ?: return@withContext
        val payload = JsonObject().apply {
            addProperty("vpn_status", vpnStatus)
            addProperty("app_version_name", BuildConfig.VERSION_NAME)
            addProperty("app_version_code", BuildConfig.VERSION_CODE)
        }
        val req = Request.Builder()
            .url("$BASE_URL/device/heartbeat")
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        try {
            httpClient.newCall(req).execute().use { res ->
                if (res.code == 401) handleUnauthorizedResponse(res.body?.string())
            }
        } catch (_: Throwable) {}
    }

    /**
     * Sends a Google Play-Safe diagnostic log entry (strips any URLs, IPs, emails, UUIDs).
     */
    suspend fun sendDebugLog(
        category: String,
        severity: String,
        errorCode: String?,
        rawMessage: String,
        latencyMs: Int? = null
    ) = withContext(Dispatchers.IO) {
        val token = getDeviceToken() ?: return@withContext
        val sanitized = sanitizeMessage(rawMessage)
        if (sanitized.length < 2) return@withContext

        val entry = JsonObject().apply {
            addProperty("category", category)
            addProperty("severity", severity)
            if (!errorCode.isNullOrBlank()) addProperty("error_code", errorCode.take(48))
            addProperty("message", sanitized)
            addProperty("app_version_code", BuildConfig.VERSION_CODE)
            addProperty("android_api_level", Build.VERSION.SDK_INT)
            val abi = Build.SUPPORTED_ABIS.firstOrNull()?.takeIf {
                it in setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            } ?: "arm64-v8a"
            addProperty("device_abi", abi)
            addProperty("network_type", detectNetworkType())
            if (latencyMs != null && latencyMs >= 0) addProperty("latency_ms", latencyMs)
        }

        val batch = JsonObject().apply {
            add("logs", com.google.gson.JsonArray().apply { add(entry) })
        }

        val req = Request.Builder()
            .url("$BASE_URL/device/debug-logs")
            .header("Authorization", "Bearer $token")
            .post(batch.toString().toRequestBody(jsonMediaType))
            .build()

        try {
            httpClient.newCall(req).execute().use { res ->
                if (res.code == 401) handleUnauthorizedResponse(res.body?.string())
            }
        } catch (_: Throwable) {}
    }

    private fun detectNetworkType(): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "unknown"
            val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return "unknown") ?: return "unknown"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                else -> "other"
            }
        } catch (_: Throwable) {
            "unknown"
        }
    }

    private fun sanitizeMessage(raw: String): String {
        return raw
            .replace(Regex("\\b(?:https?|vless|vmess|trojan|ss|socks5?)://\\S+", RegexOption.IGNORE_CASE), "[REDACTED_URL]")
            .replace(Regex("\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b", RegexOption.IGNORE_CASE), "[REDACTED_UUID]")
            .replace(Regex("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b"), "[REDACTED_IP]")
            .replace(
                Regex("(?<![A-Fa-f0-9:])(?:(?:[A-Fa-f0-9]{1,4}:){7}[A-Fa-f0-9]{1,4}|(?:[A-Fa-f0-9]{1,4}:){1,7}:|(?:[A-Fa-f0-9]{1,4}:){1,6}:[A-Fa-f0-9]{1,4}|(?:[A-Fa-f0-9]{1,4}:){1,5}(?::[A-Fa-f0-9]{1,4}){1,2}|(?:[A-Fa-f0-9]{1,4}:){1,4}(?::[A-Fa-f0-9]{1,4}){1,3}|(?:[A-Fa-f0-9]{1,4}:){1,3}(?::[A-Fa-f0-9]{1,4}){1,4}|(?:[A-Fa-f0-9]{1,4}:){1,2}(?::[A-Fa-f0-9]{1,4}){1,5}|[A-Fa-f0-9]{1,4}:(?::[A-Fa-f0-9]{1,4}){1,6}|:(?:(?::[A-Fa-f0-9]{1,4}){1,7}|:))(?![A-Fa-f0-9:])"),
                "[REDACTED_IPV6]"
            )
            .replace(Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b"), "[REDACTED_EMAIL]")
            .trim()
            .take(300)
    }

    private fun verifyConfigSignature(signedJson: String, sigBase64: String): Boolean {
        return try {
            val pubBytes = Base64.decode(CONFIG_PUBLIC_KEY_SPKI_B64, Base64.DEFAULT)
            val keySpec = X509EncodedKeySpec(pubBytes)
            val pubKey = KeyFactory.getInstance("EC").generatePublic(keySpec)
            val sig = Signature.getInstance("SHA256withECDSA")
            sig.initVerify(pubKey)
            sig.update(signedJson.toByteArray(Charsets.UTF_8))
            sig.verify(Base64.decode(sigBase64, Base64.DEFAULT))
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun releaseSubscription(subscriptionUrlOrToken: String) = withContext(Dispatchers.IO) {
        val clean = subscriptionUrlOrToken.trim()
        if (clean.isEmpty()) return@withContext
        val bodyJson = JsonObject().apply {
            addProperty("install_id", getOrCreateInstallationId())
            addProperty("subscription_token", clean)
        }.toString()
        val reqBuilder = Request.Builder()
            .url("$BASE_URL/app/subscription/release")
            .post(bodyJson.toRequestBody(jsonMediaType))
        getDeviceToken()?.let { token ->
            reqBuilder.header("Authorization", "Bearer $token")
        }
        val request = reqBuilder.build()
        runCatching {
            httpClient.newCall(request).execute().use { /* best-effort release */ }
        }
    }

    companion object {
        const val BASE_URL = "https://tunnix-central-admin.filmoplus.workers.dev/api/v1"
        private const val CONFIG_PUBLIC_KEY_SPKI_B64 =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE+dBe55cC4LxGhLAR6x9AxTk7mcK0hwWMMlVFliAAzvRKd2B+ghYCqaytNIXjuoBreBrbiNvUFvDv9nlyiX7wAg=="
        private const val PREFS_NAME = "tunnix_panel_prefs"
        private const val KEY_INSTALLATION_ID = "installation_id"
        private const val KEY_DEVICE_TOKEN = "device_token"
        private const val KEY_IS_REVOKED = "device_revoked"
        private const val KEY_REVOCATION_MESSAGE = "revocation_message"
        private const val KEY_CACHED_DOMAINS = "cached_allowed_domains"
        private const val KEY_CACHED_SUB_BASE_URL = "cached_sub_base_url"
        private const val KEY_LAST_CONFIG_ISSUED_AT = "last_config_issued_at"
        private const val KEY_LAST_CONFIG_VERSION = "last_config_version"
        private const val KEY_CACHED_ROUTING = "cached_routing_config"
        private const val KEY_CACHED_BYPASS_DOMAINS = "cached_bypass_domains"
        private const val KEY_CACHED_SNIFFING = "cached_sniffing_enabled"
    }
}
