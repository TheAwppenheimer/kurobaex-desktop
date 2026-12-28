package kurobaex.core

enum class ProxyType { HTTP, SOCKS }

/** Every field has a default, so proxies saved by another version stay readable. The password is kept elsewhere, encrypted. */
data class ProxyConfig(
    val type: ProxyType = ProxyType.HTTP,
    val host: String = "",
    val port: Int = 0,
    val user: String = "",
    /** Names of the sites it is for. Empty: all of them. */
    val sites: Set<String> = emptySet(),
    val enabled: Boolean = true,
) {
    val key get() = "$host:$port"

    fun serves(site: String?) = enabled && (sites.isEmpty() || site in sites)

    companion object {
        /** Returns null when the text is not a usable proxy. */
        fun create(type: ProxyType, host: String, port: String): ProxyConfig? {
            val cleanHost = host.trim()
            val number = port.trim().toIntOrNull() ?: return null
            if (cleanHost.isEmpty() || cleanHost.any { it.isWhitespace() || it == '/' }) return null
            if (number !in 1..65535) return null
            return ProxyConfig(type, cleanHost, number)
        }

        /** The single proxy of versions before 0.14: "HTTP host 80". */
        fun deserialize(text: String?): ProxyConfig? {
            val parts = text?.split(' ') ?: return null
            if (parts.size != 3) return null
            val type = ProxyType.entries.firstOrNull { it.name == parts[0] } ?: return null
            return create(type, parts[1], parts[2])
        }
    }
}

/** "1.2.10" is newer than "1.2.9". Letters such as a leading "v" are ignored. */
fun isNewerVersion(candidate: String, current: String): Boolean {
    fun numbers(text: String) = Regex("\\d+").findAll(text).map { it.value.toInt() }.toList()
    val (new, old) = numbers(candidate) to numbers(current)
    for (index in 0 until maxOf(new.size, old.size)) {
        val difference = (new.getOrNull(index) ?: 0) - (old.getOrNull(index) ?: 0)
        if (difference != 0) return difference > 0
    }
    return false
}
