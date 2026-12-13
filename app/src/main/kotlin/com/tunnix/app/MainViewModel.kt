package com.tunnix.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tunnix.app.panel.PanelAnnouncement
import com.tunnix.app.panel.TunnixPanelClient
import com.tunnix.app.updater.AppUpdater
import com.tunnix.core.models.AppLanguage
import com.tunnix.core.models.AppUpdateInfo
import com.tunnix.core.models.DownloadSettingsConfig
import com.tunnix.core.models.ServerConfig
import com.tunnix.core.models.ThemeMode
import com.tunnix.core.models.TrafficStats
import com.tunnix.core.models.UpdateState
import com.tunnix.core.models.VpnState
import com.tunnix.modifier.CentralConfigRepository
import com.tunnix.modifier.XhttpConfigModifier
import com.tunnix.parser.SubscriptionFetcher
import com.tunnix.parser.SubscriptionParserException
import com.tunnix.settings.AppSettingsDataStore
import com.tunnix.traffic.TrafficMonitorRepository
import com.tunnix.vpn.VpnTunnelManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class UiState(
    val language: AppLanguage = AppLanguage.PERSIAN,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val vpnState: VpnState = VpnState.Disconnected,
    val ipv6Protected: Boolean? = null,
    val trafficStats: TrafficStats = TrafficStats(),
    val servers: List<ServerConfig> = emptyList(),
    val selectedServer: ServerConfig? = null,
    val downloadSettings: DownloadSettingsConfig = DownloadSettingsConfig.DEFAULT,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val hasSubscription: Boolean = false,
    val isInitialized: Boolean = false,
    val perAppBypassEnabled: Boolean = false,
    val bypassedPackages: Set<String> = emptySet(),
    val killSwitchEnabled: Boolean = false,
    val isAccessRevoked: Boolean = false,
    val revocationMessage: String? = null,
    val isCheckingAccess: Boolean = false,
    val updateState: UpdateState = UpdateState.Idle,
    val announcements: List<PanelAnnouncement> = emptyList()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val dataStore = AppSettingsDataStore(application)
    private val panelClient = TunnixPanelClient(application)
    private val fetcher = SubscriptionFetcher()
    private var rawServers: List<ServerConfig> = emptyList()
    private var currentSubscriptionUrl: String = ""
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkRefreshTime = 0L
    private var fetchJob: Job? = null
    private var heartbeatJob: Job? = null
    private var hasDoneInitialRefresh: Boolean = false
    private var hasCheckedUpdateInSession: Boolean = false
    private val sessionDismissedAnnouncements = mutableSetOf<String>()
    private var announcementsEnabled: Boolean = true
    @Volatile
    private var isAppInForeground: Boolean = true

    fun setAppForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
    }

    companion object {
        private const val NETWORK_REFRESH_DEBOUNCE_MS = 60_000L
        private const val UPDATE_PROMPT_INTERVAL_MS = 24L * 60L * 60L * 1000L // Once per day
    }

    private val cachedTheme = AppSettingsDataStore.getCachedThemeMode(application)
    private val cachedLang = AppSettingsDataStore.getCachedLanguage(application)
    private val cachedHasSub = AppSettingsDataStore.getCachedHasSubscription(application)
    private val cachedPerAppEnabled = AppSettingsDataStore.getCachedPerAppBypassEnabled(application)
    private val cachedBypassedPackages = AppSettingsDataStore.getCachedBypassedPackages(application)
    private val cachedKillSwitch = AppSettingsDataStore.getKillSwitchEnabled(application)
    private val initialAccessState = panelClient.accessState.value
    private val _uiState = MutableStateFlow(
        UiState(
            themeMode = cachedTheme,
            language = cachedLang,
            hasSubscription = cachedHasSub,
            isInitialized = true,
            perAppBypassEnabled = cachedPerAppEnabled,
            bypassedPackages = cachedBypassedPackages,
            killSwitchEnabled = cachedKillSwitch,
            isAccessRevoked = initialAccessState.isRevoked,
            revocationMessage = initialAccessState.message
        )
    )
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        VpnTunnelManager.setPerAppBypass(cachedPerAppEnabled, cachedBypassedPackages)
        VpnTunnelManager.killSwitchEnabled = cachedKillSwitch
        observeDataStore()
        observePanelAccess()
        observeVpnState()
        observeTrafficStats()
        observeNetworkConnectivity()
        syncWithPanel()
        checkForUpdates(silent = true)
    }

    private fun observePanelAccess() {
        viewModelScope.launch {
            panelClient.accessState.collect { access ->
                _uiState.value = _uiState.value.copy(
                    isAccessRevoked = access.isRevoked,
                    revocationMessage = access.message
                )
                if (access.isRevoked) {
                    VpnTunnelManager.stopVpn(getApplication())
                }
            }
        }
    }

    fun recheckPanelAccess() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isCheckingAccess = true)
            try {
                panelClient.syncConfig()
            } finally {
                _uiState.value = _uiState.value.copy(isCheckingAccess = false)
            }
        }
    }

    private fun syncWithPanel() {
        viewModelScope.launch {
            var syncRes = try {
                panelClient.syncConfig()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (syncRes == null && isOnline()) {
                kotlinx.coroutines.delay(5_000L)
                syncRes = try {
                    panelClient.syncConfig()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            }
            if (syncRes != null) {
                announcementsEnabled = syncRes.announcementsEnabled
                if (AppSettingsDataStore.isTelemetryEnabled(getApplication())) {
                    panelClient.sendDebugLog(
                        category = "config_sync",
                        severity = "info",
                        errorCode = null,
                        rawMessage = "Synced config v${syncRes.configVersion} for group ${syncRes.group}"
                    )
                }
                if (announcementsEnabled) {
                    refreshAnnouncementsNow()
                }
                if (syncRes.forceUpdate || BuildConfig.VERSION_CODE < syncRes.minimumVersionCode) {
                    checkForUpdates(silent = false)
                }
            }

            // Poll live announcements every 120s only while app is in foreground
            while (true) {
                kotlinx.coroutines.delay(120_000L)
                if (isAppInForeground && announcementsEnabled && isOnline()) {
                    refreshAnnouncementsNow()
                }
            }
        }
    }

    private suspend fun refreshAnnouncementsNow() {
        try {
            val list = panelClient.fetchAnnouncements()
                .filter { it.id !in sessionDismissedAnnouncements }
            if (list.isNotEmpty() && _uiState.value.announcements.isEmpty()) {
                panelClient.markAnnouncementShown(list.first().id)
                _uiState.value = _uiState.value.copy(announcements = list)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {}
    }

    fun dismissAnnouncement(id: String) {
        sessionDismissedAnnouncements.add(id)
        val remaining = _uiState.value.announcements.filterNot { it.id == id }
        if (remaining.isNotEmpty()) {
            panelClient.markAnnouncementShown(remaining.first().id)
        }
        _uiState.value = _uiState.value.copy(announcements = remaining)
    }

    private fun isOnline(): Boolean {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun observeNetworkConnectivity() {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // Skip network refresh if VPN is already connecting, reconnecting, or connected
                val vState = _uiState.value.vpnState
                if (vState is VpnState.Connected || vState is VpnState.Connecting || vState is VpnState.Reconnecting) return

                val now = System.currentTimeMillis()
                if (now - lastNetworkRefreshTime < NETWORK_REFRESH_DEBOUNCE_MS) return
                lastNetworkRefreshTime = now

                val subUrl = currentSubscriptionUrl
                if (subUrl.isNotBlank()) {
                    refreshSubscription(subUrl, _uiState.value.selectedServer?.id, isSilent = _uiState.value.servers.isNotEmpty())
                }
                if (!hasCheckedUpdateInSession) {
                    checkForUpdates(silent = true)
                }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(networkCallback!!)
            } else {
                val req = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(req, networkCallback!!)
            }
        } catch (_: Exception) {}
    }

    private fun observeDataStore() {
        viewModelScope.launch {
            dataStore.preferencesFlow.collect { prefs ->
                currentSubscriptionUrl = prefs.subscriptionUrl
                CentralConfigRepository.updateConfig(prefs.downloadSettings)

                // 1. Immediately hydrate memory with cached servers if rawServers is empty
                if (rawServers.isEmpty() && prefs.cachedServers.isNotEmpty()) {
                    rawServers = prefs.cachedServers
                }

                val baseList = (if (rawServers.isNotEmpty()) rawServers else prefs.cachedServers).distinctBy { it.id }
                val updatedServers = if (baseList.isNotEmpty()) {
                    XhttpConfigModifier.modifyAll(baseList, prefs.downloadSettings).distinctBy { it.id }
                } else {
                    _uiState.value.servers
                }

                // If user has already made a selection in memory, respect it!
                val currentSelectedId = _uiState.value.selectedServer?.id ?: prefs.selectedServerId
                val updatedSelected = updatedServers.firstOrNull { it.id == currentSelectedId }
                    ?: updatedServers.firstOrNull()

                _uiState.value = _uiState.value.copy(
                    language = prefs.language,
                    themeMode = prefs.themeMode,
                    downloadSettings = prefs.downloadSettings,
                    servers = updatedServers,
                    selectedServer = updatedSelected,
                    hasSubscription = prefs.subscriptionUrl.isNotBlank(),
                    isInitialized = true,
                    perAppBypassEnabled = prefs.perAppBypassEnabled,
                    bypassedPackages = prefs.bypassedPackages
                )
                val vState = _uiState.value.vpnState
                if (vState is VpnState.Disconnected || vState is VpnState.Error) {
                    VpnTunnelManager.setPerAppBypass(prefs.perAppBypassEnabled, prefs.bypassedPackages)
                }

                // 2. Fetch or refresh from network ONLY ONCE on launch (prevents infinite loop & selection overriding)
                if (prefs.subscriptionUrl.isNotBlank() && !hasDoneInitialRefresh) {
                    hasDoneInitialRefresh = true
                    if (isOnline()) {
                        refreshSubscription(prefs.subscriptionUrl, prefs.selectedServerId, isSilent = updatedServers.isNotEmpty())
                    }
                }
            }
        }
    }

    private fun observeVpnState() {
        viewModelScope.launch {
            VpnTunnelManager.vpnState.collect { state ->
                _uiState.value = _uiState.value.copy(vpnState = state)
                when (state) {
                    is VpnState.Connected -> {
                        TrafficMonitorRepository.startMonitoring(viewModelScope, state.connectedAtMillis)
                        heartbeatJob?.cancel()
                        heartbeatJob = viewModelScope.launch {
                            if (isAppInForeground) {
                                panelClient.sendHeartbeat("connected")
                            }
                            while (true) {
                                kotlinx.coroutines.delay(300_000L)
                                if (isAppInForeground) {
                                    panelClient.sendHeartbeat("connected")
                                }
                            }
                        }
                    }
                    is VpnState.Connecting, is VpnState.Reconnecting -> {
                        heartbeatJob?.cancel()
                        viewModelScope.launch { panelClient.sendHeartbeat("connecting") }
                    }
                    is VpnState.Disconnected -> {
                        heartbeatJob?.cancel()
                        TrafficMonitorRepository.stopMonitoring()
                        viewModelScope.launch { panelClient.sendHeartbeat("disconnected") }
                    }
                    is VpnState.Error -> {
                        heartbeatJob?.cancel()
                        TrafficMonitorRepository.stopMonitoring()
                        viewModelScope.launch {
                            panelClient.sendHeartbeat("disconnected")
                            if (AppSettingsDataStore.isTelemetryEnabled(getApplication())) {
                                panelClient.sendDebugLog(
                                    category = "xray_handshake",
                                    severity = "error",
                                    errorCode = "ERR_VPN_STATE",
                                    rawMessage = state.message
                                )
                            }
                        }
                    }
                    else -> {}
                }
            }
        }
        viewModelScope.launch {
            VpnTunnelManager.isIpv6Supported.collect { supported ->
                _uiState.value = _uiState.value.copy(ipv6Protected = supported)
            }
        }
    }

    private fun observeTrafficStats() {
        viewModelScope.launch {
            TrafficMonitorRepository.trafficStats.collect { stats ->
                _uiState.value = _uiState.value.copy(trafficStats = stats)
            }
        }
    }

    fun loadSubscription(urlOrToken: String, preferredServerId: String? = null) {
        refreshSubscription(urlOrToken, preferredServerId, isSilent = false)
    }

    private fun refreshSubscription(urlOrToken: String, preferredServerId: String? = null, isSilent: Boolean = false) {
        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            val hasExistingServers = _uiState.value.servers.isNotEmpty()
            // Only show full-screen loading spinner if there are no existing servers to show and not silent
            if (!hasExistingServers && !isSilent) {
                _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            }

            val installId = panelClient.getOrCreateInstallationId()
            val fpHash = panelClient.getDeviceFingerprintHash()
            val devModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()
            val osVer = android.os.Build.VERSION.RELEASE

            var effectiveInput = urlOrToken
            var result = fetcher.fetch(
                urlOrToken,
                installId = installId,
                deviceFingerprint = fpHash,
                deviceModel = devModel,
                osVersion = osVer
            )
            if (result.isFailure && result.exceptionOrNull() !is SubscriptionParserException.ServerMessageException) {
                val primaryUrl = com.tunnix.core.models.SubscriptionDomainRules.normalizeAndValidate(urlOrToken).getOrNull()
                val fallbackUrl = com.tunnix.core.models.SubscriptionDomainRules.buildDefaultSubUrl(urlOrToken)
                if (fallbackUrl != null && fallbackUrl != primaryUrl) {
                    val fallbackResult = fetcher.fetch(
                        fallbackUrl,
                        installId = installId,
                        deviceFingerprint = fpHash,
                        deviceModel = devModel,
                        osVersion = osVer
                    )
                    if (fallbackResult.isSuccess) {
                        result = fallbackResult
                        effectiveInput = fallbackUrl
                    }
                }
            }
            if (result.isSuccess) {
                val fetchedServers = result.getOrThrow().distinctBy { it.id }
                if (fetchedServers.isNotEmpty()) {
                    rawServers = fetchedServers
                    // Persist valid server list into local cache securely
                    var storageError: String? = null
                    try {
                        dataStore.saveCachedServers(fetchedServers)
                    } catch (_: SecurityException) {
                        storageError = "اطلاعات امن ذخیره نشد؛ بعد از بستن برنامه باید دوباره لینک را وارد کنید."
                    }

                    val currentConfig = _uiState.value.downloadSettings
                    val modifiedServers = XhttpConfigModifier.modifyAll(fetchedServers, currentConfig).distinctBy { it.id }

                    // PRESERVE CURRENT USER SELECTION:
                    // If the user selected a server, keep that selection active!
                    val currentlySelectedId = _uiState.value.selectedServer?.id ?: preferredServerId
                    val selected = modifiedServers.firstOrNull { it.id == currentlySelectedId }
                        ?: modifiedServers.firstOrNull()

                    try {
                        dataStore.saveSubscriptionUrl(effectiveInput)
                    } catch (_: SecurityException) {
                        storageError = "اطلاعات امن ذخیره نشد؛ بعد از بستن برنامه باید دوباره لینک را وارد کنید."
                    }

                    _uiState.value = _uiState.value.copy(
                        servers = modifiedServers,
                        selectedServer = selected,
                        isLoading = false,
                        errorMessage = storageError,
                        hasSubscription = true
                    )
                    selected?.let { dataStore.saveSelectedServerId(it.id) }
                } else {
                    val emptyMsg = if (_uiState.value.language == AppLanguage.PERSIAN) {
                        "سابسکریپشن خالی است یا سروری یافت نشد"
                    } else {
                        "Subscription is empty or contains no valid servers"
                    }
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        errorMessage = if (!hasExistingServers && !isSilent) emptyMsg else null
                    )
                }
            } else {
                val rawMsg = result.exceptionOrNull()?.message
                val errorMsg = sanitizeErrorMessage(rawMsg)
                // RESILIENT: Never wipe out existing servers on network failure!
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = if (!hasExistingServers && !isSilent) errorMsg else null
                )
            }
        }
    }

    private fun sanitizeErrorMessage(raw: String?): String {
        val isFa = _uiState.value.language == AppLanguage.PERSIAN
        val fallback = if (isFa) {
            "خطا در برقراری ارتباط با سرور. لطفاً مجدداً تلاش نمایید."
        } else {
            "Unable to connect to server. Please try again."
        }
        if (raw.isNullOrBlank()) return fallback
        var msg = raw
        if (msg.contains(" / ")) {
            val parts = msg.split(" / ", limit = 2)
            msg = if (isFa) parts[0] else parts.getOrElse(1) { parts[0] }
        }
        // Strip full URLs (http:// or https://...)
        msg = msg.replace(Regex("https?://[^\\s)\\]]+"), "")
        // Strip IP addresses with or without port
        msg = msg.replace(Regex("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}(?::\\d+)?\\b"), "")
        // Strip trailing or isolated null, redundant colons, brackets
        msg = msg.replace(": null", "").replace("null", "").replace("()", "")
        msg = msg.trim().trim(':', '-', ' ')
        if (msg.isBlank()) {
            return fallback
        }
        return msg
    }

    fun selectServer(server: ServerConfig) {
        _uiState.value = _uiState.value.copy(selectedServer = server)
        viewModelScope.launch {
            dataStore.saveSelectedServerId(server.id)
            val vpnState = _uiState.value.vpnState
            if (vpnState is VpnState.Connected || vpnState is VpnState.Connecting || vpnState is VpnState.Reconnecting) {
                val currentConfig = _uiState.value.downloadSettings
                val preparedServer = if (XhttpConfigModifier.isEligible(server, currentConfig)) {
                    XhttpConfigModifier.modify(server, currentConfig)
                } else {
                    server
                }
                VpnTunnelManager.startVpn(
                    getApplication(),
                    preparedServer,
                    _uiState.value.perAppBypassEnabled,
                    _uiState.value.bypassedPackages
                )
            }
        }
    }

    /**
     * Checks if VPN permission is needed. Returns Intent if needed, or null if already granted.
     */
    fun checkVpnPermission(context: Context): Intent? {
        return VpnService.prepare(context)
    }

    fun toggleConnection(context: Context) {
        val currentState = _uiState.value.vpnState
        val server = _uiState.value.selectedServer

        when (currentState) {
            is VpnState.Disconnected, is VpnState.Error -> {
                if (server != null) {
                    val currentConfig = _uiState.value.downloadSettings
                    CentralConfigRepository.updateConfig(currentConfig)
                    val preparedServer = if (XhttpConfigModifier.isEligible(server, currentConfig)) {
                        XhttpConfigModifier.modify(server, currentConfig)
                    } else {
                        server
                    }
                    VpnTunnelManager.startVpn(
                        context,
                        preparedServer,
                        _uiState.value.perAppBypassEnabled,
                        _uiState.value.bypassedPackages
                    )
                } else {
                    _uiState.value = _uiState.value.copy(errorMessage = "هیچ سروری انتخاب نشده است")
                }
            }
            is VpnState.Connected, is VpnState.Connecting, is VpnState.Reconnecting -> {
                VpnTunnelManager.stopVpn(context)
            }
        }
    }

    fun setPerAppBypassEnabled(enabled: Boolean) {
        val packages = _uiState.value.bypassedPackages
        _uiState.value = _uiState.value.copy(perAppBypassEnabled = enabled)
        viewModelScope.launch {
            dataStore.savePerAppBypassEnabled(enabled)
            applyPerAppBypassToTunnel(enabled, packages, forceRestartIfActive = true)
        }
    }

    fun toggleBypassedPackage(packageName: String) {
        val current = _uiState.value.bypassedPackages.toMutableSet()
        if (current.contains(packageName)) {
            current.remove(packageName)
        } else {
            current.add(packageName)
        }
        val updated = current.toSet()
        val enabled = _uiState.value.perAppBypassEnabled
        _uiState.value = _uiState.value.copy(bypassedPackages = updated)
        viewModelScope.launch {
            dataStore.saveBypassedPackages(updated)
            applyPerAppBypassToTunnel(enabled, updated, forceRestartIfActive = enabled)
        }
    }

    fun selectAllBypassedPackages(packages: Set<String>) {
        val updated = packages.toSet()
        val enabled = _uiState.value.perAppBypassEnabled
        _uiState.value = _uiState.value.copy(bypassedPackages = updated)
        viewModelScope.launch {
            dataStore.saveBypassedPackages(updated)
            applyPerAppBypassToTunnel(enabled, updated, forceRestartIfActive = enabled)
        }
    }

    fun clearBypassedPackages() {
        val enabled = _uiState.value.perAppBypassEnabled
        _uiState.value = _uiState.value.copy(bypassedPackages = emptySet())
        viewModelScope.launch {
            dataStore.saveBypassedPackages(emptySet())
            applyPerAppBypassToTunnel(enabled, emptySet(), forceRestartIfActive = enabled)
        }
    }

    private fun applyPerAppBypassToTunnel(
        enabled: Boolean,
        packages: Set<String>,
        forceRestartIfActive: Boolean
    ) {
        val vState = _uiState.value.vpnState
        val isVpnActive = vState is VpnState.Connected || vState is VpnState.Connecting || vState is VpnState.Reconnecting
        val server = _uiState.value.selectedServer
        if (isVpnActive && forceRestartIfActive && server != null) {
            val currentConfig = _uiState.value.downloadSettings
            val prepared = if (XhttpConfigModifier.isEligible(server, currentConfig)) {
                XhttpConfigModifier.modify(server, currentConfig)
            } else server
            // Do NOT call VpnTunnelManager.setPerAppBypass before startVpn,
            // so startVpn detects the rule change and restarts the TUN interface.
            VpnTunnelManager.startVpn(getApplication(), prepared, enabled, packages)
        } else {
            VpnTunnelManager.setPerAppBypass(enabled, packages)
        }
    }

    fun setKillSwitchEnabled(enabled: Boolean) {
        AppSettingsDataStore.setKillSwitchEnabled(getApplication(), enabled)
        VpnTunnelManager.killSwitchEnabled = enabled
        _uiState.value = _uiState.value.copy(killSwitchEnabled = enabled)
        if (!enabled && VpnTunnelManager.vpnState.value is VpnState.Error) {
            VpnTunnelManager.stopVpn(getApplication())
        }
    }

    fun changeLanguage(language: AppLanguage) {
        viewModelScope.launch {
            dataStore.saveLanguage(language)
        }
    }

    fun changeTheme(themeMode: ThemeMode) {
        viewModelScope.launch {
            dataStore.saveThemeMode(themeMode)
        }
    }

    fun saveDownloadSettings(config: DownloadSettingsConfig) {
        viewModelScope.launch {
            dataStore.saveDownloadSettings(config)
            CentralConfigRepository.updateConfig(config)
            // Re-apply modification to servers list starting from raw servers if available
            val baseServers = if (rawServers.isNotEmpty()) rawServers else _uiState.value.servers
            val updatedServers = XhttpConfigModifier.modifyAll(baseServers, config)
            val updatedSelected = updatedServers.firstOrNull { it.id == _uiState.value.selectedServer?.id }
                ?: updatedServers.firstOrNull()

            _uiState.value = _uiState.value.copy(
                servers = updatedServers,
                selectedServer = updatedSelected,
                downloadSettings = config
            )
        }
    }

    fun clearSubscription() {
        fetchJob?.cancel()
        hasDoneInitialRefresh = false
        // Update navigation state immediately so exit animation starts with zero disk-I/O lag
        _uiState.value = _uiState.value.copy(
            hasSubscription = false,
            errorMessage = null
        )
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val oldSub = runCatching { dataStore.preferencesFlow.first().subscriptionUrl }.getOrNull().orEmpty()
            dataStore.clearSubscription()
            VpnTunnelManager.stopVpn(getApplication())
            rawServers = emptyList()
            // Clear server list after screen slide-out settles so MainScreen doesn't flicker mid-transition
            kotlinx.coroutines.delay(260L)
            _uiState.value = _uiState.value.copy(
                servers = emptyList(),
                selectedServer = null
            )
            if (oldSub.isNotBlank()) {
                panelClient.releaseSubscription(oldSub)
            }
        }
    }

    fun checkForUpdates(silent: Boolean = false) {
        if (_uiState.value.updateState is UpdateState.Downloading) return
        if (!silent) {
            _uiState.value = _uiState.value.copy(updateState = UpdateState.Checking)
        }
        viewModelScope.launch {
            val shouldPrompt = { info: AppUpdateInfo ->
                if (!silent || info.isForced) {
                    true
                } else {
                    val lastPrompt = AppSettingsDataStore.getLastUpdatePromptTime(getApplication())
                    val lastVer = AppSettingsDataStore.getLastPromptedVersion(getApplication())
                    val sameVerWithinDay = lastVer == info.versionName &&
                        (System.currentTimeMillis() - lastPrompt < UPDATE_PROMPT_INTERVAL_MS)
                    !sameVerWithinDay
                }
            }

            val panelUpdate = panelClient.fetchLatestVersionFromPanel()
            if (panelUpdate != null) {
                hasCheckedUpdateInSession = true
                if (shouldPrompt(panelUpdate)) {
                    AppSettingsDataStore.setLastUpdatePromptTime(getApplication(), System.currentTimeMillis())
                    AppSettingsDataStore.setLastPromptedVersion(getApplication(), panelUpdate.versionName)
                    _uiState.value = _uiState.value.copy(updateState = UpdateState.Available(panelUpdate))
                }
                return@launch
            }

            val result = AppUpdater.checkLatestRelease(getApplication())
            result.onSuccess { info ->
                hasCheckedUpdateInSession = true
                if (info != null) {
                    if (shouldPrompt(info)) {
                        AppSettingsDataStore.setLastUpdatePromptTime(getApplication(), System.currentTimeMillis())
                        AppSettingsDataStore.setLastPromptedVersion(getApplication(), info.versionName)
                        _uiState.value = _uiState.value.copy(updateState = UpdateState.Available(info))
                    }
                } else if (!silent) {
                    _uiState.value = _uiState.value.copy(updateState = UpdateState.UpToDate)
                }
            }.onFailure { err ->
                if (!silent) {
                    val isFa = _uiState.value.language == AppLanguage.PERSIAN
                    val msg = if (isFa) {
                        "بررسی بروزرسانی ناموفق بود. اتصال اینترنت را بررسی کنید."
                    } else {
                        "Failed to check for updates: ${err.message ?: "Network error"}"
                    }
                    _uiState.value = _uiState.value.copy(updateState = UpdateState.Error(msg))
                }
            }
        }
    }

    fun dismissUpdateDialog() {
        _uiState.value = _uiState.value.copy(updateState = UpdateState.Idle)
    }

    override fun onCleared() {
        super.onCleared()
        try {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            networkCallback?.let { cm?.unregisterNetworkCallback(it) }
        } catch (_: Exception) {}
        networkCallback = null
    }
}
