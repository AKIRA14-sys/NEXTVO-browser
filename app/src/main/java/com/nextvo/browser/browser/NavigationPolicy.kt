package com.nextvo.browser.browser

import java.net.URI

sealed interface NavigationDecision {
    data class Web(val url: String) : NavigationDecision
    data class AppLink(val rawUrl: String, val scheme: String, val marketplace: String?) : NavigationDecision
    data class Blocked(val rawUrl: String, val reason: String) : NavigationDecision
}

/** Policy at the WebView boundary: only valid HTTP(S) destinations ever return Web. */
object NavigationPolicy {
    private val marketplaceSchemes = mapOf(
        "aliexpress" to "AliExpress", "temu" to "Temu", "konga" to "Konga", "jumia" to "Jumia",
        "jiji" to "Jiji", "1688" to "1688", "alibaba" to "Alibaba"
    )

    fun classify(raw: String): NavigationDecision {
        val parsed = runCatching { URI(raw.trim()) }.getOrNull()
            ?: return NavigationDecision.Blocked(raw, "This link is malformed. Use the supplier's regular HTTPS product link.")
        val scheme = parsed.scheme?.lowercase()
            ?: return NavigationDecision.Blocked(raw, "This address is missing a URL scheme.")
        if (scheme == "https" || scheme == "http") {
            if (parsed.host.isNullOrBlank() || parsed.rawUserInfo != null || isNonPublicHost(parsed.host)) {
                return NavigationDecision.Blocked(raw, "This web address is not a valid public supplier URL.")
            }
            return NavigationDecision.Web(parsed.toASCIIString())
        }
        return NavigationDecision.AppLink(raw, scheme, marketplaceSchemes[scheme])
    }

    fun safeHttpsFallback(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val parsed = runCatching { URI(raw) }.getOrNull() ?: return null
        if (!parsed.scheme.equals("https", ignoreCase = true) || parsed.host.isNullOrBlank() || parsed.rawUserInfo != null || isNonPublicHost(parsed.host)) return null
        return parsed.toASCIIString()
    }

    fun hasExplicitScheme(raw: String): Boolean = Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(raw.trim())

    private fun isNonPublicHost(raw: String): Boolean {
        val host = raw.lowercase().trimEnd('.').removePrefix("[").removeSuffix("]")
        if (host.isBlank() || host == "localhost" || listOf(".localhost", ".local", ".internal", ".lan", ".home", ".corp", ".test", ".invalid", ".example").any(host::endsWith)) return true
        if (host.contains(':')) return runCatching {
            val ip = java.net.InetAddress.getByName(host)
            ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress || ip.isSiteLocalAddress || ip.isMulticastAddress ||
                (ip.address.size == 16 && ((ip.address[0].toInt() and 0xff) in 0xfc..0xfd || (ip.address[0].toInt() and 0xff) == 0xff))
        }.getOrDefault(true)
        if (host.all { it.isDigit() || it == '.' }) {
            val octets = host.split('.')
            if (octets.size != 4 || octets.any { part -> part.toIntOrNull()?.let { it !in 0..255 } ?: true }) return true
            val a = octets[0].toInt(); val b = octets[1].toInt()
            return a == 0 || a == 10 || a == 127 || (a == 169 && b == 254) || (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) || (a == 100 && b in 64..127) || a >= 224
        }
        return false
    }
}
