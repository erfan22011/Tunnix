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

object RemoteRoutingHolder {
    @Volatile
    private var current: RemoteRoutingConfig? = null

    fun update(config: RemoteRoutingConfig?) {
        current = config
    }

    fun get(): RemoteRoutingConfig? = current
}

object RemoteSniffingHolder {
    @Volatile
    var enabled: Boolean = true
}

object RemoteBypassDomainsHolder {
    @Volatile
    var domains: List<String> = emptyList()
}
