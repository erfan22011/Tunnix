package com.tunnix.core.models

data class RemoteRoutingRule(
    val id: String = "",
    val enabled: Boolean = true,
    val remark: String = "",
    val outboundTag: String = "proxy",
    val domain: List<String>? = null,
    val ip: List<String>? = null,
    val port: String? = null,
    val network: String? = null,
    val protocol: List<String>? = null
)

data class RemoteRoutingConfig(
    val domainStrategy: String = "AsIs",
    val domainMatcher: String = "hybrid",
    val rules: List<RemoteRoutingRule> = emptyList()
)

object RemoteRoutingSanitizer {
    private val BROAD_IPS = setOf(
        "0.0.0.0/0", "::/0", "0.0.0.0/1", "128.0.0.0/1", "::/1", "8000::/1"
    )

    private val BROAD_DOMAINS = setOf(
        "*", ".*", "regexp:.*", "regexp:^.*$", "regexp:.+", "geosite:all", "geosite:geolocation-!cn"
    )

    fun isSafeDomainPattern(raw: String): Boolean {
        val d = raw.trim().lowercase()
        if (d.isEmpty() || d in BROAD_DOMAINS) return false
        if (d == "domain:." || d == "full:." || d == "keyword:.") return false
        if (d.startsWith("regexp:")) {
            val body = d.removePrefix("regexp:").trim()
            if (body.length < 3 || body in setOf(".*", "^.*$", ".+", "^.+$", "[\\s\\S]*", "^[\\s\\S]*$")) {
                return false
            }
            if (body.replace("^", "").replace("$", "").all { it in setOf('.', '*', '+', '?', '(', ')') }) {
                return false
            }
        }
        return true
    }

    private fun isBroadIpRange(raw: String): Boolean {
        val ip = raw.trim().lowercase()
        if (ip in BROAD_IPS) return true
        val slashIdx = ip.indexOf('/')
        if (slashIdx > 0) {
            val prefix = ip.substring(slashIdx + 1).toIntOrNull() ?: return true
            val addr = ip.substring(0, slashIdx)
            return if (addr.contains(':')) prefix < 16 else prefix < 8
        }
        return false
    }

    fun isRuleAllowed(rule: RemoteRoutingRule): Boolean {
        if (!rule.enabled) return false
        if (rule.outboundTag != "direct") return true

        val domains = rule.domain.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        val ips = rule.ip.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }

        // Reject direct rules with no domain and no IP (e.g. port-only or network-only direct)
        if (domains.isEmpty() && ips.isEmpty()) return false

        // Reject global/catch-all IP ranges
        if (ips.any { isBroadIpRange(it) }) return false

        // Reject catch-all domain matchers
        if (domains.any { !isSafeDomainPattern(it) }) return false

        return true
    }

    fun sanitize(config: RemoteRoutingConfig): RemoteRoutingConfig {
        val strategy = if (config.domainStrategy in listOf("AsIs", "IPIfNonMatch", "IPOnDemand")) {
            config.domainStrategy
        } else {
            "AsIs"
        }
        val matcher = if (config.domainMatcher in listOf("hybrid", "linear")) {
            config.domainMatcher
        } else {
            "hybrid"
        }
        return config.copy(
            domainStrategy = strategy,
            domainMatcher = matcher,
            rules = config.rules.filter { isRuleAllowed(it) }
        )
    }

    fun sanitizeBypassDomains(domains: List<String>): List<String> {
        return domains.map { it.trim() }.filter { isSafeDomainPattern(it) }.distinct()
    }
}

object RemoteRoutingHolder {
    @Volatile
    private var current: RemoteRoutingConfig? = null

    fun update(config: RemoteRoutingConfig?) {
        current = config?.let { RemoteRoutingSanitizer.sanitize(it) }
    }

    fun get(): RemoteRoutingConfig? = current
}

object RemoteSniffingHolder {
    @Volatile
    var enabled: Boolean = true
}

object RemoteBypassDomainsHolder {
    @Volatile
    private var _domains: List<String> = emptyList()

    var domains: List<String>
        get() = _domains
        set(value) {
            _domains = RemoteRoutingSanitizer.sanitizeBypassDomains(value)
        }
}
