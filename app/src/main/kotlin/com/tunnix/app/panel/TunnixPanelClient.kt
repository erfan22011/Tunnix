package com.tunnix.app.panel

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.tunnix.app.BuildConfig
import com.tunnix.core.models.RemoteRoutingConfig
import com.tunnix.core.models.RemoteRoutingHolder
import com.tunnix.core.models.SubscriptionDomainRules
import kotlinx.coroutines.Dispatchers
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
    val type: String = "information"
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
 * Uses only a random UUID installation_id and an independently revocable Bearer token.
 * Never collects PII, IMEI, Android ID, MAC, location, installed packages, or VPN credentials.
 */
class TunnixPanelClient(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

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

    private fun getDeviceToken(): String? = prefs.getString(KEY_DEVICE_TOKEN, null)

    private fun loadCachedConfig() {
        try {
            val cachedDomainsJson = prefs.getString(KEY_CACHED_DOMAINS, null)
            if (!cachedDomainsJson.isNullOrBlank()) {
                val list = gson.fromJson(cachedDomainsJson, Array<String>::class.java)?.toList()
                if (!list.isNullOrEmpty()) {
                    SubscriptionDomainRules.updateAllowedDomains(list)
                }
            }
            val cachedRoutingJson = prefs.getString(KEY_CACHED_ROUTING, null)
            if (!cachedRoutingJson.isNullOrBlank()) {
                val routing = gson.fromJson(cachedRoutingJson, RemoteRoutingConfig::class.java)
                if (routing != null) {
                    RemoteRoutingHolder.update(routing)
                }
            }
        } catch (_: Throwable) {}
    }

    suspend fun ensureRegistered(): Boolean = withContext(Dispatchers.IO) {
        if (!getDeviceToken().isNullOrBlank()) return@withContext true

        val payload = JsonObject().apply {
            addProperty("installation_id", getOrCreateInstallationId())
            addProperty("device_model", Build.MODEL?.take(64) ?: "Android")
            addProperty("android_version", Build.VERSION.RELEASE?.take(24) ?: "")
            addProperty("app_version_name", BuildConfig.VERSION_NAME)
            addProperty("app_version_code", BuildConfig.VERSION_CODE)
        }

        val req = Request.Builder()
            .url("$BASE_URL/device/register")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        return@withContext try {
            httpClient.newCall(req).execute().use { res ->
                val bodyStr = res.body?.string() ?: return@use false
                val root = gson.fromJson(bodyStr, JsonObject::class.java)
                if (res.isSuccessful && root?.get("success")?.asBoolean == true) {
                    val token = root.getAsJsonObject("data")?.get("device_token")?.asString
                    if (!token.isNullOrBlank()) {
                        prefs.edit().putString(KEY_DEVICE_TOKEN, token).apply()
                        return@use true
                    }
                } else if (res.code == 409) {
                    // Already registered on server without local token -> rotate local installation_id once
                    val rotated = "inst_${UUID.randomUUID().toString().replace("-", "")}"
                    prefs.edit().putString(KEY_INSTALLATION_ID, rotated).apply()
                }
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun syncConfig(): PanelSyncResult? = withContext(Dispatchers.IO) {
        if (!ensureRegistered()) return@withContext null
        val token = getDeviceToken() ?: return@withContext null

        val req = Request.Builder()
            .url("$BASE_URL/app/config")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        return@withContext try {
            httpClient.newCall(req).execute().use { res ->
                if (res.code == 401) {
                    prefs.edit().remove(KEY_DEVICE_TOKEN).apply()
                    return@use null
                }
                if (!res.isSuccessful) return@use null
                val bodyStr = res.body?.string() ?: return@use null
                val root = gson.fromJson(bodyStr, JsonObject::class.java) ?: return@use null
                if (root.get("success")?.asBoolean != true) return@use null
                val data = root.getAsJsonObject("data") ?: return@use null

                // Update dynamic allowed domains
                data.getAsJsonArray("allowed_domains")?.let { arr ->
                    val domains = arr.mapNotNull { it.asString }
                    if (domains.isNotEmpty()) {
                        SubscriptionDomainRules.updateAllowedDomains(domains)
                        prefs.edit().putString(KEY_CACHED_DOMAINS, gson.toJson(domains)).apply()
                    }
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

                PanelSyncResult(
                    configVersion = data.get("config_version")?.asInt ?: 1,
                    group = data.get("group")?.asString ?: "default",
                    forceUpdate = update?.get("force_update")?.asBoolean ?: false,
                    minimumVersionCode = update?.get("minimum_version_code")?.asInt ?: 1,
                    announcementsEnabled = features?.get("announcements_enabled")?.asBoolean ?: true,
                    sniffingEnabled = features?.get("sniffing_enabled")?.asBoolean ?: true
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
                if (!res.isSuccessful) return@use emptyList()
                val bodyStr = res.body?.string() ?: return@use emptyList()
                val root = gson.fromJson(bodyStr, JsonObject::class.java) ?: return@use emptyList()
                if (root.get("success")?.asBoolean != true) return@use emptyList()
                val arr = root.getAsJsonObject("data")?.getAsJsonArray("announcements") ?: return@use emptyList()
                arr.mapNotNull { elem ->
                    try {
                        gson.fromJson(elem, PanelAnnouncement::class.java)
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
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
            httpClient.newCall(req).execute().close()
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
            addProperty("device_abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a")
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
            httpClient.newCall(req).execute().close()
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
            .replace(Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b"), "[REDACTED_EMAIL]")
            .trim()
            .take(300)
    }

    companion object {
        const val BASE_URL = "https://tunnix-central-admin.filmoplus.workers.dev/api/v1"
        private const val PREFS_NAME = "tunnix_panel_prefs"
        private const val KEY_INSTALLATION_ID = "installation_id"
        private const val KEY_DEVICE_TOKEN = "device_token"
        private const val KEY_CACHED_DOMAINS = "cached_allowed_domains"
        private const val KEY_CACHED_ROUTING = "cached_routing_config"
    }
}
