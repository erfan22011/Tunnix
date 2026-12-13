package com.tunnix.vpn

import com.tunnix.core.models.VpnState
import org.junit.Assert.*
import org.junit.Test

class VpnTunnelManagerTest {

    @Test
    fun `test initial state is Disconnected`() {
        VpnTunnelManager.updateState(VpnState.Disconnected)
        assertEquals(VpnState.Disconnected, VpnTunnelManager.vpnState.value)
    }

    @Test
    fun `test state transitions`() {
        VpnTunnelManager.updateState(VpnState.Connecting)
        assertEquals(VpnState.Connecting, VpnTunnelManager.vpnState.value)

        val connectedState = VpnState.Connected("Swiss-1")
        VpnTunnelManager.updateState(connectedState)
        assertEquals(connectedState, VpnTunnelManager.vpnState.value)

        VpnTunnelManager.updateState(VpnState.Reconnecting)
        assertEquals(VpnState.Reconnecting, VpnTunnelManager.vpnState.value)

        val errorState = VpnState.Error("Network failure")
        VpnTunnelManager.updateState(errorState)
        assertEquals(errorState, VpnTunnelManager.vpnState.value)

        VpnTunnelManager.updateState(VpnState.Disconnected)
        assertEquals(VpnState.Disconnected, VpnTunnelManager.vpnState.value)
    }

    @Test
    fun `test tun interface constants`() {
        assertEquals(1400, TunInterfaceBuilder.VPN_MTU)
        assertEquals("172.19.0.1", TunInterfaceBuilder.VPN_IPV4_ADDRESS)
        assertEquals(30, TunInterfaceBuilder.VPN_IPV4_PREFIX)
        assertEquals("1.1.1.1", TunInterfaceBuilder.PRIMARY_DNS)
        assertEquals("8.8.8.8", TunInterfaceBuilder.SECONDARY_DNS)
    }

    @Test
    fun `test ipv6 supported state tracking and auto reset`() {
        VpnTunnelManager.updateState(VpnState.Disconnected)
        assertNull(VpnTunnelManager.isIpv6Supported.value)

        // Simulated TUN creation with IPv6 failure
        VpnTunnelManager.setIpv6Supported(false)
        assertEquals(false, VpnTunnelManager.isIpv6Supported.value)

        // Connected state preserves status
        VpnTunnelManager.updateState(VpnState.Connected("TestServer"))
        assertEquals(false, VpnTunnelManager.isIpv6Supported.value)

        // Disconnecting resets status to null so it never leaks or flashes
        VpnTunnelManager.updateState(VpnState.Disconnected)
        assertNull(VpnTunnelManager.isIpv6Supported.value)

        // Simulated TUN creation with IPv6 success
        VpnTunnelManager.setIpv6Supported(true)
        assertEquals(true, VpnTunnelManager.isIpv6Supported.value)

        // Error state also resets status to null
        VpnTunnelManager.updateState(VpnState.Error("Crash"))
        assertNull(VpnTunnelManager.isIpv6Supported.value)
    }

    @Test
    fun `test rapid stop start race guard finalizes only matching startId`() {
        assertTrue(TunnixVpnService.shouldFinalizeStop(stopId = 5, currentLastStartId = 5))
        assertFalse(TunnixVpnService.shouldFinalizeStop(stopId = 4, currentLastStartId = 5))
    }

    @Test
    fun `test kill switch keeps TUN open only on error when enabled`() {
        val err = VpnState.Error("Core crash")
        assertFalse(TunnixVpnService.shouldKeepTunForKillSwitch(err, killSwitchEnabled = false))
        assertFalse(TunnixVpnService.shouldKeepTunForKillSwitch(null, killSwitchEnabled = true))
        assertTrue(TunnixVpnService.shouldKeepTunForKillSwitch(err, killSwitchEnabled = true))
    }

    @Test
    fun `test startup capability churn is ignored during grace window`() {
        assertTrue(TunnixVpnService.shouldIgnoreInitialCapabilityChurn(0L))
        assertTrue(TunnixVpnService.shouldIgnoreInitialCapabilityChurn(1500L))
        assertTrue(TunnixVpnService.shouldIgnoreInitialCapabilityChurn(2999L))
        assertFalse(TunnixVpnService.shouldIgnoreInitialCapabilityChurn(3000L))
        assertFalse(TunnixVpnService.shouldIgnoreInitialCapabilityChurn(10_000L))
    }

    @Test
    fun `test validation loss enters reconnecting only when tunnel is stalled`() {
        // Tunnel still alive (e.g. filtered network validation probe hiccup) -> do not flicker
        assertFalse(
            TunnixVpnService.shouldEnterReconnectingOnValidationLoss(
                isTunnelActive = true,
                lastValidated = false,
                lostNetworkWhileConnected = false,
                localSocksAlive = true
            )
        )
        // Validation already recovered -> do not flicker
        assertFalse(
            TunnixVpnService.shouldEnterReconnectingOnValidationLoss(
                isTunnelActive = true,
                lastValidated = true,
                lostNetworkWhileConnected = false,
                localSocksAlive = false
            )
        )
        // Tunnel inactive -> do not enter reconnecting
        assertFalse(
            TunnixVpnService.shouldEnterReconnectingOnValidationLoss(
                isTunnelActive = false,
                lastValidated = false,
                lostNetworkWhileConnected = false,
                localSocksAlive = false
            )
        )
        // Already handled by onLost -> do not duplicate
        assertFalse(
            TunnixVpnService.shouldEnterReconnectingOnValidationLoss(
                isTunnelActive = true,
                lastValidated = false,
                lostNetworkWhileConnected = true,
                localSocksAlive = false
            )
        )
        // Tunnel active, validation lost, and local SOCKS dead -> enter reconnecting
        assertTrue(
            TunnixVpnService.shouldEnterReconnectingOnValidationLoss(
                isTunnelActive = true,
                lastValidated = false,
                lostNetworkWhileConnected = false,
                localSocksAlive = false
            )
        )
    }

    @Test
    fun `test initial onAvailable never restarts core even when handle differs`() {
        assertFalse(
            TunnixVpnService.shouldRestartCoreOnAvailable(
                hasReceivedInitialAvailable = false,
                lostNetworkWhileConnected = false,
                prevHandle = 100L,
                newHandle = 200L
            )
        )
        assertFalse(
            TunnixVpnService.shouldRestartCoreOnAvailable(
                hasReceivedInitialAvailable = true,
                lostNetworkWhileConnected = false,
                prevHandle = 100L,
                newHandle = 100L
            )
        )
        assertTrue(
            TunnixVpnService.shouldRestartCoreOnAvailable(
                hasReceivedInitialAvailable = true,
                lostNetworkWhileConnected = false,
                prevHandle = 100L,
                newHandle = 200L
            )
        )
        assertTrue(
            TunnixVpnService.shouldRestartCoreOnAvailable(
                hasReceivedInitialAvailable = true,
                lostNetworkWhileConnected = true,
                prevHandle = 100L,
                newHandle = 100L
            )
        )
    }
}
