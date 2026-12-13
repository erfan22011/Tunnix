package com.tunnix.app.service

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.tunnix.app.MainActivity
import com.tunnix.app.R
import com.tunnix.app.panel.TunnixPanelClient
import com.tunnix.core.models.AppLanguage
import com.tunnix.core.models.VpnState
import com.tunnix.modifier.CentralConfigRepository
import com.tunnix.modifier.XhttpConfigModifier
import com.tunnix.settings.AppSettingsDataStore
import com.tunnix.vpn.VpnTunnelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class TunnixTileService : TileService() {

    private val actionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listenScope: CoroutineScope? = null
    private var stateJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listenScope?.cancel()
        listenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        stateJob = listenScope?.launch {
            VpnTunnelManager.vpnState.collectLatest { state ->
                updateTileState(state)
            }
        }
    }

    override fun onStopListening() {
        super.onStopListening()
        stateJob?.cancel()
        stateJob = null
        listenScope?.cancel()
        listenScope = null
    }

    override fun onDestroy() {
        super.onDestroy()
        actionScope.cancel()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { handleTileClick() }
        } else {
            handleTileClick()
        }
    }

    private fun handleTileClick() {
        val currentState = VpnTunnelManager.vpnState.value

        when (currentState) {
            is VpnState.Connected, is VpnState.Connecting, is VpnState.Reconnecting -> {
                VpnTunnelManager.stopVpn(this)
            }
            is VpnState.Disconnected, is VpnState.Error -> {
                // 1. Check if VPN permission has been granted
                val vpnPrepareIntent = VpnService.prepare(this)
                if (vpnPrepareIntent != null) {
                    openMainActivity()
                    return
                }

                // 2. Enforce panel device revocation check and load cached settings in cold-started Tile process
                val panelClient = TunnixPanelClient(applicationContext)
                if (panelClient.accessState.value.isRevoked) {
                    openMainActivity()
                    return
                }
                VpnTunnelManager.killSwitchEnabled = AppSettingsDataStore.getKillSwitchEnabled(this)
                // Check if active server is already in memory
                val activeServer = VpnTunnelManager.getActiveServer()
                if (activeServer != null) {
                    val config = CentralConfigRepository.getConfig()
                    val prepared = if (XhttpConfigModifier.isEligible(activeServer, config)) {
                        XhttpConfigModifier.modify(activeServer, config)
                    } else activeServer
                    val bypassEnabled = AppSettingsDataStore.getCachedPerAppBypassEnabled(this)
                    val bypassPackages = AppSettingsDataStore.getCachedBypassedPackages(this)
                    VpnTunnelManager.startVpn(this, prepared, bypassEnabled, bypassPackages)
                    return
                }

                // 3. If no active server in memory, load from cached dataStore
                val hasSub = AppSettingsDataStore.getCachedHasSubscription(this)
                if (!hasSub) {
                    openMainActivity()
                    return
                }

                // Use actionScope so closing the QS shade does not cancel the startup coroutine
                actionScope.launch {
                    val ds = AppSettingsDataStore(applicationContext)
                    var targetServerFound = false
                    try {
                        val prefs = withContext(Dispatchers.IO) {
                            withTimeoutOrNull(1500) {
                                ds.preferencesFlow.first()
                            }
                        }

                        if (prefs != null) {
                            val targetServer = prefs.cachedServers.firstOrNull { it.id == prefs.selectedServerId }
                                ?: prefs.cachedServers.firstOrNull()

                            if (targetServer != null) {
                                val config = prefs.downloadSettings
                                CentralConfigRepository.updateConfig(config)
                                val prepared = if (XhttpConfigModifier.isEligible(targetServer, config)) {
                                    XhttpConfigModifier.modify(targetServer, config)
                                } else targetServer
                                withContext(Dispatchers.Main) {
                                    VpnTunnelManager.startVpn(
                                        this@TunnixTileService,
                                        prepared,
                                        prefs.perAppBypassEnabled,
                                        prefs.bypassedPackages
                                    )
                                }
                                targetServerFound = true
                            }
                        }
                    } catch (_: Throwable) {}

                    if (!targetServerFound) {
                        withContext(Dispatchers.Main) {
                            openMainActivity()
                        }
                    }
                }
            }
        }
    }

    private fun updateTileState(state: VpnState) {
        val tile = qsTile ?: return
        val isFa = AppSettingsDataStore.getCachedLanguage(this) == AppLanguage.PERSIAN

        when (state) {
            is VpnState.Connected -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = getString(R.string.app_name)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (isFa) "متصل" else "Connected"
                }
            }
            is VpnState.Connecting, is VpnState.Reconnecting -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = getString(R.string.app_name)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (isFa) "در حال اتصال..." else "Connecting..."
                }
            }
            is VpnState.Disconnected -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = getString(R.string.app_name)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (isFa) "قطع" else "Disconnected"
                }
            }
            is VpnState.Error -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = getString(R.string.app_name)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (isFa) "خطا در اتصال" else "Connection Error"
                }
            }
        }

        try {
            tile.icon = Icon.createWithResource(this, R.drawable.ic_quick_tile)
        } catch (_: Throwable) {}

        tile.updateTile()
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
