package io.zoneblade.android

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Cloudflare WARP used in two places, always as a fallback layer:
 *  1. first-time device setup (proof-of-work puzzle + Turnstile human
 *     check) when the direct network cannot reach/load them;
 *  2. a middle layer for the tunnel itself (user -> WARP -> Tomato
 *     gateway) when a gateway cannot be reached directly: the gateway
 *     outbound gets detour="warp" to this WireGuard endpoint.
 * Direct connection is always tried first (with a gateway ping/retry);
 * WARP is added only after that fails, and only when the user has not
 * configured their own upstream proxy.
 *
 * Registration uses the same public endpoint the official 1.1.1.1 app uses
 * (api.cloudflareclient.com), like the unofficial wgcf tool. This is not an
 * official Cloudflare integration: Cloudflare may change or block it at any
 * time, so every caller must keep the manual fallback (another VPN first).
 *
 * No new dependency and no extra binary: the tunnel itself is a sing-box
 * WireGuard endpoint inside the existing libbox engine, and X25519 below is
 * a small pure-Kotlin ladder (one key generation per install, speed is
 * irrelevant) because minSdk 26 has no platform X25519.
 */
object WarpBootstrap {

    /** Endpoint candidates: anycast ranges x ports known to accept WARP. */
    val ENDPOINTS: List<Pair<String, Int>> = listOf(
        "162.159.192.9" to 2408,
        "162.159.193.9" to 2408,
        "162.159.195.9" to 2408,
        "188.114.96.9" to 2408,
        "188.114.97.9" to 2408,
        "162.159.192.9" to 500,
        "162.159.193.9" to 1701,
        "162.159.195.9" to 4500,
        "162.159.192.9" to 854,
        "162.159.193.9" to 943,
    )

    data class Registration(
        val privateKeyB64: String,
        val addressV4: String,
        val addressV6: String,
        val peerPublicKeyB64: String,
        val reserved: List<Int>,
    )

    /** Registers a fresh free WARP device. Throws on any network/API error. */
    fun register(): Registration {
        val priv = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val pub = X25519.publicKey(priv)
        val installId = randomToken(22)
        val body = JSONObject()
            .put("fcm_token", "$installId:APA91b${randomToken(134)}")
            .put("install_id", installId)
            .put("key", Base64.encodeToString(pub, Base64.NO_WRAP))
            .put("locale", "en_US")
            .put("serial_number", installId)
            .put(
                "tos",
                DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.000'Z'")
                    .withZone(ZoneOffset.UTC).format(Instant.now()),
            )
            .put("model", "Android")
            .put("os_version", "16")
            .put("key_type", "curve25519")
            .put("tunnel_type", "wireguard")

        val conn = URL("https://api.cloudflareclient.com/v0a5641/reg")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.doOutput = true
        conn.setRequestProperty("User-Agent", "1.1.1.1/6.38.9-5641 (Android 16.0.0)")
        conn.setRequestProperty("CF-Client-Version", "a-6.38.9-5641")
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode != 200) {
            throw IllegalStateException("WARP registration HTTP ${conn.responseCode}")
        }
        val resp = JSONObject(conn.inputStream.bufferedReader().readText())
        val config = resp.getJSONObject("config")
        val addresses = config.getJSONObject("interface").getJSONObject("addresses")
        val peer = config.getJSONArray("peers").getJSONObject(0)
        val clientId = Base64.decode(config.optString("client_id"), Base64.DEFAULT)
        return Registration(
            privateKeyB64 = Base64.encodeToString(priv, Base64.NO_WRAP),
            addressV4 = addresses.getString("v4"),
            addressV6 = addresses.getString("v6"),
            peerPublicKeyB64 = peer.getString("public_key"),
            reserved = if (clientId.size >= 3) {
                listOf(clientId[0].toInt() and 0xFF, clientId[1].toInt() and 0xFF, clientId[2].toInt() and 0xFF)
            } else listOf(0, 0, 0),
        )
    }

    /**
     * sing-box config fragment: WireGuard endpoint to WARP. The caller adds
     * the inbound (Android: TUN limited to this app's own package so the
     * setup WebView and API calls ride the tunnel; desktop: local SOCKS)
     * and routes only setup traffic here, then stops the engine.
     */
    fun endpointJson(reg: Registration, endpoint: Pair<String, Int>, tag: String = "warp"): JSONObject =
        JSONObject()
            .put("type", "wireguard")
            .put("tag", tag)
            .put("mtu", 1280)
            .put("address", JSONArray(listOf("${reg.addressV4}/32", "${reg.addressV6}/128")))
            .put("private_key", reg.privateKeyB64)
            .put(
                "peers",
                JSONArray().put(
                    JSONObject()
                        .put("address", endpoint.first)
                        .put("port", endpoint.second)
                        .put("public_key", reg.peerPublicKeyB64)
                        .put("allowed_ips", JSONArray(listOf("0.0.0.0/0", "::/0")))
                        .put("reserved", JSONArray(reg.reserved))
                        .put("persistent_keepalive_interval", 25),
                ),
            )

    fun registrationToJson(reg: Registration): String = JSONObject()
        .put("privateKey", reg.privateKeyB64)
        .put("addressV4", reg.addressV4)
        .put("addressV6", reg.addressV6)
        .put("peerPublicKey", reg.peerPublicKeyB64)
        .put("reserved", JSONArray(reg.reserved))
        .toString()

    fun registrationFromJson(text: String): Registration? = try {
        val obj = JSONObject(text)
        val reserved = obj.optJSONArray("reserved")
        Registration(
            privateKeyB64 = obj.getString("privateKey"),
            addressV4 = obj.getString("addressV4"),
            addressV6 = obj.optString("addressV6"),
            peerPublicKeyB64 = obj.getString("peerPublicKey"),
            reserved = if (reserved != null) {
                List(reserved.length()) { reserved.optInt(it) and 0xFF }
            } else listOf(0, 0, 0),
        ).takeIf { it.privateKeyB64.isNotEmpty() && it.addressV4.isNotEmpty() }
    } catch (t: Throwable) {
        null
    }

    private fun randomToken(len: Int): String {
        val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val rnd = SecureRandom()
        return buildString { repeat(len) { append(chars[rnd.nextInt(chars.length)]) } }
    }

    /** Minimal RFC 7748 X25519 (base point 9), constant-shape ladder. */
    private object X25519 {
        private val P: BigInteger = BigInteger.TWO.pow(255) - BigInteger.valueOf(19)
        private val A24: BigInteger = BigInteger.valueOf(121665)

        fun publicKey(privateKey: ByteArray): ByteArray {
            val k = privateKey.copyOf()
            k[0] = (k[0].toInt() and 248).toByte()
            k[31] = ((k[31].toInt() and 127) or 64).toByte()
            val scalar = BigInteger(1, k.reversedArray())
            var x1 = BigInteger.valueOf(9)
            var x2 = BigInteger.ONE
            var z2 = BigInteger.ZERO
            var x3 = x1
            var z3 = BigInteger.ONE
            var swap = 0
            for (t in 254 downTo 0) {
                val kt = if (scalar.testBit(t)) 1 else 0
                swap = swap xor kt
                if (swap == 1) {
                    x2 = x3.also { x3 = x2 }; z2 = z3.also { z3 = z2 }
                }
                swap = kt
                val a = (x2 + z2).mod(P); val aa = a.multiply(a).mod(P)
                val b = (x2 - z2).mod(P); val bb = b.multiply(b).mod(P)
                val e = (aa - bb).mod(P)
                val c = (x3 + z3).mod(P); val d = (x3 - z3).mod(P)
                val da = d.multiply(a).mod(P); val cb = c.multiply(b).mod(P)
                x3 = (da + cb).mod(P).let { it.multiply(it).mod(P) }
                z3 = x1.multiply((da - cb).mod(P).let { it.multiply(it).mod(P) }).mod(P)
                x2 = aa.multiply(bb).mod(P)
                z2 = e.multiply((aa + A24.multiply(e)).mod(P)).mod(P)
            }
            if (swap == 1) {
                x2 = x3.also { x3 = x2 }; z2 = z3.also { z3 = z2 }
            }
            val result = x2.multiply(z2.modPow(P - BigInteger.TWO, P)).mod(P)
            val bytes = result.toByteArray().reversedArray()
            return ByteArray(32).also { bytes.copyInto(it, 0, 0, minOf(32, bytes.size)) }
        }
    }
}
