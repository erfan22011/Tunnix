package com.tunnix.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tunnix.core.models.AppLanguage
import com.tunnix.core.models.DownloadSettingsConfig
import com.tunnix.core.models.ServerConfig
import com.tunnix.core.models.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "tunnix_preferences")

data class AppPreferences(
    val subscriptionUrl: String = "",
    val selectedServerId: String = "",
    val language: AppLanguage = AppLanguage.PERSIAN,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val downloadSettings: DownloadSettingsConfig = DownloadSettingsConfig.DEFAULT,
    val cachedServers: List<ServerConfig> = emptyList(),
    val perAppBypassEnabled: Boolean = false,
    val bypassedPackages: Set<String> = emptySet()
)

class AppSettingsDataStore(private val context: Context) {

    private val gson = Gson()
    private val migrationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private const val FAST_CACHE_PREFS = "tunnix_fast_cache"
        private const val KEY_CACHED_THEME = "fast_cached_theme_mode"
        private const val KEY_CACHED_LANG = "fast_cached_language"
        private const val KEY_CACHED_HAS_SUB = "fast_cached_has_sub"
        private const val KEY_CACHED_PER_APP_ENABLED = "fast_cached_per_app_enabled"
        private const val KEY_CACHED_BYPASS_PACKAGES = "fast_cached_bypass_packages"
        private const val KEY_LAST_UPDATE_PROMPT_TIME = "fast_cached_last_update_prompt_time"
        private const val KEY_LAST_PROMPTED_VERSION = "fast_cached_last_prompted_version"
        private const val KEY_KILL_SWITCH_ENABLED = "fast_cached_kill_switch_enabled"
        private const val KEY_TELEMETRY_ENABLED = "fast_cached_telemetry_enabled"

        fun getKillSwitchEnabled(context: Context): Boolean {
            val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_KILL_SWITCH_ENABLED, false)
        }

        fun setKillSwitchEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_KILL_SWITCH_ENABLED, enabled).apply()
        }

        fun isTelemetryEnabled(context: Context): Boolean {
            val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_TELEMETRY_ENABLED, true)
        }

        fun setTelemetryEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_TELEMETRY_ENABLED, enabled).apply()
        }

        fun getCachedThemeMode(context: Context): ThemeMode {
            val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
            val name = prefs.getString(KEY_CACHED_THEME, null)
            return if (name != null) {
                try { ThemeMode.valueOf(name) } catch (_: Exception) { ThemeMode.SYSTEM }
            } else {
                ThemeMode.SYSTEM
            }
        }

        fun getCachedLanguage(context: Context): AppLanguage {
            val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
            val code = prefs.getString(KEY_CACHED_LANG, null)
            return if (code != null) {
                AppLanguage.fromCode(code)
            } else {
                AppLanguage.getSystemDefaultLanguage(context)
            }
        }

        fun getCachedHasSubscription(context: Context): Boolean {
            val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_CACHED_HAS_SUB, false)
        }

        fun getCachedPerAppBypassEnabled(context: Context): Boolean {
            val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_CACHED_PER_APP_ENABLED, false)
        }

        fun getCachedBypassedPackages(context: Context): Set<String> {
            val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
            return (prefs.getStringSet(KEY_CACHED_BYPASS_PACKAGES, emptySet()) ?: emptySet()).toSet()
        }

        fun setCachedPerAppBypass(context: Context, enabled: Boolean, packages: Set<String>) {
            context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CACHED_PER_APP_ENABLED, enabled)
                .putStringSet(KEY_CACHED_BYPASS_PACKAGES, HashSet(packages))
                .apply()
        }

        fun setCachedThemeMode(context: Context, themeMode: ThemeMode) {
            context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CACHED_THEME, themeMode.name)
                .apply()
        }

        fun setCachedLanguage(context: Context, language: AppLanguage) {
            context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CACHED_LANG, language.code)
                .apply()
        }

        fun setCachedHasSubscription(context: Context, hasSub: Boolean) {
            context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CACHED_HAS_SUB, hasSub)
                .apply()
        }

        fun getLastUpdatePromptTime(context: Context): Long {
            val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
            return prefs.getLong(KEY_LAST_UPDATE_PROMPT_TIME, 0L)
        }

        fun setLastUpdatePromptTime(context: Context, timestampMs: Long) {
            context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_UPDATE_PROMPT_TIME, timestampMs)
                .apply()
        }

        fun getLastPromptedVersion(context: Context): String? {
            val prefs = context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
            return prefs.getString(KEY_LAST_PROMPTED_VERSION, null)
        }

        fun setLastPromptedVersion(context: Context, versionName: String) {
            context.getSharedPreferences(FAST_CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_PROMPTED_VERSION, versionName)
                .apply()
        }
    }

    private object Keys {
        val SUBSCRIPTION_URL = stringPreferencesKey("key_sub_url")
        val SELECTED_SERVER_ID = stringPreferencesKey("key_selected_server_id")
        val LANGUAGE = stringPreferencesKey("key_language")
        val THEME_MODE = stringPreferencesKey("key_theme_mode")
        val DOWNLOAD_SETTINGS = stringPreferencesKey("key_download_settings")
        val CACHED_SERVERS = stringPreferencesKey("key_cached_servers")
        val PER_APP_BYPASS_ENABLED = booleanPreferencesKey("key_per_app_bypass_enabled")
        val BYPASSED_PACKAGES = stringSetPreferencesKey("key_bypassed_packages")
    }

    val preferencesFlow: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        val rawSubUrl = prefs[Keys.SUBSCRIPTION_URL] ?: ""
        val subUrl = if (rawSubUrl.isNotBlank()) {
            if (rawSubUrl.startsWith(LocalSecurityCipher.ENC_PREFIX)) {
                try {
                    LocalSecurityCipher.decrypt(rawSubUrl)
                } catch (e: SecurityException) {
                    // If encrypted data is corrupted or tampered, reset to empty (fail-safe)
                    ""
                } catch (_: Throwable) {
                    ""
                }
            } else {
                // One-time legacy migration: if encryption succeeds, save encrypted and return plaintext
                try {
                    val encrypted = LocalSecurityCipher.encrypt(rawSubUrl)
                    migrationScope.launch {
                        try {
                            context.dataStore.edit { it[Keys.SUBSCRIPTION_URL] = encrypted }
                        } catch (_: Throwable) {}
                    }
                    rawSubUrl
                } catch (_: Throwable) {
                    // Cannot securely encrypt on this device -> purge plaintext from disk (fail-closed)
                    migrationScope.launch {
                        try {
                            context.dataStore.edit { it.remove(Keys.SUBSCRIPTION_URL) }
                        } catch (_: Throwable) {}
                    }
                    ""
                }
            }
        } else {
            ""
        }

        val serverId = prefs[Keys.SELECTED_SERVER_ID] ?: ""
        val langCode = prefs[Keys.LANGUAGE] ?: getCachedLanguage(context).code
        val themeStr = prefs[Keys.THEME_MODE] ?: getCachedThemeMode(context).name
        val dlJson = prefs[Keys.DOWNLOAD_SETTINGS]

        val dlConfig = if (!dlJson.isNullOrBlank()) {
            try {
                val parsed = gson.fromJson(dlJson, DownloadSettingsConfig::class.java)
                if (parsed != null) {
                    val validTargetPort = parsed.effectiveTargetPort
                    parsed.copy(targetPort = validTargetPort)
                } else {
                    DownloadSettingsConfig.DEFAULT
                }
            } catch (_: Exception) {
                DownloadSettingsConfig.DEFAULT
            }
        } else {
            DownloadSettingsConfig.DEFAULT
        }

        val rawServersJson = prefs[Keys.CACHED_SERVERS]
        val serversJson = if (!rawServersJson.isNullOrBlank()) {
            if (rawServersJson.startsWith(LocalSecurityCipher.ENC_PREFIX)) {
                try {
                    LocalSecurityCipher.decrypt(rawServersJson)
                } catch (e: SecurityException) {
                    null
                } catch (_: Throwable) {
                    null
                }
            } else {
                // One-time legacy migration for server cache
                try {
                    val encrypted = LocalSecurityCipher.encrypt(rawServersJson)
                    migrationScope.launch {
                        try {
                            context.dataStore.edit { it[Keys.CACHED_SERVERS] = encrypted }
                        } catch (_: Throwable) {}
                    }
                    rawServersJson
                } catch (_: Throwable) {
                    // Cannot securely encrypt on this device -> purge plaintext from disk (fail-closed)
                    migrationScope.launch {
                        try {
                            context.dataStore.edit { it.remove(Keys.CACHED_SERVERS) }
                        } catch (_: Throwable) {}
                    }
                    null
                }
            }
        } else {
            null
        }

        val cachedServers = if (!serversJson.isNullOrBlank()) {
            try {
                val listType = object : TypeToken<List<ServerConfig>>() {}.type
                gson.fromJson<List<ServerConfig>>(serversJson, listType) ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
        } else {
            emptyList()
        }

        val perAppEnabled = prefs[Keys.PER_APP_BYPASS_ENABLED] ?: getCachedPerAppBypassEnabled(context)
        val bypassedPkgs = prefs[Keys.BYPASSED_PACKAGES] ?: getCachedBypassedPackages(context)

        AppPreferences(
            subscriptionUrl = subUrl,
            selectedServerId = serverId,
            language = AppLanguage.fromCode(langCode),
            themeMode = try { ThemeMode.valueOf(themeStr) } catch (_: Exception) { ThemeMode.SYSTEM },
            downloadSettings = dlConfig,
            cachedServers = cachedServers,
            perAppBypassEnabled = perAppEnabled,
            bypassedPackages = bypassedPkgs
        )
    }

    suspend fun saveSubscriptionUrl(url: String) {
        val encrypted = if (url.isNotBlank()) {
            LocalSecurityCipher.encrypt(url)
        } else {
            ""
        }
        setCachedHasSubscription(context, url.isNotBlank())
        context.dataStore.edit { it[Keys.SUBSCRIPTION_URL] = encrypted }
    }

    suspend fun saveSelectedServerId(id: String) {
        context.dataStore.edit { it[Keys.SELECTED_SERVER_ID] = id }
    }

    suspend fun saveCachedServers(servers: List<ServerConfig>) {
        val json = gson.toJson(servers)
        val encrypted = if (json.isNotBlank()) {
            LocalSecurityCipher.encrypt(json)
        } else {
            ""
        }
        context.dataStore.edit { it[Keys.CACHED_SERVERS] = encrypted }
    }

    suspend fun saveLanguage(language: AppLanguage) {
        setCachedLanguage(context, language)
        context.dataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun saveThemeMode(themeMode: ThemeMode) {
        setCachedThemeMode(context, themeMode)
        context.dataStore.edit { it[Keys.THEME_MODE] = themeMode.name }
    }

    suspend fun saveDownloadSettings(config: DownloadSettingsConfig) {
        val json = gson.toJson(config)
        context.dataStore.edit { it[Keys.DOWNLOAD_SETTINGS] = json }
    }

    suspend fun savePerAppBypassEnabled(enabled: Boolean) {
        val currentPkgs = getCachedBypassedPackages(context)
        setCachedPerAppBypass(context, enabled, currentPkgs)
        context.dataStore.edit { it[Keys.PER_APP_BYPASS_ENABLED] = enabled }
    }

    suspend fun saveBypassedPackages(packages: Set<String>) {
        val currentEnabled = getCachedPerAppBypassEnabled(context)
        setCachedPerAppBypass(context, currentEnabled, packages)
        context.dataStore.edit { it[Keys.BYPASSED_PACKAGES] = packages }
    }

    suspend fun clearSubscription() {
        setCachedHasSubscription(context, false)
        context.dataStore.edit {
            it.remove(Keys.SUBSCRIPTION_URL)
            it.remove(Keys.SELECTED_SERVER_ID)
            it.remove(Keys.CACHED_SERVERS)
        }
    }
}
