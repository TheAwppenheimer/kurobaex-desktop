package kurobaex.core

enum class ProxyType { HTTP, SOCKS }

data class ProxyConfig(val type: ProxyType, val host: String, val port: Int) {
    fun serialize(): String = "${type.name} $host $port"

    companion object {
        /** Returns null when the text is not a usable proxy. */
        fun create(type: ProxyType, host: String, port: String): ProxyConfig? {
            val cleanHost = host.trim()
            val number = port.trim().toIntOrNull() ?: return null
            if (cleanHost.isEmpty() || cleanHost.any { it.isWhitespace() || it == '/' }) return null
            if (number !in 1..65535) return null
            return ProxyConfig(type, cleanHost, number)
        }

        fun deserialize(text: String?): ProxyConfig? {
            val parts = text?.split(' ') ?: return null
            if (parts.size != 3) return null
            val type = ProxyType.entries.firstOrNull { it.name == parts[0] } ?: return null
            return create(type, parts[1], parts[2])
        }
    }
}
