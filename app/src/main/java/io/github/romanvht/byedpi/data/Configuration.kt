package io.github.romanvht.byedpi.data

data class Configuration(
    val args: List<String>,
    val host: String,
    val port: Int,
    val dns: String = "",
    val ipv6: Boolean = false,
    val appListType: String = "disable",
    val apps: List<String> = emptyList(),
) {
    /** Apply transport defaults to the actual process, never to the saved strategy. */
    internal fun engineArguments(standaloneProxy: Boolean): Array<String> = buildList {
        add(args.first())
        if (!ipv6) {
            // -X restricts the resolver and SOCKS requests. The upstream default
            // otherwise still creates AF_INET6 sockets for mapped IPv4 addresses.
            add("--no-ipv6")
            add("--conn-ip")
            add("0.0.0.0") // Outbound IPv4 source only. The listener stays on loopback.
        }
        if (standaloneProxy) {
            // The engine combines protocol flags for a single local listener.
            val address = if (host == "::1") "[::1]" else host
            add("--ip")
            add("socks://$address")
            add("--ip")
            add("http://$address")
        }
        addAll(args.drop(1))
    }.toTypedArray()
}
