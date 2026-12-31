package io.zoneblade.android

import java.io.ByteArrayOutputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

data class UpstreamProxy(
    val configured: Boolean,
    val valid: Boolean,
    val scheme: String = "",
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = "",
    val display: String = "",
    val error: String = "",
)

data class DnsProvider(
    val key: String,
    val label: String,
    val server: String,
    val serverName: String,
)

data class BypassRules(
    val domains: List<String>,
    val cidrs: List<String>,
    val invalid: List<String>,
) {
    val count: Int get() = domains.size + cidrs.size
}

/** Upstream URL, split-tunnel and DNS helpers shared by the UI and VPN service. */
object VpnFeatures {
    val dnsProviders: List<DnsProvider> = listOf(
        DnsProvider("cloudflare", "Cloudflare", "1.1.1.1", "cloudflare-dns.com"),
        DnsProvider("google", "Google", "8.8.8.8", "dns.google"),
        DnsProvider("quad9", "Quad9", "9.9.9.9", "dns.quad9.net"),
        DnsProvider("adguard", "AdGuard", "94.140.14.14", "dns.adguard-dns.com"),
    )

    /** Always the free gateway; there is no premium server selection. */
    fun freeGatewayHost(country: String): String =
        country.trim().lowercase(Locale.ROOT) + ".free.zoneblade.com"

    fun dnsProvider(key: String): DnsProvider =
        dnsProviders.firstOrNull { it.key == key.trim().lowercase(Locale.ROOT) } ?: dnsProviders[0]

    fun parseUpstream(raw: String): UpstreamProxy {
        var text = raw.trim()
        if (text.isEmpty()) return UpstreamProxy(configured = false, valid = true)
        if (!text.contains("://")) text = "socks5://$text"
        val uri: URI = try {
            URI(text)
        } catch (t: URISyntaxException) {
            return UpstreamProxy(configured = true, valid = false, error = Loc.t("upstream_invalid_url"))
        } catch (t: Throwable) {
            return UpstreamProxy(configured = true, valid = false, error = Loc.t("upstream_invalid_url"))
        }
        var scheme = uri.scheme?.lowercase(Locale.ROOT) ?: ""
        if (scheme == "socks5h" || scheme == "socks") scheme = "socks5"
        if (scheme != "socks5" && scheme != "http" && scheme != "https") {
            return UpstreamProxy(configured = true, valid = false, error = Loc.t("upstream_unsupported_scheme"))
        }
        val host = uri.host?.removePrefix("[")?.removeSuffix("]") ?: ""
        if (host.isEmpty()) {
            return UpstreamProxy(configured = true, valid = false, error = Loc.t("upstream_missing_host"))
        }
        val port = uri.port
        if (port <= 0 || port > 65535) {
            return UpstreamProxy(configured = true, valid = false, error = Loc.t("upstream_invalid_port"))
        }
        val path = uri.rawPath ?: ""
        if (path.isNotEmpty() && path != "/") {
            return UpstreamProxy(configured = true, valid = false, error = Loc.t("upstream_unexpected_path"))
        }
        if (uri.rawQuery != null || uri.rawFragment != null) {
            return UpstreamProxy(configured = true, valid = false, error = Loc.t("upstream_unexpected_query"))
        }
        var username = ""
        var password = ""
        val rawUser = uri.rawUserInfo
        if (!rawUser.isNullOrEmpty()) {
            val colon = rawUser.indexOf(':')
            if (colon >= 0) {
                username = decodePercent(rawUser.substring(0, colon))
                password = decodePercent(rawUser.substring(colon + 1))
            } else {
                username = decodePercent(rawUser)
            }
        }
        val hostPort = (if (host.contains(':')) "[$host]" else host) + ":" + port
        return UpstreamProxy(
            configured = true,
            valid = true,
            scheme = scheme,
            host = host,
            port = port,
            username = username,
            password = password,
            display = "$scheme://$hostPort",
        )
    }

    fun summary(raw: String): String {
        val parsed = parseUpstream(raw)
        return when {
            !parsed.configured -> Loc.t("summary_off")
            !parsed.valid -> Loc.t("summary_attention")
            else -> parsed.display
        }
    }

    fun parseBypass(raw: String): BypassRules {
        val domains = LinkedHashSet<String>()
        val cidrs = LinkedHashSet<String>()
        val invalid = ArrayList<String>()
        val hostRegex = Regex(
            "^(?=.{1,253}$)([A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)" +
                "(\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$",
        )
        val numericDots = Regex("^[0-9.]+$")
        for (rawLine in raw.split('\n', '\r')) {
            var line = rawLine
            val comment = line.indexOf('#')
            if (comment >= 0) line = line.substring(0, comment)
            for (piece in line.split(Regex("[,\\s]+"))) {
                val token = piece.trim()
                if (token.isEmpty()) continue
                if (token.contains('/')) {
                    val slash = token.indexOf('/')
                    val addressText = token.substring(0, slash)
                    val prefixText = token.substring(slash + 1)
                    val address = parseIp(addressText)
                    val prefix = prefixText.toIntOrNull()
                    val maxPrefix = if (address != null && address.contains(':')) 128 else 32
                    if (address == null || prefix == null || prefix < 0 || prefix > maxPrefix) {
                        invalid.add(token)
                        continue
                    }
                    cidrs.add("$address/$prefix")
                    continue
                }
                val ip = parseIp(token)
                if (ip != null) {
                    cidrs.add(if (ip.contains(':')) "$ip/128" else "$ip/32")
                    continue
                }
                var host = token
                host = when {
                    host.startsWith("*.") -> host.substring(2)
                    host.startsWith(".") -> host.substring(1)
                    else -> host
                }
                host = host.lowercase(Locale.ROOT)
                if (!hostRegex.matches(host) || numericDots.matches(host)) {
                    invalid.add(token)
                    continue
                }
                domains.add(host)
            }
        }
        return BypassRules(domains.toList(), cidrs.toList(), invalid)
    }

    private val v4Regex = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    private val v6Chars = Regex("^[0-9A-Fa-f:.]+$")

    private fun parseIp(text: String): String? {
        val v4 = v4Regex.matchEntire(text)
        if (v4 != null) {
            val parts = v4.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
            if (parts.any { it < 0 || it > 255 }) return null
            return parts.joinToString(".")
        }
        if (!text.contains(':') || !v6Chars.matches(text)) return null
        return try {
            val addr = InetAddress.getByName(text)
            if (addr is Inet6Address) addr.hostAddress?.substringBefore('%') else null
        } catch (t: Throwable) {
            null
        }
    }

    private fun decodePercent(text: String): String {
        if (!text.contains('%')) return text
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%' && i + 2 < text.length) {
                val hi = Character.digit(text[i + 1], 16)
                val lo = Character.digit(text[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            val bytes = c.toString().toByteArray(Charsets.UTF_8)
            out.write(bytes, 0, bytes.size)
            i++
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
