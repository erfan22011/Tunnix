package com.tunnix.vpn

import android.content.pm.PackageManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.tunnix.core.models.ServerConfig

object TunInterfaceBuilder {

    const val VPN_MTU = 1400
    const val VPN_IPV4_ADDRESS = "172.19.0.1"
    const val VPN_IPV4_PREFIX = 30
    const val VPN_IPV6_ADDRESS = "fdfe:dcba:9876::1"
    const val VPN_IPV6_PREFIX = 126

    const val PRIMARY_DNS = "1.1.1.1"
    const val SECONDARY_DNS = "8.8.8.8"
    const val PRIMARY_IPV6_DNS = "2606:4700:4700::1111"
    const val SECONDARY_IPV6_DNS = "2001:4860:4860::8888"

    /**
     * Builds and establishes the TUN interface for the VPN.
     * Prevents routing loops by excluding the app's own package.
     * Optionally bypasses selected applications (Split Tunneling - Exclude Mode).
     */
    fun establishTun(
        vpnService: VpnService,
        server: ServerConfig,
        perAppBypassEnabled: Boolean = false,
        bypassedPackages: Set<String> = emptySet()
    ): ParcelFileDescriptor? {
        val builder = vpnService.Builder()

        // 1. Session Name
        builder.setSession("Tunnix - ${server.name}")

        // 2. MTU
        builder.setMtu(VPN_MTU)

        // 3. IPv4 Configuration
        builder.addAddress(VPN_IPV4_ADDRESS, VPN_IPV4_PREFIX)
        builder.addRoute("0.0.0.0", 0)

        // 4. IPv6 Configuration (safe fallback: only marked supported if both address and route succeed)
        var ipv6Success = false
        try {
            builder.addAddress(VPN_IPV6_ADDRESS, VPN_IPV6_PREFIX)
            builder.addRoute("::", 0)
            ipv6Success = true
        } catch (e: Exception) {
            // Fallback: capture global unicast IPv6 (2000::/3) into TUN to prevent IPv6 leaks if ::/0 is rejected
            runCatching { builder.addRoute("2000::", 3) }
            android.util.Log.w(
                "TunInterfaceBuilder",
                "IPv6 TUN configuration failed on this device - IPv6 traffic may not be captured by TUN / هشدار: راه‌اندازی اینترفیس IPv6 ناموفق بود",
                e
            )
            ipv6Success = false
        }
        VpnTunnelManager.setIpv6Supported(ipv6Success)

        // 5. Secure Dual-Stack DNS (IPv4 + IPv6 when supported)
        builder.addDnsServer(PRIMARY_DNS)
        builder.addDnsServer(SECONDARY_DNS)
        if (ipv6Success) {
            try {
                builder.addDnsServer(PRIMARY_IPV6_DNS)
                builder.addDnsServer(SECONDARY_IPV6_DNS)
            } catch (_: Exception) {
                // Safe fallback: IPv4 DNS handles A/AAAA queries over tunnel
            }
        }

        // 6. Anti-Loopback: Exclude our own app from being captured by the TUN
        try {
            builder.addDisallowedApplication(vpnService.packageName)
        } catch (_: Exception) {
            // Ignored on legacy devices
        }

        // 6.1 Per-App Bypass (Split Tunneling - Exclude Mode)
        // Traffic of selected applications bypasses the VPN tunnel
        if (perAppBypassEnabled && bypassedPackages.isNotEmpty()) {
            for (pkg in bypassedPackages) {
                if (pkg.isNotBlank() && pkg != vpnService.packageName) {
                    try {
                        builder.addDisallowedApplication(pkg)
                    } catch (e: PackageManager.NameNotFoundException) {
                        // Safely skip uninstalled package
                    } catch (_: Exception) {
                        // Safely skip any unsupported or restricted packages
                    }
                }
            }
        }

        // 7. Blocking mode (Required by Go/Xray-core tun2socks loop)
        builder.setBlocking(true)

        return try {
            builder.establish()
        } catch (_: Exception) {
            null
        }
    }
}
