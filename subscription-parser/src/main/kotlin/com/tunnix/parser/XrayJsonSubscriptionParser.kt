package com.tunnix.parser

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.tunnix.core.models.NetworkType
import com.tunnix.core.models.ProtocolType
import com.tunnix.core.models.ServerConfig
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Parses 3x-ui JSON subscription payloads and Xray JSON configuration profiles
 * into [ServerConfig] objects compatible with [XrayConfigGenerator].
 *
 * Supported top-level shapes:
 * - JSON Array of Xray config objects (standard 3x-ui JSON subscription)
 * - Single Xray config object containing `outbounds`
 * - Wrapper object containing `profiles`, `servers`, `configs`, or `data` array
 * - Direct array/object of proxy outbound definitions
 */
object XrayJsonSubscriptionParser {

    private val NON_PROXY_PROTOCOLS = setOf("freedom", "blackhole", "dns", "loopback")
    private val NON_PROXY_TAGS = setOf("direct", "block", "dns-out", "api")

    fun looksLikeJson(text: String): Boolean {
        val trimmed = text.trimStart()
        return trimmed.startsWith("{") || trimmed.startsWith("[")
    }

    fun parse(rawJson: String): List<ServerConfig> {
        val trimmed = rawJson.trim()
        if (!looksLikeJson(trimmed)) return emptyList()

        val root = try {
            JsonParser.parseString(trimmed)
        } catch (_: Throwable) {
            return emptyList()
        }

        val configObjects = collectCandidateObjects(root)
        if (configObjects.isEmpty()) return emptyList()

        val servers = mutableListOf<ServerConfig>()
        for ((index, obj) in configObjects.withIndex()) {
            if (servers.size >= SubscriptionParser.MAX_SERVERS * 2) break
            val parsed = parseSingleConfig(obj, index)
            if (parsed != null) {
                servers.add(parsed)
            }
        }

        return servers
            .distinctBy { it.id }
            .take(SubscriptionParser.MAX_SERVERS)
    }

    private fun collectCandidateObjects(root: JsonElement): List<JsonObject> {
        return when {
            root.isJsonArray -> {
                root.asJsonArray.mapNotNull { el ->
                    if (el != null && el.isJsonObject) el.asJsonObject else null
                }
            }
            root.isJsonObject -> {
                val obj = root.asJsonObject
                val wrapperKeys = listOf("profiles", "servers", "configs", "data", "items")
                for (key in wrapperKeys) {
                    val child = obj.get(key)
                    if (child != null && child.isJsonArray) {
                        val arr = child.asJsonArray.mapNotNull { el ->
                            if (el != null && el.isJsonObject) el.asJsonObject else null
                        }
                        if (arr.isNotEmpty()) return arr
                    }
                }
                listOf(obj)
            }
            else -> emptyList()
        }
    }

    private fun parseSingleConfig(configObj: JsonObject, index: Int): ServerConfig? {
        val outbound = extractProxyOutbound(configObj) ?: return null
        val protocolStr = outbound.getString("protocol")?.lowercase() ?: return null

        val protocol = when (protocolStr) {
            "vless" -> ProtocolType.VLESS
            "vmess" -> ProtocolType.VMESS
            "trojan" -> ProtocolType.TROJAN
            "shadowsocks", "ss" -> ProtocolType.SHADOWSOCKS
            else -> return null
        }

        val settings = outbound.getObj("settings") ?: return null
        val queryParams = mutableMapOf<String, String>()

        var address = ""
        var port = 0
        var uuidOrPassword = ""
        var encryption = "none"
        var flow = ""

        when (protocol) {
            ProtocolType.VLESS -> {
                val vnext = settings.getArray("vnext")?.firstObj()
                val hostObj = vnext ?: settings
                val userObj = if (vnext != null) vnext.getArray("users")?.firstObj() ?: return null else settings
                address = hostObj.getString("address").orEmpty().trim()
                port = hostObj.getInt("port") ?: 0
                uuidOrPassword = userObj.getString("id").orEmpty().trim()
                encryption = userObj.getString("encryption")?.trim().takeUnless { it.isNullOrBlank() } ?: "none"
                flow = userObj.getString("flow").orEmpty().trim()
            }
            ProtocolType.VMESS -> {
                val vnext = settings.getArray("vnext")?.firstObj()
                val hostObj = vnext ?: settings
                val userObj = if (vnext != null) vnext.getArray("users")?.firstObj() ?: return null else settings
                address = hostObj.getString("address").orEmpty().trim()
                port = hostObj.getInt("port") ?: 0
                uuidOrPassword = userObj.getString("id").orEmpty().trim()
                val alterId = userObj.getInt("alterId") ?: 0
                if (alterId > 0) queryParams["alterId"] = alterId.toString()
                val scy = userObj.getString("security")?.trim()?.lowercase()
                if (!scy.isNullOrBlank()) {
                    queryParams["scy"] = scy
                    encryption = scy
                } else {
                    encryption = "auto"
                }
            }
            ProtocolType.TROJAN -> {
                val srv = settings.getArray("servers")?.firstObj() ?: settings
                address = srv.getString("address").orEmpty().trim()
                port = srv.getInt("port") ?: 0
                uuidOrPassword = srv.getString("password").orEmpty().trim()
            }
            ProtocolType.SHADOWSOCKS -> {
                val srv = settings.getArray("servers")?.firstObj() ?: settings
                address = srv.getString("address").orEmpty().trim()
                port = srv.getInt("port") ?: 0
                uuidOrPassword = srv.getString("password").orEmpty().trim()
                encryption = srv.getString("method")?.trim().takeUnless { it.isNullOrBlank() }
                    ?: "chacha20-ietf-poly1305"
            }
            ProtocolType.UNKNOWN -> return null
        }

        address = address.removePrefix("[").removeSuffix("]")
        if (address.isBlank() || port !in 1..65535 || uuidOrPassword.isBlank()) {
            return null
        }

        val stream = outbound.getObj("streamSettings")
        val netStr = stream?.getString("network")?.lowercase() ?: "tcp"
        val network = when (netStr) {
            "xhttp", "splithttp" -> NetworkType.XHTTP
            "ws", "websocket" -> NetworkType.WS
            "grpc" -> NetworkType.GRPC
            "http", "h2" -> NetworkType.HTTP
            "tcp", "raw" -> NetworkType.TCP
            else -> NetworkType.UNKNOWN
        }

        val security = stream?.getString("security")?.lowercase()?.takeIf { it.isNotBlank() } ?: "none"
        var sni = ""
        var host = ""
        var path = ""
        var alpn = ""
        var fingerprint = ""
        var mode = "auto"
        var xPaddingBytes = ""
        var extraJson = ""

        if (security == "tls") {
            val tls = stream?.getObj("tlsSettings")
            sni = tls?.getString("serverName").orEmpty().trim()
            fingerprint = tls?.getString("fingerprint").orEmpty().trim()
            alpn = tls?.getAlpnString().orEmpty()
            val pcs = tls?.getString("pinnedPeerCertSha256").orEmpty().trim()
            if (pcs.isNotBlank()) queryParams["pcs"] = pcs
        } else if (security == "reality") {
            val reality = stream?.getObj("realitySettings")
            sni = reality?.getString("serverName").orEmpty().trim()
            fingerprint = reality?.getString("fingerprint").orEmpty().trim()
            val pbk = reality?.getString("publicKey").orEmpty().trim()
            if (pbk.isNotBlank()) queryParams["pbk"] = pbk
            val sid = reality?.getString("shortId").orEmpty().trim()
            if (sid.isNotBlank()) queryParams["sid"] = sid
            val spx = reality?.getString("spiderX").orEmpty().trim()
            if (spx.isNotBlank()) queryParams["spx"] = spx
        }

        when (network) {
            NetworkType.XHTTP -> {
                val xhttp = stream?.getObj("xhttpSettings") ?: stream?.getObj("splithttpSettings")
                host = xhttp?.getString("host").orEmpty().trim()
                path = xhttp?.getString("path").orEmpty().trim()
                mode = xhttp?.getString("mode")?.trim().takeUnless { it.isNullOrBlank() } ?: "auto"
                val extraObj = xhttp?.getObj("extra")
                if (extraObj != null) {
                    extraJson = extraObj.toString()
                    xPaddingBytes = extraObj.getString("xPaddingBytes")
                        ?: extraObj.getString("x_padding_bytes")
                        ?: ""
                }
                if (xPaddingBytes.isBlank()) {
                    xPaddingBytes = xhttp?.getString("xPaddingBytes").orEmpty().trim()
                }
                if (host.isNotBlank()) queryParams["host"] = host
                if (path.isNotBlank()) queryParams["path"] = path
                queryParams["mode"] = mode
                queryParams["type"] = "xhttp"
            }
            NetworkType.WS -> {
                val ws = stream?.getObj("wsSettings")
                path = ws?.getString("path").orEmpty().trim()
                val headers = ws?.getObj("headers")
                host = headers?.getString("Host")
                    ?: headers?.getString("host")
                    ?: ws?.getString("host")
                    ?: ""
                host = host.trim()
                if (host.isNotBlank()) queryParams["host"] = host
                if (path.isNotBlank()) queryParams["path"] = path
                queryParams["type"] = "ws"
            }
            NetworkType.GRPC -> {
                val grpc = stream?.getObj("grpcSettings")
                val serviceName = grpc?.getString("serviceName").orEmpty().trim()
                if (serviceName.isNotBlank()) {
                    queryParams["serviceName"] = serviceName
                    path = serviceName
                }
                if (grpc?.getBoolean("multiMode") == true) {
                    queryParams["mode"] = "multi"
                    mode = "multi"
                }
                val authority = grpc?.getString("authority").orEmpty().trim()
                if (authority.isNotBlank()) host = authority
                queryParams["type"] = "grpc"
            }
            NetworkType.TCP -> {
                val tcp = stream?.getObj("tcpSettings")
                val header = tcp?.getObj("header")
                val headerType = header?.getString("type").orEmpty().trim()
                if (headerType.equals("http", ignoreCase = true)) {
                    queryParams["headerType"] = "http"
                    val req = header?.getObj("request")
                    path = req?.getArray("path")?.firstString().orEmpty().trim()
                    val reqHeaders = req?.getObj("headers")
                    host = (reqHeaders?.getArray("Host")?.firstString()
                        ?: reqHeaders?.getString("Host")
                        ?: reqHeaders?.getArray("host")?.firstString()
                        ?: reqHeaders?.getString("host")).orEmpty().trim()
                }
                queryParams["type"] = "tcp"
            }
            NetworkType.HTTP -> {
                val http = stream?.getObj("httpSettings")
                path = http?.getString("path").orEmpty().trim()
                host = http?.getArray("host")?.firstString().orEmpty().trim()
                queryParams["type"] = "http"
            }
            NetworkType.UNKNOWN -> Unit
        }

        val rawRemark = configObj.getString("remarks")
            ?: configObj.getString("remark")
            ?: configObj.getString("name")
            ?: configObj.getString("ps")
            ?: outbound.getString("remarks")
            ?: outbound.getString("remark")
            ?: ""

        val serverName = rawRemark.trim()
            .ifBlank { "Server ${index + 1}" }
            .take(ServerConfig.MAX_NAME_LENGTH)

        // Deterministic ID based on core connection identity + remark so duplicates collapse cleanly
        val identityKey = "json|$protocolStr|$uuidOrPassword|$address|$port|$netStr|$security|$sni|$host|$path|$serverName"
        val id = UUID.nameUUIDFromBytes(identityKey.toByteArray(StandardCharsets.UTF_8)).toString()

        return ServerConfig(
            id = id,
            name = serverName,
            address = address,
            port = port,
            protocol = protocol,
            network = network,
            security = security,
            uuid = uuidOrPassword,
            sni = sni,
            host = host,
            path = path,
            alpn = alpn,
            fingerprint = fingerprint,
            flow = flow,
            encryption = encryption,
            mode = mode,
            xPaddingBytes = xPaddingBytes,
            extraJson = extraJson,
            queryParams = queryParams
        )
    }

    private fun extractProxyOutbound(configObj: JsonObject): JsonObject? {
        val outbounds = configObj.getArray("outbounds")
        if (outbounds != null) {
            val candidates = outbounds.mapNotNull { el ->
                if (el != null && el.isJsonObject) el.asJsonObject else null
            }.filter { out ->
                val proto = out.getString("protocol")?.lowercase().orEmpty()
                val tag = out.getString("tag")?.lowercase().orEmpty()
                proto.isNotBlank() && proto !in NON_PROXY_PROTOCOLS && tag !in NON_PROXY_TAGS
            }
            return candidates.firstOrNull { it.getString("tag").equals("proxy", ignoreCase = true) }
                ?: candidates.firstOrNull()
        }

        // Also support direct outbound objects inside an array
        val directProto = configObj.getString("protocol")?.lowercase().orEmpty()
        if (directProto.isNotBlank() && directProto !in NON_PROXY_PROTOCOLS) {
            return configObj
        }
        return null
    }

    private fun JsonObject.getObj(key: String): JsonObject? {
        val el = get(key) ?: return null
        return if (el.isJsonObject) el.asJsonObject else null
    }

    private fun JsonObject.getArray(key: String): JsonArray? {
        val el = get(key) ?: return null
        return if (el.isJsonArray) el.asJsonArray else null
    }

    private fun JsonObject.getString(key: String): String? {
        val el = get(key) ?: return null
        return if (el.isJsonPrimitive && el.asJsonPrimitive.isString) el.asString else null
    }

    private fun JsonObject.getInt(key: String): Int? {
        val el = get(key) ?: return null
        return if (el.isJsonPrimitive) {
            runCatching { el.asInt }.getOrNull()
        } else null
    }

    private fun JsonObject.getBoolean(key: String): Boolean? {
        val el = get(key) ?: return null
        return if (el.isJsonPrimitive && el.asJsonPrimitive.isBoolean) el.asBoolean else null
    }

    private fun JsonArray.firstObj(): JsonObject? {
        if (size() == 0) return null
        val first = get(0)
        return if (first != null && first.isJsonObject) first.asJsonObject else null
    }

    private fun JsonArray.firstString(): String? {
        if (size() == 0) return null
        val first = get(0)
        return if (first != null && first.isJsonPrimitive && first.asJsonPrimitive.isString) first.asString else null
    }

    private fun JsonObject.getAlpnString(): String {
        val el = get("alpn") ?: return ""
        return when {
            el.isJsonArray -> el.asJsonArray.mapNotNull { item ->
                if (item != null && item.isJsonPrimitive && item.asJsonPrimitive.isString) {
                    item.asString.trim().takeIf { it.isNotEmpty() }
                } else null
            }.joinToString(",")
            el.isJsonPrimitive && el.asJsonPrimitive.isString -> el.asString.trim()
            else -> ""
        }
    }
}
