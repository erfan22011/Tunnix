package com.tunnix.xray

import com.google.gson.JsonParser
import com.tunnix.core.models.DownloadSettingsConfig
import com.tunnix.core.models.DownloadTlsSettings
import com.tunnix.core.models.DownloadXhttpSettings
import com.tunnix.core.models.NetworkType
import com.tunnix.core.models.ProtocolType
import com.tunnix.core.models.RemoteBypassDomainsHolder
import com.tunnix.core.models.RemoteRoutingConfig
import com.tunnix.core.models.RemoteRoutingHolder
import com.tunnix.core.models.RemoteRoutingRule
import com.tunnix.core.models.ServerConfig
import org.junit.Assert.*
import org.junit.Test

class XrayConfigGeneratorTest {

    @Test
    fun `test generating full Xray JSON for VLESS XHTTP with asymmetric downloadSettings`() {
        val downloadConfig = DownloadSettingsConfig(
            address = "2053ipapp.genus.ir",
            port = 2053,
            network = "xhttp",
            security = "tls",
            tlsSettings = DownloadTlsSettings(
                serverName = "2053ovapp.genus.ir",
                alpn = listOf("h2"),
                fingerprint = "chrome"
            ),
            xhttpSettings = DownloadXhttpSettings(
                host = "2053ovapp.genus.ir",
                path = "/xhttp"
            ),
            xPaddingBytes = "100-1000",
            mode = "stream-up"
        )

        val server = ServerConfig(
            id = "server-1",
            name = "DIRECT-CDN-Cdn",
            address = "ovv.pelqexa.ir",
            port = 2053,
            protocol = ProtocolType.VLESS,
            network = NetworkType.XHTTP,
            security = "tls",
            uuid = "00000000-0000-4000-8000-000000000001",
            sni = "ovv.genus.ir",
            host = "ovv.genus.ir",
            path = "/xhttp",
            alpn = "h2,http/1.1",
            fingerprint = "chrome",
            flow = "xtls-rprx-vision",
            encryption = "none",
            mode = "stream-up",
            downloadSettings = downloadConfig
        )

        val jsonString = XrayConfigGenerator.generate(server, customDownloadSettings = downloadConfig)
        assertNotNull(jsonString)

        val root = JsonParser.parseString(jsonString).asJsonObject
        assertTrue(root.has("inbounds"))
        assertTrue(root.has("outbounds"))
        assertTrue(root.has("dns"))
        assertTrue(root.has("routing"))
        assertTrue(root.has("policy"))
        assertTrue(root.has("stats"))

        // Inspect Proxy Outbound
        val outbounds = root.getAsJsonArray("outbounds")
        val proxy = outbounds.first { it.asJsonObject.get("tag").asString == "proxy" }.asJsonObject
        assertEquals("vless", proxy.get("protocol").asString)

        // StreamSettings
        val streamSettings = proxy.getAsJsonObject("streamSettings")
        assertEquals("xhttp", streamSettings.get("network").asString)
        assertEquals("tls", streamSettings.get("security").asString)

        // XHTTP Settings
        val xhttpSettings = streamSettings.getAsJsonObject("xhttpSettings")
        assertEquals("ovv.genus.ir", xhttpSettings.get("host").asString)
        assertEquals("/xhttp", xhttpSettings.get("path").asString)
        assertEquals("stream-up", xhttpSettings.get("mode").asString)
        assertEquals("100-1000", xhttpSettings.getAsJsonObject("extra").get("xPaddingBytes").asString)

        val extraDl = xhttpSettings.getAsJsonObject("extra").getAsJsonObject("downloadSettings")
        assertNotNull("downloadSettings must be inside extra for Xray-core", extraDl)
        assertEquals("2053ipapp.genus.ir", extraDl.get("address").asString)
        assertEquals(2053, extraDl.get("port").asInt)

        // Asymmetric DownloadSettings
        val dlSettings = streamSettings.getAsJsonObject("downloadSettings")
        assertNotNull("downloadSettings must be present in streamSettings", dlSettings)
        assertEquals("2053ipapp.genus.ir", dlSettings.get("address").asString)
        assertEquals(2053, dlSettings.get("port").asInt)
        assertEquals("xhttp", dlSettings.get("network").asString)
        assertEquals("tls", dlSettings.get("security").asString)
        assertEquals("2053ovapp.genus.ir", dlSettings.getAsJsonObject("tlsSettings").get("serverName").asString)
        assertEquals("2053ovapp.genus.ir", dlSettings.getAsJsonObject("xhttpSettings").get("host").asString)
        assertEquals("/xhttp", dlSettings.getAsJsonObject("xhttpSettings").get("path").asString)
    }

    @Test
    fun `test generating Shadowsocks configuration`() {
        val server = ServerConfig(
            id = "ss-1",
            name = "Shadowsocks Server",
            address = "ir.jorqino.ir",
            port = 443,
            protocol = ProtocolType.SHADOWSOCKS,
            network = NetworkType.TCP,
            security = "none",
            uuid = "dummy_ss_password_123",
            encryption = "chacha20-ietf-poly1305"
        )

        val jsonString = XrayConfigGenerator.generate(server)
        val root = JsonParser.parseString(jsonString).asJsonObject
        val outbounds = root.getAsJsonArray("outbounds")
        val proxy = outbounds.first { it.asJsonObject.get("tag").asString == "proxy" }.asJsonObject

        assertEquals("shadowsocks", proxy.get("protocol").asString)
        val serversArray = proxy.getAsJsonObject("settings").getAsJsonArray("servers")
        val s = serversArray[0].asJsonObject
        assertEquals("ir.jorqino.ir", s.get("address").asString)
        assertEquals(443, s.get("port").asInt)
        assertEquals("chacha20-ietf-poly1305", s.get("method").asString)
        assertEquals("dummy_ss_password_123", s.get("password").asString)
        assertTrue(!s.has("uot") || !s.get("uot").asBoolean)

        // When uot=true is explicitly requested, uot should be enabled
        val uotServer = server.copy(queryParams = mapOf("uot" to "true"))
        val uotRoot = JsonParser.parseString(XrayConfigGenerator.generate(uotServer)).asJsonObject
        val uotProxy = uotRoot.getAsJsonArray("outbounds").first { it.asJsonObject.get("tag").asString == "proxy" }.asJsonObject
        val uotNode = uotProxy.getAsJsonObject("settings").getAsJsonArray("servers")[0].asJsonObject
        assertTrue(uotNode.get("uot").asBoolean)
    }

    @Test
    fun `test generating VLESS TCP HTTP header configuration`() {
        val server = ServerConfig(
            id = "tcp-http-1",
            name = "TCP HTTP Server",
            address = "ir.jorqino.ir",
            port = 442,
            protocol = ProtocolType.VLESS,
            network = NetworkType.TCP,
            security = "tls",
            uuid = "00000000-0000-4000-8000-000000000002",
            host = "myket.ir",
            path = "/",
            queryParams = mapOf("headerType" to "http", "host" to "myket.ir")
        )

        val jsonString = XrayConfigGenerator.generate(server)
        val root = JsonParser.parseString(jsonString).asJsonObject
        val proxy = root.getAsJsonArray("outbounds").first { it.asJsonObject.get("tag").asString == "proxy" }.asJsonObject
        val streamSettings = proxy.getAsJsonObject("streamSettings")
        assertEquals("tcp", streamSettings.get("network").asString)
        assertTrue("Must contain tcpSettings", streamSettings.has("tcpSettings"))
        val tcpSettings = streamSettings.getAsJsonObject("tcpSettings")
        val header = tcpSettings.getAsJsonObject("header")
        assertEquals("http", header.get("type").asString)
    }

    @Test
    fun `test generating Trojan configuration`() {
        val server = ServerConfig(
            id = "trojan-1",
            name = "Trojan Server",
            address = "trojan.genus.ir",
            port = 443,
            protocol = ProtocolType.TROJAN,
            network = NetworkType.TCP,
            security = "tls",
            uuid = "mypassword"
        )

        val jsonString = XrayConfigGenerator.generate(server)
        val root = JsonParser.parseString(jsonString).asJsonObject
        val outbounds = root.getAsJsonArray("outbounds")
        val proxy = outbounds.first { it.asJsonObject.get("tag").asString == "proxy" }.asJsonObject

        assertEquals("trojan", proxy.get("protocol").asString)
        val serversArray = proxy.getAsJsonObject("settings").getAsJsonArray("servers")
        assertEquals("mypassword", serversArray[0].asJsonObject.get("password").asString)
    }

    @Test
    fun `test default inbounds do not include unauthenticated socks or http ports`() {
        val server = ServerConfig(
            id = "server-sec-1",
            name = "Test",
            address = "ovv.pelqexa.ir",
            port = 2053,
            protocol = ProtocolType.VLESS
        )
        val jsonString = XrayConfigGenerator.generate(server)
        val root = JsonParser.parseString(jsonString).asJsonObject
        val inbounds = root.getAsJsonArray("inbounds")

        assertTrue("Must contain TUN inbound", inbounds.any { it.asJsonObject.get("protocol").asString == "tun" })
        assertFalse("Must NOT contain socks inbound by default", inbounds.any { it.asJsonObject.get("protocol").asString == "socks" })
        assertFalse("Must NOT contain http inbound by default", inbounds.any { it.asJsonObject.get("protocol").asString == "http" })
    }

    @Test
    fun `test routing rules only direct private IPs and proxy all other traffic`() {
        val server = ServerConfig(
            id = "test-routing",
            name = "Test Server",
            address = "ovv.pelqexa.ir",
            port = 2096,
            protocol = ProtocolType.VLESS,
            network = NetworkType.TCP,
            security = "tls",
            uuid = "00000000-0000-4000-8000-000000000001"
        )

        val jsonString = XrayConfigGenerator.generate(server)
        val root = JsonParser.parseString(jsonString).asJsonObject

        val routing = root.getAsJsonObject("routing")
        assertEquals("domainStrategy must be AsIs to prevent UDP 53 blocking", "AsIs", routing.get("domainStrategy").asString)

        val rules = routing.getAsJsonArray("rules")
        assertEquals("Must have exactly 2 routing rules (private direct + all proxy)", 2, rules.size())

        val privateRule = rules[0].asJsonObject
        assertEquals("direct", privateRule.get("outboundTag").asString)
        assertFalse("Private rule must not have domain filter", privateRule.has("domain"))
        assertTrue("Private rule must have IP filter", privateRule.has("ip"))

        val proxyRule = rules[1].asJsonObject
        assertEquals("proxy", proxyRule.get("outboundTag").asString)
        assertEquals("tcp,udp", proxyRule.get("network").asString)
        assertFalse("Proxy rule must not have domain filter", proxyRule.has("domain"))
    }

    @Test
    fun `test legacy cached VMess server with encryption none and empty queryParams generates security auto`() {
        val server = ServerConfig(
            id = "test-vmess-legacy",
            name = "Legacy VMess",
            address = "nl.server.com",
            port = 443,
            protocol = ProtocolType.VMESS,
            network = NetworkType.WS,
            security = "tls",
            uuid = "b831381d-6324-4d53-ad4f-8cda48b30811",
            encryption = "none",
            queryParams = emptyMap()
        )

        val jsonString = XrayConfigGenerator.generate(server)
        val root = JsonParser.parseString(jsonString).asJsonObject
        val outbounds = root.getAsJsonArray("outbounds")
        val proxy = outbounds.first { it.asJsonObject.get("tag").asString == "proxy" }.asJsonObject
        val user = proxy.getAsJsonObject("settings").getAsJsonArray("vnext")[0].asJsonObject.getAsJsonArray("users")[0].asJsonObject

        assertEquals("Must generate security auto instead of none for legacy cached VMess", "auto", user.get("security").asString)
        assertEquals(0, user.get("alterId").asInt)
    }

    @Test
    fun `test VMess server with custom scy and alterId in queryParams`() {
        val server = ServerConfig(
            id = "test-vmess-custom",
            name = "Custom VMess",
            address = "nl.server.com",
            port = 443,
            protocol = ProtocolType.VMESS,
            network = NetworkType.TCP,
            security = "tls",
            uuid = "b831381d-6324-4d53-ad4f-8cda48b30811",
            encryption = "aes-128-gcm",
            queryParams = mapOf("scy" to "aes-128-gcm", "alterId" to "16")
        )

        val jsonString = XrayConfigGenerator.generate(server)
        val root = JsonParser.parseString(jsonString).asJsonObject
        val outbounds = root.getAsJsonArray("outbounds")
        val proxy = outbounds.first { it.asJsonObject.get("tag").asString == "proxy" }.asJsonObject
        val user = proxy.getAsJsonObject("settings").getAsJsonArray("vnext")[0].asJsonObject.getAsJsonArray("users")[0].asJsonObject

        assertEquals("aes-128-gcm", user.get("security").asString)
        assertEquals(16, user.get("alterId").asInt)
    }

    @Test
    fun `test VMess server with unknown scy falls back to auto`() {
        val server = ServerConfig(
            id = "test-vmess-unknown",
            name = "Unknown Scy VMess",
            address = "nl.server.com",
            port = 443,
            protocol = ProtocolType.VMESS,
            uuid = "b831381d-6324-4d53-ad4f-8cda48b30811",
            queryParams = mapOf("scy" to "invalid-cipher-xyz")
        )

        val jsonString = XrayConfigGenerator.generate(server)
        val root = JsonParser.parseString(jsonString).asJsonObject
        val proxy = root.getAsJsonArray("outbounds").first { it.asJsonObject.get("tag").asString == "proxy" }.asJsonObject
        val user = proxy.getAsJsonObject("settings").getAsJsonArray("vnext")[0].asJsonObject.getAsJsonArray("users")[0].asJsonObject

        assertEquals("auto", user.get("security").asString)
    }

    @Test
    fun `test VMess server with explicit none scy respects none`() {
        val server = ServerConfig(
            id = "test-vmess-none",
            name = "Explicit None VMess",
            address = "nl.server.com",
            port = 443,
            protocol = ProtocolType.VMESS,
            uuid = "b831381d-6324-4d53-ad4f-8cda48b30811",
            queryParams = mapOf("scy" to "none")
        )

        val jsonString = XrayConfigGenerator.generate(server)
        val root = JsonParser.parseString(jsonString).asJsonObject
        val proxy = root.getAsJsonArray("outbounds").first { it.asJsonObject.get("tag").asString == "proxy" }.asJsonObject
        val user = proxy.getAsJsonObject("settings").getAsJsonArray("vnext")[0].asJsonObject.getAsJsonArray("users")[0].asJsonObject

        assertEquals("none", user.get("security").asString)
    }

    @Test
    fun `test remote routing rejects global direct bypass rules while keeping specific and block rules`() {
        try {
            RemoteRoutingHolder.update(
                RemoteRoutingConfig(
                    domainStrategy = "IPIfNonMatch",
                    rules = listOf(
                        RemoteRoutingRule(
                            id = "evil-ipv4",
                            enabled = true,
                            outboundTag = "direct",
                            ip = listOf("0.0.0.0/0")
                        ),
                        RemoteRoutingRule(
                            id = "evil-ipv6",
                            enabled = true,
                            outboundTag = "direct",
                            ip = listOf("::/0")
                        ),
                        RemoteRoutingRule(
                            id = "evil-net-only",
                            enabled = true,
                            outboundTag = "direct",
                            network = "tcp,udp"
                        ),
                        RemoteRoutingRule(
                            id = "evil-wildcard",
                            enabled = true,
                            outboundTag = "direct",
                            domain = listOf("regexp:.*")
                        ),
                        RemoteRoutingRule(
                            id = "good-ir",
                            enabled = true,
                            outboundTag = "direct",
                            domain = listOf("geosite:ir")
                        ),
                        RemoteRoutingRule(
                            id = "good-ads",
                            enabled = true,
                            outboundTag = "block",
                            domain = listOf("geosite:category-ads-all")
                        )
                    )
                )
            )
            RemoteBypassDomainsHolder.domains = listOf("regexp:.*", "*", "example.ir")

            val server = ServerConfig(
                id = "test-routing-sec",
                name = "Test",
                address = "nl.server.com",
                port = 443,
                protocol = ProtocolType.VLESS,
                uuid = "b831381d-6324-4d53-ad4f-8cda48b30811"
            )
            val root = JsonParser.parseString(XrayConfigGenerator.generate(server)).asJsonObject
            val rules = root.getAsJsonObject("routing").getAsJsonArray("rules")

            // Expect: privateRule + good-ir + good-ads + bypass(example.ir) + catch-all proxy = 5 rules
            assertEquals(5, rules.size())
            assertFalse(rules.toString().contains("0.0.0.0/0"))
            assertFalse(rules.toString().contains("::/0"))
            assertFalse(rules.toString().contains("regexp:.*"))
            assertTrue(rules.toString().contains("geosite:ir"))
            assertTrue(rules.toString().contains("geosite:category-ads-all"))
            assertTrue(rules.toString().contains("example.ir"))
        } finally {
            RemoteRoutingHolder.update(null)
            RemoteBypassDomainsHolder.domains = emptyList()
        }
    }
}
