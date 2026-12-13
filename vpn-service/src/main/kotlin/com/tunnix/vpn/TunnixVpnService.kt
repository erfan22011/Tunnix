package com.tunnix.vpn

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.tunnix.core.models.ProtocolType
import com.tunnix.core.models.ServerConfig
import com.tunnix.core.models.VpnState
import com.tunnix.modifier.CentralConfigRepository
import com.tunnix.xray.XrayConfigGenerator
import com.tunnix.xray.XrayCoreController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class TunnixVpnService : VpnService() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private val serviceMutex = Mutex()

    @Volatile
    private var tunDescriptor: ParcelFileDescriptor? = null
    @Volatile
    private var activeServer: ServerConfig? = null
    @Volatile
    private var isTunnelActive: Boolean = false
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkRestartJob: Job? = null
    private var networkLossJob: Job? = null
    private var validationLossJob: Job? = null
    private var livenessJob: Job? = null
    @Volatile
    private var lostNetworkWhileConnected: Boolean = false
    @Volatile
    private var hasReceivedInitialAvailable: Boolean = false
    @Volatile
    private var activeNetworkHandle: Long? = null
    @Volatile
    private var lastValidated: Boolean? = null
    @Volatile
    private var lastLinkSignature: String? = null
    @Volatile
    private var networkRestartAttempt: Int = 0
    @Volatile
    private var callbackRegisteredAtMs: Long = 0L
    @Volatile
    private var hadValidationLoss: Boolean = false

    private var transitionJob: Job? = null
    private var lastStartId: Int = 0

    override fun onCreate() {
        super.onCreate()
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        VpnTunnelManager.stopServiceCallback = { stopTunnel() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        VpnTunnelManager.killSwitchEnabled = getSharedPreferences("tunnix_fast_cache", Context.MODE_PRIVATE)
            .getBoolean("fast_cached_kill_switch_enabled", VpnTunnelManager.killSwitchEnabled)
        val action = intent?.action ?: return START_NOT_STICKY

        when (action) {
            VpnTunnelManager.ACTION_START -> {
                @Suppress("DEPRECATION")
                val server = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getSerializableExtra(VpnTunnelManager.EXTRA_SERVER, ServerConfig::class.java)
                } else {
                    intent.getSerializableExtra(VpnTunnelManager.EXTRA_SERVER) as? ServerConfig
                }

                if (server != null) {
                    val bypassEnabled = intent.getBooleanExtra(VpnTunnelManager.EXTRA_BYPASS_ENABLED, false)
                    val bypassPackages = intent.getStringArrayListExtra(VpnTunnelManager.EXTRA_BYPASS_PACKAGES)?.toSet() ?: emptySet()
                    startTunnel(server, bypassEnabled, bypassPackages)
                } else {
                    // Prevent ForegroundServiceDidNotStartInTimeException on Android 8+
                    val fallbackConfig = ServerConfig(
                        id = "error_fallback",
                        name = "Error",
                        address = "0.0.0.0",
                        port = 0,
                        protocol = ProtocolType.VLESS
                    )
                    val notification = VpnNotificationHelper.createNotification(
                        this,
                        fallbackConfig,
                        VpnState.Error("اطلاعات سرور نامعتبر است / Invalid server config")
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        startForeground(
                            VpnNotificationHelper.NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        )
                    } else {
                        startForeground(VpnNotificationHelper.NOTIFICATION_ID, notification)
                    }

                    val errState = VpnState.Error("اطلاعات سرور نامعتبر است / Invalid server config")
                    stopTunnel(targetError = errState, forStartId = startId)
                }
            }
            VpnTunnelManager.ACTION_STOP -> {
                if (!isTunnelActive && tunDescriptor == null) {
                    val notification = VpnNotificationHelper.createNotification(this, activeServer, VpnState.Disconnected)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        startForeground(
                            VpnNotificationHelper.NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        )
                    } else {
                        startForeground(VpnNotificationHelper.NOTIFICATION_ID, notification)
                    }
                }
                stopTunnel()
            }
        }

        return START_NOT_STICKY
    }

    override fun onRevoke() {
        super.onRevoke()
        // Operating system revoked VPN permission or another VPN established
        VpnNotificationHelper.showDisconnectedNotification(
            this,
            "دسترسی VPN توسط سیستم یا برنامه دیگر لغو شد / VPN permission revoked"
        )
        stopTunnel(targetError = null)
    }

    private fun startTunnel(
        server: ServerConfig,
        perAppBypassEnabled: Boolean = false,
        bypassedPackages: Set<String> = emptySet()
    ) {
        // Cancel any pending transition to prevent start/stop interleaving races
        transitionJob?.cancel()
        livenessJob?.cancel()
        livenessJob = null
        XrayCoreController.onUnexpectedShutdown = null
        unregisterNetworkCallback()
        isTunnelActive = true
        networkRestartAttempt = 0
        activeServer = server
        VpnTunnelManager.updateState(VpnState.Connecting)

        // 1. Start Foreground Notification immediately
        val notification = VpnNotificationHelper.createNotification(this, server, VpnState.Connecting)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                VpnNotificationHelper.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(VpnNotificationHelper.NOTIFICATION_ID, notification)
        }

        transitionJob = serviceScope.launch {
            serviceMutex.withLock {
                try {
                    // 2. Stop previous core; keep previous TUN open during server switch if Kill Switch is active
                    val previousTun = if (VpnTunnelManager.killSwitchEnabled) tunDescriptor else null
                    if (!VpnTunnelManager.killSwitchEnabled) {
                        closeTunSilently()
                    }
                    withContext(Dispatchers.IO) {
                        XrayCoreController.stop()
                    }

                    // 3. Register native core crash / shutdown listener
                    XrayCoreController.onUnexpectedShutdown = {
                        serviceScope.launch(Dispatchers.Main) {
                            if (isTunnelActive && !lostNetworkWhileConnected &&
                                (tunDescriptor != null || VpnTunnelManager.vpnState.value is VpnState.Connected)
                            ) {
                                handleError("هسته پروکسی به صورت غیرمنتظره متوقف شد / Proxy core terminated unexpectedly")
                            }
                        }
                    }

                    // 4. Establish virtual TUN interface on IO dispatcher so Connect UI animation stays smooth
                    val newTun = withContext(Dispatchers.IO) {
                        TunInterfaceBuilder.establishTun(
                            this@TunnixVpnService,
                            server,
                            perAppBypassEnabled,
                            bypassedPackages
                        )
                    }
                    if (newTun == null) {
                        handleError("سیستم‌عامل اجازه ایجاد اینترفیس VPN را نداد / System denied TUN establishment")
                        return@withLock
                    }
                    tunDescriptor = newTun
                    if (previousTun != null && previousTun != newTun) {
                        runCatching { previousTun.close() }
                    }
                    // Bind underlying network before starting core so sockets route over active physical network
                    runCatching {
                        val activeNet = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            connectivityManager?.activeNetwork
                        } else null
                        if (activeNet != null && !isVpnNetwork(activeNet)) {
                            setUnderlyingNetworks(arrayOf(activeNet))
                        }
                    }
                    val coreTunFd = newTun.fd

                    // 5. Initialize Xray environment & generate JSON config on IO dispatcher
                    val configJson = withContext(Dispatchers.IO) {
                        XrayCoreController.initEnvironment(filesDir)
                        val dlConfig = CentralConfigRepository.getConfig()
                        XrayConfigGenerator.generate(server, customDownloadSettings = dlConfig)
                    }

                    // 6. Start native Xray-core loop bound to duplicated TUN fd
                    val startResult = XrayCoreController.start(configJson, coreTunFd)
                    if (startResult.isFailure) {
                        val err = startResult.exceptionOrNull()?.message ?: "خطا در استارت هسته پروکسی"
                        handleError(err)
                        return@withLock
                    }

                    // 7. Register network listener & liveness monitor
                    registerNetworkCallback()
                    startLivenessMonitor(server)

                    // 8. Update connected state
                    VpnTunnelManager.updateState(VpnState.Connected(server.displayName))
                    val connectedNotification = VpnNotificationHelper.createNotification(
                        this@TunnixVpnService,
                        server,
                        VpnState.Connected(server.displayName)
                    )
                    val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    notificationManager.notify(VpnNotificationHelper.NOTIFICATION_ID, connectedNotification)

                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    handleError(e.message ?: "خطای پیش‌بینی نشده در برقراری تونل / Unexpected tunnel failure", e)
                } finally {
                    // If coroutine was cancelled before completing successfully, clean up opened resources
                    // unless Kill Switch is active and holding the TUN interface closed-fail
                    if (!isActive && !VpnTunnelManager.killSwitchEnabled) {
                        withContext(NonCancellable) {
                            closeTunSilently()
                            withContext(Dispatchers.IO) {
                                XrayCoreController.stop()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun stopTunnel(targetError: VpnState.Error? = null, forStartId: Int? = null) {
        isTunnelActive = false
        transitionJob?.cancel()
        livenessJob?.cancel()
        livenessJob = null
        unregisterNetworkCallback()
        XrayCoreController.onUnexpectedShutdown = null

        val stopId = forStartId ?: lastStartId

        transitionJob = serviceScope.launch {
            withContext(NonCancellable) {
                serviceMutex.withLock {
                    val keepTunForKillSwitch = shouldKeepTunForKillSwitch(
                        targetError,
                        VpnTunnelManager.killSwitchEnabled
                    )
                    try {
                        if (!keepTunForKillSwitch) {
                            closeTunSilently()
                            activeServer = null
                        }
                        withContext(Dispatchers.IO) {
                            XrayCoreController.stop()
                        }
                    } finally {
                        if (shouldFinalizeStop(stopId, lastStartId)) {
                            if (targetError != null) {
                                VpnTunnelManager.updateState(targetError)
                            } else {
                                VpnTunnelManager.updateState(VpnState.Disconnected)
                            }

                            if (keepTunForKillSwitch) {
                                val errState = targetError ?: VpnState.Disconnected
                                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
                                nm?.notify(
                                    VpnNotificationHelper.NOTIFICATION_ID,
                                    VpnNotificationHelper.createNotification(this@TunnixVpnService, activeServer, errState)
                                )
                            } else {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                                    stopForeground(STOP_FOREGROUND_REMOVE)
                                } else {
                                    @Suppress("DEPRECATION")
                                    stopForeground(true)
                                }
                                stopSelf(stopId)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun closeTunSilently() {
        try {
            tunDescriptor?.close()
        } catch (_: Exception) {}
        tunDescriptor = null
    }

    private fun handleError(message: String, cause: Throwable? = null) {
        val state = VpnTunnelManager.vpnState.value
        val wasConnected = isTunnelActive || tunDescriptor != null ||
            state is VpnState.Connected || state is VpnState.Connecting || state is VpnState.Reconnecting
        val ipOrDomainRegex = "(?:\\d{1,3}(?:\\.\\d{1,3}){3}|(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,})(?::\\d+)?"
        val sanitized = message.replace(Regex(ipOrDomainRegex), "[server]")
        val errState = VpnState.Error(sanitized, cause)
        if (wasConnected) {
            VpnNotificationHelper.showDisconnectedNotification(this, sanitized)
        }
        stopTunnel(targetError = errState)
    }

    private fun getNetworkHandleCompat(network: Network): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) network.networkHandle else network.hashCode().toLong()
    }

    private fun buildLinkSignature(lp: LinkProperties): String {
        val addrs = lp.linkAddresses.map { it.toString() }.sorted().joinToString(",")
        val dns = lp.dnsServers.map { it.hostAddress.orEmpty() }.sorted().joinToString(",")
        return "${lp.interfaceName.orEmpty()}|$addrs|$dns"
    }

    private fun isVpnNetwork(network: Network, caps: NetworkCapabilities? = null): Boolean {
        val resolved = caps ?: connectivityManager?.getNetworkCapabilities(network)
        return resolved?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    private fun registerNetworkCallback() {
        unregisterNetworkCallback()
        lostNetworkWhileConnected = false
        hasReceivedInitialAvailable = false
        hadValidationLoss = false
        activeNetworkHandle = null
        lastValidated = null
        lastLinkSignature = null
        networkLossJob?.cancel()
        networkLossJob = null
        validationLossJob?.cancel()
        validationLossJob = null
        callbackRegisteredAtMs = android.os.SystemClock.elapsedRealtime()

        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                serviceScope.launch(Dispatchers.Main) {
                    if (!isTunnelActive || isVpnNetwork(network)) return@launch
                    networkLossJob?.cancel()
                    networkLossJob = null
                    validationLossJob?.cancel()
                    validationLossJob = null
                    runCatching { setUnderlyingNetworks(arrayOf(network)) }

                    val handle = getNetworkHandleCompat(network)
                    val prevHandle = activeNetworkHandle
                    activeNetworkHandle = handle
                    lastValidated = connectivityManager?.getNetworkCapabilities(network)
                        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    lastLinkSignature = connectivityManager?.getLinkProperties(network)
                        ?.let { buildLinkSignature(it) }

                    if (!hasReceivedInitialAvailable) {
                        hasReceivedInitialAvailable = true
                        lostNetworkWhileConnected = false
                        hadValidationLoss = false
                        return@launch
                    }

                    val needsCoreRestart = shouldRestartCoreOnAvailable(
                        hasReceivedInitialAvailable = true,
                        lostNetworkWhileConnected = lostNetworkWhileConnected,
                        prevHandle = prevHandle,
                        newHandle = handle
                    )
                    lostNetworkWhileConnected = false
                    hadValidationLoss = false

                    val current = activeServer
                    if (current != null && needsCoreRestart && tunDescriptor != null) {
                        scheduleCoreRestartOnNetworkChange(current)
                    } else if (current != null && VpnTunnelManager.vpnState.value is VpnState.Reconnecting) {
                        VpnTunnelManager.updateState(VpnState.Connected(current.displayName))
                    }
                }
            }

            override fun onLost(network: Network) {
                serviceScope.launch(Dispatchers.Main) {
                    if (!isTunnelActive || isVpnNetwork(network)) return@launch
                    val handle = getNetworkHandleCompat(network)
                    val currentHandle = activeNetworkHandle
                    if (currentHandle == null || handle != currentHandle) {
                        return@launch // Ignore loss of an uninitialized, old, or replaced network
                    }
                    lostNetworkWhileConnected = true
                    lastValidated = false
                    validationLossJob?.cancel()
                    validationLossJob = null
                    networkLossJob?.cancel()
                    networkLossJob = serviceScope.launch {
                        delay(NETWORK_LOSS_DEBOUNCE_MS)
                        if (!isTunnelActive || !lostNetworkWhileConnected) return@launch
                        hadValidationLoss = true
                        runCatching { setUnderlyingNetworks(null) }
                        VpnTunnelManager.updateState(VpnState.Reconnecting)
                    }
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                serviceScope.launch(Dispatchers.Main) {
                    if (!isTunnelActive || isVpnNetwork(network, networkCapabilities)) return@launch
                    val handle = getNetworkHandleCompat(network)
                    val currentHandle = activeNetworkHandle
                    if (currentHandle == null || handle != currentHandle) return@launch

                    val validated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    val prevValidated = lastValidated
                    lastValidated = validated
                    val current = activeServer ?: return@launch

                    if (prevValidated == true && !validated) {
                        val elapsed = android.os.SystemClock.elapsedRealtime() - callbackRegisteredAtMs
                        if (shouldIgnoreInitialCapabilityChurn(elapsed)) {
                            return@launch
                        }
                        validationLossJob?.cancel()
                        validationLossJob = serviceScope.launch {
                            delay(VALIDATION_LOSS_DEBOUNCE_MS)
                            if (!isTunnelActive || lastValidated != false || lostNetworkWhileConnected) {
                                return@launch
                            }
                            val localSocksAlive = withContext(Dispatchers.IO) {
                                XrayCoreController.probeLocalSocksAlive()
                            }
                            if (shouldEnterReconnectingOnValidationLoss(
                                    isTunnelActive = isTunnelActive,
                                    lastValidated = lastValidated,
                                    lostNetworkWhileConnected = lostNetworkWhileConnected,
                                    localSocksAlive = localSocksAlive
                                )
                            ) {
                                hadValidationLoss = true
                                VpnTunnelManager.updateState(VpnState.Reconnecting)
                            }
                        }
                    } else if (validated) {
                        validationLossJob?.cancel()
                        validationLossJob = null
                        runCatching { setUnderlyingNetworks(arrayOf(network)) }
                        if (hadValidationLoss && tunDescriptor != null) {
                            hadValidationLoss = false
                            scheduleCoreRestartOnNetworkChange(current)
                        }
                    }
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                serviceScope.launch(Dispatchers.Main) {
                    if (!isTunnelActive || isVpnNetwork(network)) return@launch
                    val handle = getNetworkHandleCompat(network)
                    val currentHandle = activeNetworkHandle
                    if (currentHandle == null || handle != currentHandle) return@launch

                    val sig = buildLinkSignature(linkProperties)
                    val prevSig = lastLinkSignature
                    lastLinkSignature = sig
                    val elapsed = android.os.SystemClock.elapsedRealtime() - callbackRegisteredAtMs
                    if (shouldIgnoreInitialCapabilityChurn(elapsed)) {
                        return@launch
                    }
                    val current = activeServer ?: return@launch
                    if (prevSig != null && prevSig != sig && tunDescriptor != null) {
                        val localSocksAlive = withContext(Dispatchers.IO) {
                            XrayCoreController.probeLocalSocksAlive()
                        }
                        if (!localSocksAlive) {
                            scheduleCoreRestartOnNetworkChange(current)
                        }
                    }
                }
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                // Tracks only the active default network: seamlessly handles Wi-Fi <-> Cellular switches
                connectivityManager?.registerDefaultNetworkCallback(networkCallback!!)
            } else {
                val builder = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                connectivityManager?.registerNetworkCallback(builder.build(), networkCallback!!)
            }
        } catch (_: Exception) {}
    }

    private fun scheduleCoreRestartOnNetworkChange(server: ServerConfig) {
        if (!isTunnelActive) return
        networkRestartJob?.cancel()
        val attempt = networkRestartAttempt.coerceAtMost(4)
        networkRestartAttempt = (networkRestartAttempt + 1).coerceAtMost(6)
        val backoffMs = minOf(350L * (1 shl attempt), 5000L)

        networkRestartJob = serviceScope.launch {
            delay(backoffMs)
            serviceMutex.withLock {
                if (!isTunnelActive || activeServer?.id != server.id) return@withLock
                val pfd = tunDescriptor ?: return@withLock
                VpnTunnelManager.updateState(VpnState.Reconnecting)
                withContext(Dispatchers.IO) {
                    XrayCoreController.stop()
                }
                val dupFd = pfd.fd
                val configJson = withContext(Dispatchers.IO) {
                    XrayCoreController.initEnvironment(filesDir)
                    val dlConfig = CentralConfigRepository.getConfig()
                    XrayConfigGenerator.generate(server, customDownloadSettings = dlConfig)
                }
                val restartRes = XrayCoreController.start(configJson, dupFd)
                if (restartRes.isSuccess) {
                    networkRestartAttempt = 0
                    VpnTunnelManager.updateState(VpnState.Connected(server.displayName))
                } else {
                    val err = restartRes.exceptionOrNull()?.message ?: "خطا در اتصال مجدد هسته"
                    handleError(err)
                }
            }
        }
    }

    private fun startLivenessMonitor(server: ServerConfig) {
        livenessJob?.cancel()
        livenessJob = serviceScope.launch {
            delay(15_000L)
            while (isActive && isTunnelActive && activeServer?.id == server.id) {
                if (VpnTunnelManager.vpnState.value is VpnState.Connected && !lostNetworkWhileConnected) {
                    val alive = XrayCoreController.probeLocalSocksAlive()
                    if (!alive && isTunnelActive && activeServer?.id == server.id) {
                        scheduleCoreRestartOnNetworkChange(server)
                    }
                }
                delay(30_000L)
            }
        }
    }

    private fun unregisterNetworkCallback() {
        networkRestartJob?.cancel()
        networkRestartJob = null
        networkLossJob?.cancel()
        networkLossJob = null
        validationLossJob?.cancel()
        validationLossJob = null
        try {
            networkCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        } catch (_: Exception) {}
        networkCallback = null
    }

    override fun onDestroy() {
        super.onDestroy()
        VpnTunnelManager.stopServiceCallback = null
        isTunnelActive = false
        val wasConnected = tunDescriptor != null || VpnTunnelManager.vpnState.value is VpnState.Connected
        val isExplicitStop = VpnTunnelManager.vpnState.value is VpnState.Disconnected
        if (wasConnected && !isExplicitStop) {
            VpnNotificationHelper.showDisconnectedNotification(
                this,
                "اتصال تونل امن متوقف شد / Secure tunnel disconnected unexpectedly"
            )
        }
        transitionJob?.cancel()
        livenessJob?.cancel()
        livenessJob = null
        unregisterNetworkCallback()
        XrayCoreController.onUnexpectedShutdown = null
        closeTunSilently()
        try {
            XrayCoreController.stopSync()
        } catch (_: Exception) {}
        serviceScope.cancel()
    }

    companion object {
        internal const val STARTUP_CAPABILITY_GRACE_MS = 3000L
        internal const val VALIDATION_LOSS_DEBOUNCE_MS = 1800L
        internal const val NETWORK_LOSS_DEBOUNCE_MS = 1000L

        internal fun shouldRestartCoreOnAvailable(
            hasReceivedInitialAvailable: Boolean,
            lostNetworkWhileConnected: Boolean,
            prevHandle: Long?,
            newHandle: Long
        ): Boolean {
            if (!hasReceivedInitialAvailable) return false
            return lostNetworkWhileConnected || (prevHandle != null && prevHandle != newHandle)
        }

        internal fun shouldIgnoreInitialCapabilityChurn(elapsedSinceRegisteredMs: Long): Boolean {
            return elapsedSinceRegisteredMs < STARTUP_CAPABILITY_GRACE_MS
        }

        internal fun shouldEnterReconnectingOnValidationLoss(
            isTunnelActive: Boolean,
            lastValidated: Boolean?,
            lostNetworkWhileConnected: Boolean,
            localSocksAlive: Boolean
        ): Boolean {
            return isTunnelActive &&
                lastValidated == false &&
                !lostNetworkWhileConnected &&
                !localSocksAlive
        }

        internal fun shouldFinalizeStop(stopId: Int, currentLastStartId: Int): Boolean {
            return stopId == currentLastStartId
        }

        internal fun shouldKeepTunForKillSwitch(
            targetError: VpnState.Error?,
            killSwitchEnabled: Boolean
        ): Boolean {
            return targetError != null && killSwitchEnabled
        }
    }
}
