package io.zoneblade.android

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.Executors

private const val TAG = "TomatoVPN"

const val PER_APP_OFF = "off"
const val PER_APP_ONLY = "only"
const val PER_APP_EXCLUDE = "exclude"
const val PROXY_HTTP = "http"
const val PROXY_SOCKS5 = "socks5"
const val PROXY_MIXED = "mixed"
const val PROXY_SERVER_PORT = 2080

class ApiException(val status: Int, message: String, val triedRoutes: List<String> = emptyList()) : Exception(message)

data class Session(
    val deviceId: String,
    val accessToken: String,
    val accessTokenExpiresAt: String,
    val refreshToken: String,
    val plan: String = "free",
    val accountEmail: String = "",
    val label: String = "",
) {
    fun isValid(): Boolean =
        deviceId.isNotEmpty() && accessToken.isNotEmpty() && refreshToken.isNotEmpty()

    /** Parsed for display only; never used for gateway/country selection. */
    fun isPremium(): Boolean = plan.equals("premium", ignoreCase = true)

    fun expiresAtMs(): Long {
        val iso = parseIsoMs(accessTokenExpiresAt)
        return if (iso > 0) iso else jwtExpMs(accessToken)
    }

    fun toJson(): JSONObject {
        val obj = JSONObject()
        obj.put("deviceId", deviceId)
        obj.put("accessToken", accessToken)
        obj.put("accessTokenExpiresAt", accessTokenExpiresAt)
        obj.put("refreshToken", refreshToken)
        obj.put("plan", plan)
        if (accountEmail.isEmpty()) obj.put("account", JSONObject.NULL)
        else obj.put("account", JSONObject().put("email", accountEmail))
        obj.put("label", label)
        return obj
    }

    /** Merge a refresh response into this session, keeping our identity when omitted. */
    fun applyResponse(obj: JSONObject): Session {
        var merged = this
        val fresh = fromResponse(obj)
        if (fresh != null) {
            merged = merged.copy(
                deviceId = fresh.deviceId.ifEmpty { deviceId },
                accessToken = fresh.accessToken.ifEmpty { accessToken },
                accessTokenExpiresAt = fresh.accessTokenExpiresAt.ifEmpty { accessTokenExpiresAt },
                refreshToken = fresh.refreshToken.ifEmpty { refreshToken },
            )
        }
        if (obj.has("plan")) {
            val newPlan = obj.optString("plan")
            if (newPlan.isNotEmpty()) merged = merged.copy(plan = newPlan)
        }
        if (obj.has("account")) {
            val email = when (val account = obj.opt("account")) {
                is JSONObject -> account.optString("email")
                is String -> account
                else -> ""
            }
            merged = merged.copy(accountEmail = email)
        }
        return merged
    }

    companion object {
        fun fromResponse(obj: JSONObject): Session? {
            val accessToken = obj.optString("accessToken")
            if (accessToken.isEmpty()) return null
            val email = when (val account = obj.opt("account")) {
                is JSONObject -> account.optString("email")
                is String -> account
                else -> ""
            }
            return Session(
                deviceId = obj.optString("deviceId"),
                accessToken = accessToken,
                accessTokenExpiresAt = obj.optString("accessTokenExpiresAt"),
                refreshToken = obj.optString("refreshToken"),
                plan = obj.optString("plan").ifEmpty { "free" },
                accountEmail = email,
                label = obj.optString("label"),
            )
        }

        fun fromStored(text: String): Session? = try {
            val obj = JSONObject(text)
            fromResponse(obj)
        } catch (t: Throwable) {
            null
        }
    }
}

fun parseIsoMs(text: String): Long {
    if (text.isEmpty()) return 0
    return try {
        Instant.parse(text).toEpochMilli()
    } catch (t: Throwable) {
        try {
            OffsetDateTime.parse(text).toInstant().toEpochMilli()
        } catch (t2: Throwable) {
            0
        }
    }
}

fun jwtExpMs(jwt: String): Long {
    val parts = jwt.split('.')
    if (parts.size < 2) return 0
    return try {
        val payload = String(
            Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
            Charsets.UTF_8,
        )
        val exp = JSONObject(payload).optDouble("exp", 0.0)
        if (exp > 0) (exp * 1000.0).toLong() else 0
    } catch (t: Throwable) {
        0
    }
}

class SessionStore(context: Context) {
    private val prefs =
        context.applicationContext.getSharedPreferences("zoneblade_prefs", Context.MODE_PRIVATE)

    var session: Session?
        get() = prefs.getString("session", null)?.let { Session.fromStored(it) }
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("session")
            else editor.putString("session", value.toJson().toString())
            editor.apply()
        }

    var country: String
        get() {
            val saved = prefs.getString("country", null)?.uppercase(Locale.ROOT) ?: return "GB"
            return if (Countries.find(saved) != null) saved else "GB"
        }
        set(value) {
            val code = value.uppercase(Locale.ROOT)
            prefs.edit().putString("country", if (Countries.find(code) != null) code else "GB").apply()
        }

    var upstreamProxy: String
        get() = prefs.getString("upstreamProxy", "") ?: ""
        set(value) {
            prefs.edit().putString("upstreamProxy", value.trim()).apply()
        }

    var dnsProvider: String
        get() {
            val key = prefs.getString("dnsProvider", "cloudflare") ?: "cloudflare"
            return VpnFeatures.dnsProviders.firstOrNull { it.key == key }?.key ?: "cloudflare"
        }
        set(value) {
            val key = VpnFeatures.dnsProviders.firstOrNull { it.key == value }?.key ?: "cloudflare"
            prefs.edit().putString("dnsProvider", key).apply()
        }

    var blockQuic: Boolean
        get() = prefs.getBoolean("blockQuic", false)
        set(value) {
            prefs.edit().putBoolean("blockQuic", value).apply()
        }

    var blockIpv6: Boolean
        get() = prefs.getBoolean("blockIpv6", false)
        set(value) {
            prefs.edit().putBoolean("blockIpv6", value).apply()
        }

    var bypassList: String
        get() = prefs.getString("bypassList", "") ?: ""
        set(value) {
            prefs.edit().putString("bypassList", value).apply()
        }

    /** Per-app VPN mode: "off" (all apps), "only" (selected apps use VPN) or "exclude" (selected apps bypass VPN). */
    var perAppMode: String
        get() {
            val saved = prefs.getString("perAppMode", PER_APP_OFF) ?: PER_APP_OFF
            return if (saved == PER_APP_ONLY || saved == PER_APP_EXCLUDE) saved else PER_APP_OFF
        }
        set(value) {
            val mode = if (value == PER_APP_ONLY || value == PER_APP_EXCLUDE) value else PER_APP_OFF
            prefs.edit().putString("perAppMode", mode).apply()
        }

    /** Package names selected for per-app VPN include/exclude rules. */
    var perAppPackages: Set<String>
        get() {
            val saved = prefs.getStringSet("perAppPackages", emptySet()) ?: emptySet()
            return saved.filterTo(LinkedHashSet()) { it.isNotBlank() }
        }
        set(value) {
            val clean = value.filterTo(HashSet()) { it.isNotBlank() }
            prefs.edit().putStringSet("perAppPackages", clean).apply()
        }

    var showPremiumCountries: Boolean
        get() = prefs.getBoolean("showPremiumCountries", false)
        set(value) { prefs.edit().putBoolean("showPremiumCountries", value).apply() }

    var proxyServerMode: Boolean
        get() = prefs.getBoolean("proxyServerMode", false)
        set(value) { prefs.edit().putBoolean("proxyServerMode", value).apply() }
    var proxyServerType: String
        get() = prefs.getString("proxyServerType", PROXY_MIXED) ?: PROXY_MIXED
        set(value) { prefs.edit().putString("proxyServerType", value).apply() }

    var autoCountry: Boolean
        get() = prefs.getBoolean("autoCountry", false)
        set(value) { prefs.edit().putBoolean("autoCountry", value).apply() }

    var autoConnect: Boolean
        get() = prefs.getBoolean("autoConnect", false)
        set(value) {
            prefs.edit().putBoolean("autoConnect", value).apply()
        }

    var language: String
        get() = if (prefs.getString("language", null) == "en") "en" else "fa"
        set(value) {
            prefs.edit().putString("language", if (value == "en") "en" else "fa").apply()
        }

    /** Automatic WARP middle layer when a gateway cannot be reached directly. */
    var warpFallback: Boolean
        get() = prefs.getBoolean("warpFallback", true)
        set(value) { prefs.edit().putBoolean("warpFallback", value).apply() }

    /** Cached WARP registration JSON (see WarpBootstrap), empty when none. */
    var warpRegistration: String
        get() = prefs.getString("warpRegistration", "") ?: ""
        set(value) { prefs.edit().putString("warpRegistration", value).apply() }

    /** Index into WarpBootstrap.ENDPOINTS, advanced when an endpoint fails. */
    var warpEndpointIndex: Int
        get() = prefs.getInt("warpEndpointIndex", 0)
        set(value) { prefs.edit().putInt("warpEndpointIndex", value).apply() }

    var guideSeen: Boolean
        get() = prefs.getBoolean("guideSeen", false)
        set(value) {
            prefs.edit().putBoolean("guideSeen", value).apply()
        }
}

/**
 * Ordered ways to reach the captcha/login service on an unstable network.
 * Evidence order: direct worked on Taha's phone; WARP/MASQUE did not and the
 * bootstrap relay is not deployed, so neither is claimed as an active route.
 * Every attempt is logged in Persian exactly as Taha asked, with its result.
 */
object CaptchaRoutes {
    val names = listOf(
        "مستقیم",
        "مستقیم با اتصال تازه",
        "SNI حروف‌قاطی",
        "DNS تازه (DoH)",
        "پروکسی بالادستی کاربر",
    )

    fun logAttempt(route: String) =
        Log.i(TAG, "در حال استفاده از راه $route برای وصل شدن به سرویس کپچا")

    fun logResult(route: String, result: String) =
        Log.i(TAG, "نتیجه راه $route برای سرویس کپچا: $result")
}

object ApiClient {
    private const val BASE = "https://api.zoneblade.com"
    private const val MIXED_CASE_BASE = "https://Api.ZoneBlade.Com"
    private const val USER_AGENT = "TomatoVPN-Android/0.2.0"

    /** Set by SessionKeeper from settings; empty means no upstream route. */
    @Volatile var upstreamProxyRaw: String = ""

    private fun open(url: String, proxy: Proxy? = null): HttpURLConnection =
        (if (proxy == null) URL(url).openConnection() else URL(url).openConnection(proxy))
            as HttpURLConnection

    private fun requestOnce(
        method: String,
        path: String,
        body: JSONObject?,
        bearer: String?,
        base: String = BASE,
        proxy: Proxy? = null,
        freshConnection: Boolean = false,
        hostHeader: String? = null,
        verifyHost: String? = null,
        timeoutMs: Int = 8000,
    ): JSONObject {
        val conn = open(base + path, proxy)
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs + 4000
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            if (freshConnection) conn.setRequestProperty("Connection", "close")
            if (hostHeader != null) conn.setRequestProperty("Host", hostHeader)
            if (verifyHost != null && conn is HttpsURLConnection) {
                val fallback = HttpsURLConnection.getDefaultHostnameVerifier()
                conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, session ->
                    fallback.verify(verifyHost, session)
                }
            }
            if (bearer != null) conn.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null || method == "POST" || method == "PUT") {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val payload = (body ?: JSONObject()).toString().toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(payload.size)
                conn.outputStream.use { it.write(payload) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val obj = try {
                if (text.isBlank()) JSONObject() else JSONObject(text)
            } catch (t: Throwable) {
                JSONObject()
            }
            if (status !in 200..299) {
                val message = obj.optString("detail")
                    .ifEmpty { obj.optString("title") }
                    .ifEmpty { obj.optString("error") }
                    .ifEmpty { obj.optString("message") }
                    .ifEmpty { "HTTP $status" }
                // Status + path only: never log tokens or bodies.
                Log.w(TAG, "api $method $path -> $status: $message")
                throw ApiException(status, message)
            }
            Log.i(TAG, "api $method $path -> $status")
            return obj
        } finally {
            conn.disconnect()
        }
    }

    /** Resolve api.zoneblade.com through Cloudflare DoH JSON. Null on failure. */
    private fun dohResolveApi(): String? = try {
        val conn = open("https://cloudflare-dns.com/dns-query?name=api.zoneblade.com&type=A")
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.setRequestProperty("Accept", "application/dns-json")
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        val answers = JSONObject(text).optJSONArray("Answer")
        var ip: String? = null
        if (answers != null) {
            for (i in 0 until answers.length()) {
                val a = answers.optJSONObject(i) ?: continue
                if (a.optInt("type") == 1) { ip = a.optString("data"); break }
            }
        }
        ip?.takeIf { it.isNotEmpty() }
    } catch (t: Throwable) {
        Log.w(TAG, "captcha DoH resolve failed: ${t.javaClass.simpleName}")
        null
    }

    private fun upstreamProxy(): Proxy? {
        val parsed = VpnFeatures.parseUpstream(upstreamProxyRaw)
        if (!parsed.configured || !parsed.valid) return null
        val type = when (parsed.scheme) {
            "socks5" -> Proxy.Type.SOCKS
            "http" -> Proxy.Type.HTTP
            else -> return null
        }
        return Proxy(type, InetSocketAddress(parsed.host, parsed.port))
    }

    /**
     * Captcha-service requests (puzzle + register) walk the route chain.
     * 403/429 is a rate limit, not a network failure: stop at once so the
     * human check opens instead of hammering the service through more routes.
     */
    private fun captchaRequest(method: String, path: String, body: JSONObject?): JSONObject {
        val tried = mutableListOf<String>()
        var lastError: Throwable? = null
        val routes: List<Pair<String, () -> JSONObject>> = listOf(
            CaptchaRoutes.names[0] to { requestOnce(method, path, body, null) },
            CaptchaRoutes.names[1] to {
                Thread.sleep(1000)
                requestOnce(method, path, body, null, freshConnection = true)
            },
            CaptchaRoutes.names[2] to {
                Thread.sleep(2000)
                requestOnce(method, path, body, null, base = MIXED_CASE_BASE)
            },
            CaptchaRoutes.names[3] to {
                val ip = dohResolveApi()
                    ?: throw ApiException(0, Loc.t("human_network_error"))
                requestOnce(
                    method, path, body, null,
                    base = "https://$ip",
                    hostHeader = "api.zoneblade.com",
                    verifyHost = "api.zoneblade.com",
                )
            },
            CaptchaRoutes.names[4] to {
                val proxy = upstreamProxy()
                    ?: throw ApiException(0, Loc.t("human_network_error"))
                requestOnce(method, path, body, null, proxy = proxy, timeoutMs = 10000)
            },
        )
        for ((route, attempt) in routes) {
            if (route == CaptchaRoutes.names[4] && upstreamProxy() == null) {
                CaptchaRoutes.logResult(route, "پروکسی بالادستی تنظیم نشده، رد شد")
                continue
            }
            tried.add(route)
            CaptchaRoutes.logAttempt(route)
            try {
                val result = attempt()
                CaptchaRoutes.logResult(route, "موفق")
                return result
            } catch (e: ApiException) {
                CaptchaRoutes.logResult(route, "خطای HTTP ${e.status}")
                if (e.status == 403 || e.status == 429) {
                    throw ApiException(e.status, e.message ?: "", tried.toList())
                }
                lastError = e
            } catch (t: Throwable) {
                val kind = when (t) {
                    is java.net.SocketTimeoutException -> "تایم‌اوت"
                    is javax.net.ssl.SSLException -> "خطای TLS"
                    is java.net.UnknownHostException -> "خطای DNS"
                    else -> t.javaClass.simpleName
                }
                CaptchaRoutes.logResult(route, kind)
                lastError = t
            }
        }
        val status = (lastError as? ApiException)?.status ?: 0
        throw ApiException(
            status,
            Loc.t("human_unstable_network", tried.joinToString("، ")),
            tried.toList(),
        )
    }

    private fun request(
        method: String,
        path: String,
        body: JSONObject?,
        bearer: String?,
    ): JSONObject = requestOnce(method, path, body, bearer, timeoutMs = 15000)

    fun fetchPuzzle(): Pair<String, Int> {
        val obj = captchaRequest("POST", "/api/v1/devices/puzzle", JSONObject())
        val challenge = obj.optString("challenge")
        val bits = obj.optInt("bits", 0)
        if (challenge.isEmpty() || bits <= 0) {
            throw ApiException(0, Loc.t("session_invalid_challenge"))
        }
        return Pair(challenge, bits)
    }

    fun registerDevice(label: String, humanToken: String): JSONObject =
        captchaRequest(
            "POST",
            "/api/v1/devices",
            JSONObject().put("label", label).put("humanToken", humanToken),
        )

    fun refresh(refreshToken: String): JSONObject =
        request("POST", "/api/v1/devices/refresh", JSONObject().put("refreshToken", refreshToken), null)

    fun fetchCurrent(token: String): JSONObject = request("GET", "/api/v1/devices/current", null, token)

    fun requestLinkCode(token: String): JSONObject =
        request("POST", "/api/v1/devices/current/link-code", JSONObject(), token)

    fun signOut(token: String) {
        request("POST", "/api/v1/devices/current/sign-out", JSONObject(), token)
    }
}

private fun hasLeadingZeroBits(digest: ByteArray, bits: Int): Boolean {
    val fullBytes = bits / 8
    val remaining = bits % 8
    for (i in 0 until fullBytes) {
        if (digest[i].toInt() != 0) return false
    }
    if (remaining != 0) {
        val next = digest[fullBytes].toInt() and 0xFF
        val mask = (0xFF shl (8 - remaining)) and 0xFF
        if ((next and mask) != 0) return false
    }
    return true
}

fun solvePuzzleToken(challenge: String, bits: Int): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val prefix = (challenge + ":").toByteArray(Charsets.UTF_8)
    // Bounded: a high-bits puzzle must fall through to the human check
    // (429 path) instead of spinning forever on "solving".
    val deadlineMs = System.currentTimeMillis() + 25_000L
    var n = 0L
    while (true) {
        if (n % 8192L == 0L && n > 0 && System.currentTimeMillis() > deadlineMs) {
            Log.w(TAG, "puzzle solve timed out bits=$bits tries=$n, needs human check")
            throw ApiException(429, Loc.t("err_human_needed"))
        }
        val nonce = java.lang.Long.toString(n, 36)
        digest.reset()
        digest.update(prefix)
        val hash = digest.digest(nonce.toByteArray(Charsets.UTF_8))
        if (hasLeadingZeroBits(hash, bits)) return "puzzle:$challenge:$nonce"
        n++
    }
}

object SessionKeeper {
    private val exec = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())

    data class RefreshResult(
        val session: Session?,
        val error: String = "",
        val signedOut: Boolean = false,
        val suspended: Boolean = false,
    )

    interface RegisterCallback {
        fun onProgress(message: String)
        fun onFinished(session: Session?, error: String?)
        fun onNeedsHumanCheck(message: String)
    }

    fun deviceLabel(): String {
        val maker = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        val name = listOf(maker, model).filter { it.isNotEmpty() }.joinToString(" ")
        return ("Tomato VPN Android (" + name.ifEmpty { "device" } + ")").take(80)
    }

    fun ensureBlocking(
        context: Context,
        force: Boolean = false,
        minRemainingMs: Long = 10 * 60 * 1000L,
    ): RefreshResult {
        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        synchronized(lock) {
            val session = store.session ?: return RefreshResult(null, signedOut = true)
            val now = System.currentTimeMillis()
            val exp = session.expiresAtMs()
            val needsRefresh = force || exp <= 0 || exp - now <= minRemainingMs
            if (!needsRefresh) return RefreshResult(session)
            if (session.refreshToken.isEmpty()) {
                if (exp > now + 30_000L) return RefreshResult(session)
                store.session = null
                return RefreshResult(null, signedOut = true)
            }
            return try {
                val obj = ApiClient.refresh(session.refreshToken)
                val merged = session.applyResponse(obj)
                if (!merged.isValid()) {
                    RefreshResult(session, error = Loc.t("session_incomplete"))
                } else {
                    store.session = merged
                    RefreshResult(merged)
                }
            } catch (e: ApiException) {
                if (e.status == 401) {
                    store.session = null
                    RefreshResult(null, signedOut = true)
                } else if (e.status == 403) {
                    store.session = null
                    RefreshResult(null, error = Loc.serverMessage(e.message, "session_suspended"), suspended = true)
                } else {
                    RefreshResult(session, error = Loc.serverMessage(e.message, "session_refresh_failed"))
                }
            } catch (t: Throwable) {
                RefreshResult(session, error = t.message ?: Loc.t("session_refresh_failed"))
            }
        }
    }

    fun ensure(
        context: Context,
        force: Boolean = false,
        minRemainingMs: Long = 10 * 60 * 1000L,
        callback: (RefreshResult) -> Unit,
    ) {
        val appContext = context.applicationContext
        exec.execute {
            val result = ensureBlocking(appContext, force, minRemainingMs)
            main.post { callback(result) }
        }
    }

    fun registerWithPuzzle(context: Context, callback: RegisterCallback) {
        val appContext = context.applicationContext
        ApiClient.upstreamProxyRaw = SessionStore(appContext).upstreamProxy
        exec.execute {
            fun progress(message: String) = main.post { callback.onProgress(message) }
            fun finish(session: Session?, error: String?) = main.post { callback.onFinished(session, error) }
            try {
                progress(Loc.t("busy_challenge"))
                val (challenge, bits) = ApiClient.fetchPuzzle()
                if (challenge.length < 16 || bits < 1 || bits > 32) {
                    finish(null, Loc.t("session_invalid_challenge"))
                    return@execute
                }
                progress(Loc.t("busy_solving"))
                val token = solvePuzzleToken(challenge, bits)
                progress(Loc.t("busy_registering"))
                val label = deviceLabel()
                val session = Session.fromResponse(ApiClient.registerDevice(label, token))
                if (session == null || !session.isValid()) {
                    finish(null, Loc.t("session_incomplete"))
                    return@execute
                }
                val stored = session.copy(label = label)
                SessionStore(appContext).session = stored
                finish(stored, null)
            } catch (e: ApiException) {
                if (e.status == 403 || e.status == 429) {
                    Log.w(TAG, "puzzle registration blocked (${e.status}), opening human check")
                    main.post { callback.onNeedsHumanCheck(e.message ?: "") }
                } else {
                    finish(null, Loc.serverMessage(e.message, "err_registration_failed"))
                }
            } catch (t: Throwable) {
                finish(null, t.message ?: Loc.t("err_registration_failed"))
            }
        }
    }

    fun registerWithHumanToken(context: Context, token: String, callback: RegisterCallback) {
        val appContext = context.applicationContext
        ApiClient.upstreamProxyRaw = SessionStore(appContext).upstreamProxy
        exec.execute {
            main.post { callback.onProgress(Loc.t("busy_registering")) }
            try {
                val trimmed = token.trim()
                if (trimmed.isEmpty()) {
                    main.post { callback.onFinished(null, Loc.t("session_human_token_empty")) }
                    return@execute
                }
                val label = deviceLabel()
                val session = Session.fromResponse(ApiClient.registerDevice(label, trimmed))
                if (session == null || !session.isValid()) {
                    main.post { callback.onFinished(null, Loc.t("session_incomplete")) }
                    return@execute
                }
                val stored = session.copy(label = label)
                SessionStore(appContext).session = stored
                main.post { callback.onFinished(stored, null) }
            } catch (e: ApiException) {
                if (e.status == 403 || e.status == 429) {
                    // Turnstile tokens are single-use and short-lived: a
                    // rejected/expired token needs a fresh human check,
                    // not a dead-end error. User can cancel the activity.
                    Log.w(TAG, "human token rejected (${e.status}), reopening human check")
                    main.post { callback.onNeedsHumanCheck(e.message ?: "") }
                } else {
                    main.post { callback.onFinished(null, Loc.serverMessage(e.message, "err_registration_failed")) }
                }
            } catch (t: Throwable) {
                main.post { callback.onFinished(null, t.message ?: Loc.t("err_registration_failed")) }
            }
        }
    }
}
