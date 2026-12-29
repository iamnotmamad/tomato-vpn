package io.zoneblade.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.OsConstants
import android.util.Log
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterface as LibNetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification as LibNotification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.RoutePrefix
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface as JavaNetworkInterface
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

object VpnState {
    @Volatile var running = false
    @Volatile var connecting = false
    @Volatile var country = "GB"
    @Volatile var error = ""
    @Volatile var exitIp = ""
    @Volatile var exitCountry = ""

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
        listener()
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun changed() {
        val snapshot = listeners.toList()
        if (Looper.myLooper() == Looper.getMainLooper()) {
            snapshot.forEach { it() }
        } else {
            main.post { snapshot.forEach { it() } }
        }
    }
}

private class StringListIterator(private val items: List<String>) : StringIterator {
    private var index = 0
    override fun hasNext(): Boolean = index < items.size
    override fun len(): Int = items.size
    override fun next(): String = items[index++]
}

class ZoneBladeVpnService : VpnService(), PlatformInterface {
    companion object {
        const val ACTION_CONNECT = "io.zoneblade.android.action.CONNECT"
        const val ACTION_RELOAD = "io.zoneblade.android.action.RELOAD"
        const val ACTION_STOP = "io.zoneblade.android.action.STOP"
        const val EXTRA_COUNTRY = "country"
        private const val TAG = "TomatoVPNVpn"
        private const val CHANNEL_ID = "zoneblade-vpn"
        private const val NOTIFICATION_ID = 51
        private val mainHandler = Handler(Looper.getMainLooper())

        fun countryName(code: String): String = Countries.name(code)

        /** Falls back to GB when the requested location is unknown or Premium-only on a free plan. */
        fun allowedCountry(session: Session?, requested: String): String {
            val cc = requested.uppercase(Locale.ROOT)
            if (Countries.find(cc) == null) return "GB"
            if (session == null) return cc
            if (!session.isPremium() && !Countries.isFree(cc)) return "GB"
            return cc
        }

        @Volatile private var setupDone = false
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val exitExecutor = Executors.newSingleThreadExecutor()

    private var commandServer: CommandServer? = null
    private var tunPfd: ParcelFileDescriptor? = null
    @Volatile private var lastToken: String = ""
    @Volatile private var lastPerAppSignature: String = ""
    @Volatile private var exitCheckSeq: Int = 0
    private var defaultListener: InterfaceUpdateListener? = null
    private var monitorCallback: ConnectivityManager.NetworkCallback? = null
    private val trackedNetworks = LinkedHashMap<Network, NetState>()
    @Volatile private var destroyed = false

    private data class NetState(
        val name: String,
        val index: Int,
        val expensive: Boolean,
        val constrained: Boolean,
        val validated: Boolean,
        val priority: Int,
    )

    private val tokenTicker = object : Runnable {
        override fun run() {
            mainHandler.postDelayed(this, 5 * 60 * 1000L)
            runOnExecutor { refreshTokenIfNeeded() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Loc.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                Loc.t("notif_channel_name"),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = Loc.t("notif_channel_desc")
                setShowBadge(false)
            },
        )
        mainHandler.postDelayed(tokenTicker, 5 * 60 * 1000L)
    }

    override fun onBind(intent: Intent?): IBinder? = super.onBind(intent)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            ACTION_CONNECT, ACTION_RELOAD, null -> {
                val requested = (intent?.getStringExtra(EXTRA_COUNTRY) ?: SessionStore(this).country)
                    .uppercase(Locale.ROOT)
                val store = SessionStore(this)
                val country = allowedCountry(store.session, requested)
                store.country = country
                VpnState.country = country
                VpnState.error = ""
                if (!VpnState.running) VpnState.connecting = true
                VpnState.changed()
                startForegroundCompat(
                    buildNotification(
                        if (VpnState.running) Loc.t("notif_updating")
                        else Loc.t("notif_connecting", countryName(country)),
                    ),
                )
                connectJob(country)
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        stopVpn()
    }

    override fun onDestroy() {
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        exitCheckSeq++
        unregisterMonitor()
        val server = commandServer
        commandServer = null
        if (server != null) {
            try {
                executor.execute {
                    try {
                        server.closeService()
                    } catch (t: Throwable) {
                        Log.w(TAG, "closeService", t)
                    }
                    try {
                        server.close()
                    } catch (t: Throwable) {
                        Log.w(TAG, "close server", t)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "executor rejected close", t)
            }
        }
        closeTun()
        executor.shutdown()
        exitExecutor.shutdown()
        VpnState.running = false
        VpnState.connecting = false
        VpnState.changed()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // Lifecycle helpers

    private fun runOnExecutor(task: () -> Unit) {
        try {
            executor.execute(task)
        } catch (t: Throwable) {
            Log.w(TAG, "executor rejected task", t)
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "startForeground", t)
        }
    }

    private fun stopForegroundCompat() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (t: Throwable) {
            Log.w(TAG, "stopForeground", t)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPending = PendingIntent.getService(
            this,
            1,
            Intent(this, ZoneBladeVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnect = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_stat),
            Loc.t("notif_disconnect"),
            stopPending,
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(Loc.brand())
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(disconnect)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun connectJob(country: String) {
        runOnExecutor {
            try {
                if (!VpnState.running) VpnState.connecting = true
                val result = SessionKeeper.ensureBlocking(
                    this,
                    force = false,
                    minRemainingMs = 5 * 60 * 1000L,
                )
                val session = result.session
                if (session == null) {
                    val message = when {
                        result.suspended -> result.error.ifEmpty { Loc.t("err_suspended") }
                        result.error.isNotEmpty() -> result.error
                        else -> Loc.t("vpn_need_setup")
                    }
                    failConnect(message)
                    return@runOnExecutor
                }
                if (!session.isValid()) {
                    failConnect(Loc.t("vpn_session_incomplete"))
                    return@runOnExecutor
                }
                if (result.error.isNotEmpty() &&
                    session.expiresAtMs() <= System.currentTimeMillis() + 5000L
                ) {
                    failConnect(result.error)
                    return@runOnExecutor
                }
                val store = SessionStore(this)
                val perApp = currentPerAppPlan(store)
                // Android can only apply per-app allow/disallow rules when the
                // VpnService interface is established, so a change must tear
                // the tunnel down and rebuild it instead of a soft reload.
                if (VpnState.running && lastPerAppSignature != perApp.signature) {
                    tearDownEngine()
                }
                ensureServer()
                val activeCountry = allowedCountry(session, country)
                if (activeCountry != country) store.country = activeCountry
                val config = buildConfig(session, activeCountry)
                commandServer!!.startOrReloadService(
                    config.toString(),
                    buildOverrideOptions(perApp),
                )
                lastPerAppSignature = perApp.signature
                lastToken = session.accessToken
                VpnState.running = true
                VpnState.connecting = false
                VpnState.error = ""
                VpnState.country = activeCountry
                VpnState.changed()
                mainHandler.post {
                    if (!destroyed) {
                        startForegroundCompat(
                            buildNotification(Loc.t("notif_connected", countryName(activeCountry))),
                        )
                    }
                }
                scheduleExitCheck()
            } catch (t: Throwable) {
                Log.e(TAG, "connect failed", t)
                failConnect(friendlyError(t))
            }
        }
    }

    private fun friendlyError(t: Throwable): String {
        val text = (t.message ?: "").lowercase(Locale.ROOT)
        if (t is UnsatisfiedLinkError || t is NoClassDefFoundError ||
            text.contains("libbox") || text.contains("gojni") || text.contains("findlibrary")
        ) {
            return Loc.t("vpn_unsupported_arch")
        }
        return t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
    }

    private fun failConnect(message: String) {
        try {
            commandServer?.closeService()
        } catch (t: Throwable) {
            Log.w(TAG, "closeService after failure", t)
        }
        exitCheckSeq++
        VpnState.running = false
        VpnState.connecting = false
        VpnState.exitIp = ""
        VpnState.exitCountry = ""
        VpnState.error = message
        VpnState.changed()
        mainHandler.post {
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun stopVpn(finalError: String = "") {
        exitCheckSeq++
        runOnExecutor {
            tearDownEngine()
            VpnState.running = false
            VpnState.connecting = false
            VpnState.exitIp = ""
            VpnState.exitCountry = ""
            VpnState.error = finalError
            VpnState.changed()
            mainHandler.post {
                stopForegroundCompat()
                stopSelf()
            }
        }
    }

    /** Closes the running libbox service, command server and TUN device. */
    private fun tearDownEngine() {
        try {
            commandServer?.closeService()
        } catch (t: Throwable) {
            Log.w(TAG, "closeService", t)
        }
        try {
            commandServer?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "close server", t)
        }
        commandServer = null
        lastPerAppSignature = ""
        closeTun()
    }

    private fun closeTun() {
        try {
            tunPfd?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "close tun", t)
        }
        tunPfd = null
    }

    private data class PerAppPlan(val mode: String, val packages: List<String>, val signature: String)

    private fun currentPerAppPlan(store: SessionStore): PerAppPlan {
        val mode = store.perAppMode
        if (mode == PER_APP_OFF) return PerAppPlan(PER_APP_OFF, emptyList(), PER_APP_OFF)
        val packages = store.perAppPackages
            .asSequence()
            .filter { it.isNotBlank() && it != packageName }
            .filter { pkg ->
                try {
                    packageManager.getApplicationInfo(pkg, 0)
                    true
                } catch (t: Throwable) {
                    false
                }
            }
            .sorted()
            .toList()
        // An empty "only" selection would block every other app, so fall back
        // to a plain, unrestricted VPN until the user picks apps.
        if (packages.isEmpty()) return PerAppPlan(PER_APP_OFF, emptyList(), PER_APP_OFF)
        return PerAppPlan(mode, packages, mode + ":" + packages.joinToString(","))
    }

    private fun buildOverrideOptions(plan: PerAppPlan): OverrideOptions {
        val options = OverrideOptions()
        options.setAutoRedirect(false)
        val include = if (plan.mode == PER_APP_ONLY) plan.packages else emptyList()
        val exclude = if (plan.mode == PER_APP_EXCLUDE) plan.packages else emptyList()
        options.setIncludePackage(StringListIterator(include))
        options.setExcludePackage(StringListIterator(exclude))
        return options
    }

    private fun refreshTokenIfNeeded() {
        if (!VpnState.running && !VpnState.connecting) return
        val result = SessionKeeper.ensureBlocking(
            this,
            force = false,
            minRemainingMs = 15 * 60 * 1000L,
        )
        if (result.suspended) {
            stopVpn(result.error.ifEmpty { Loc.t("err_suspended") })
            return
        }
        if (result.signedOut) {
            stopVpn(Loc.t("vpn_signed_out"))
            return
        }
        val session = result.session ?: return
        if (VpnState.running && session.accessToken != lastToken && session.isValid()) {
            try {
                val store = SessionStore(this)
                val activeCountry = allowedCountry(session, VpnState.country)
                if (activeCountry != VpnState.country) {
                    store.country = activeCountry
                    VpnState.country = activeCountry
                }
                val perApp = currentPerAppPlan(store)
                if (lastPerAppSignature != perApp.signature) {
                    tearDownEngine()
                }
                ensureServer()
                val config = buildConfig(session, activeCountry)
                commandServer?.startOrReloadService(
                    config.toString(),
                    buildOverrideOptions(perApp),
                )
                lastPerAppSignature = perApp.signature
                lastToken = session.accessToken
                VpnState.changed()
                mainHandler.post {
                    if (!destroyed) {
                        startForegroundCompat(
                            buildNotification(Loc.t("notif_connected", countryName(activeCountry))),
                        )
                    }
                }
                scheduleExitCheck()
            } catch (t: Throwable) {
                Log.w(TAG, "token reload failed", t)
            }
        }
    }

    // ---------------------------------------------------------------------
    // libbox setup and config

    private fun ensureSetup() {
        if (setupDone) return
        val working = File(filesDir, "working").apply { mkdirs() }
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "0.2.0"
        } catch (t: Throwable) {
            "0.1.0"
        }
        val options = SetupOptions()
        options.setBasePath(filesDir.absolutePath)
        options.setWorkingPath(working.absolutePath)
        options.setTempPath(cacheDir.absolutePath)
        options.setFixAndroidStack(true)
        options.setLogMaxLines(3000)
        options.setDebug(true)
        options.setAppVersion(versionName)
        options.setAppMarketingVersion(versionName)
        options.setOomKillerEnabled(false)
        options.setPowerReportEnabled(false)
        options.setCrashReportSource("")
        options.setPlatformMetadata("")
        Libbox.setup(options)
        setupDone = true
    }

    private fun ensureServer() {
        if (commandServer != null) return
        ensureSetup()
        val server = Libbox.newCommandServer(CommandHandler(), this)
        server.start()
        commandServer = server
    }

    private fun isFakeIp(ip: String?): Boolean {
        if (ip == null) return true
        return ip.startsWith("198.18.") || ip.startsWith("198.19.")
    }

    private fun isIpLiteral(host: String): Boolean =
        host.contains(':') || host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))

    private fun openOnUnderlying(url: String): HttpURLConnection? {
        return try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val network = cm?.let { mgr ->
                mgr.allNetworks.firstOrNull { n ->
                    val caps = mgr.getNetworkCapabilities(n) ?: return@firstOrNull false
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                        !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                }
            }
            val connection =
                if (network != null) network.openConnection(URL(url)) else URL(url).openConnection()
            connection as HttpURLConnection
        } catch (t: Throwable) {
            Log.w(TAG, "DoH open failed", t)
            null
        }
    }

    /**
     * Resolves a public hostname over DNS-over-HTTPS to an IP literal. This avoids local
     * fake-IP DNS resolvers (used by some host VPNs) that hand out unroutable 198.18.0.0/15
     * addresses to the emulator/app and make the gateway unreachable.
     */
    private fun resolveViaDoh(host: String): String? {
        val encoded = URLEncoder.encode(host, "UTF-8")
        val endpoints = listOf(
            "https://1.1.1.1/dns-query?name=$encoded&type=A",
            "https://8.8.8.8/resolve?name=$encoded&type=A",
        )
        for (url in endpoints) {
            val conn = openOnUnderlying(url) ?: continue
            try {
                conn.connectTimeout = 4000
                conn.readTimeout = 4000
                conn.useCaches = false
                conn.setRequestProperty("Accept", "application/dns-json")
                if (conn.responseCode !in 200..299) continue
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val answers = JSONObject(text).optJSONArray("Answer") ?: continue
                for (i in 0 until answers.length()) {
                    val answer = answers.optJSONObject(i) ?: continue
                    if (answer.optInt("type") != 1) continue
                    val data = answer.optString("data").trim()
                    if (data.isNotEmpty() && !isFakeIp(data)) return data
                }
            } catch (t: Throwable) {
                Log.w(TAG, "DoH resolve failed for $host: ${t.message}")
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun resolveHost(host: String, label: String): String {
        if (isIpLiteral(host)) return host
        resolveViaDoh(host)?.let { return it }
        val all = try {
            InetAddress.getAllByName(host)
        } catch (t: Throwable) {
            throw IOException(Loc.t("vpn_unresolved_host", label, host, t.message ?: Loc.t("vpn_dns_error")))
        }
        val v4 = all.filterIsInstance<Inet4Address>().firstOrNull { !isFakeIp(it.hostAddress) }
        val chosen = v4 ?: all.firstOrNull { !isFakeIp(it.hostAddress) }
        if (chosen == null) {
            throw IOException(Loc.t("vpn_dns_unroutable", label, host))
        }
        return chosen.hostAddress ?: throw IOException(Loc.t("vpn_unresolved_host", label, host, Loc.t("vpn_dns_error")))
    }

    private fun buildConfig(session: Session, country: String): JSONObject {
        val cc = allowedCountry(session, country)
        val host = cc.lowercase(Locale.ROOT) +
            if (session.isPremium()) ".gw.zoneblade.com" else ".free.zoneblade.com"
        val address = resolveHost(host, Loc.t("vpn_gateway_label"))

        val store = SessionStore(this)
        val upstream = VpnFeatures.parseUpstream(store.upstreamProxy)
        if (upstream.configured && !upstream.valid) {
            throw IOException(Loc.t("vpn_upstream_invalid", upstream.error))
        }
        val hasUpstream = upstream.configured && upstream.valid
        val bypass = VpnFeatures.parseBypass(store.bypassList)
        val hasBypass = bypass.domains.isNotEmpty() || bypass.cidrs.isNotEmpty()
        val blockQuic = store.blockQuic
        val blockIpv6 = store.blockIpv6
        val provider = VpnFeatures.dnsProvider(store.dnsProvider)

        val tls = JSONObject()
            .put("enabled", true)
            .put("server_name", host)
        val outbound = JSONObject()
            .put("type", "http")
            .put("tag", "zb")
            .put("server", address)
            .put("server_port", 443)
            .put("username", session.accessToken)
            .put("password", "country-$cc")
            .put("tls", tls)
        if (hasUpstream) outbound.put("detour", "upstream")
        val outbounds = JSONArray().put(outbound)
        if (hasUpstream) {
            val upstreamAddress = resolveHost(upstream.host, Loc.t("vpn_upstream_label"))
            val hop = JSONObject()
                .put("tag", "upstream")
                .put("type", if (upstream.scheme == "socks5") "socks" else "http")
                .put("server", upstreamAddress)
                .put("server_port", upstream.port)
            if (upstream.scheme == "socks5") hop.put("version", "5")
            if (upstream.scheme == "https") {
                hop.put(
                    "tls",
                    JSONObject()
                        .put("enabled", true)
                        .put("server_name", upstream.host),
                )
            }
            if (upstream.username.isNotEmpty()) hop.put("username", upstream.username)
            if (upstream.password.isNotEmpty()) hop.put("password", upstream.password)
            outbounds.put(hop)
        }
        outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))

        val tun = JSONObject()
            .put("type", "tun")
            .put("tag", "tun-in")
            .put("address", JSONArray().put("172.31.255.1/30"))
            .put("auto_route", true)
            .put("strict_route", true)
            .put("mtu", 1500)
            .put("stack", "mixed")
        val dns = JSONObject()
            .put(
                "servers",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("type", "https")
                            .put("tag", "doh")
                            .put("server", provider.server)
                            .put("detour", "zb")
                            .put(
                                "tls",
                                JSONObject()
                                    .put("enabled", true)
                                    .put("server_name", provider.serverName),
                            ),
                    )
                    .put(JSONObject().put("type", "local").put("tag", "local")),
            )
            .put("final", "doh")
        if (blockIpv6) dns.put("strategy", "ipv4_only")

        val rules = JSONArray()
        if (blockQuic) {
            rules.put(JSONObject().put("protocol", "quic").put("action", "reject"))
        }
        if (blockIpv6) {
            rules.put(
                JSONObject()
                    .put("ip_cidr", JSONArray().put("::/0"))
                    .put("action", "reject"),
            )
        }
        if (bypass.domains.isNotEmpty()) {
            val suffixes = JSONArray()
            bypass.domains.forEach { suffixes.put(it) }
            rules.put(JSONObject().put("domain_suffix", suffixes).put("outbound", "direct"))
        }
        if (bypass.cidrs.isNotEmpty()) {
            val cidrs = JSONArray()
            bypass.cidrs.forEach { cidrs.put(it) }
            rules.put(JSONObject().put("ip_cidr", cidrs).put("outbound", "direct"))
        }
        rules.put(JSONObject().put("ip_is_private", true).put("outbound", "direct"))
        val route = JSONObject()
            .put("auto_detect_interface", true)
            .put("default_domain_resolver", "local")
            .put("rules", rules)
            .put("final", "zb")
        return JSONObject()
            .put("log", JSONObject().put("level", "warn"))
            .put("inbounds", JSONArray().put(tun))
            .put("outbounds", outbounds)
            .put("dns", dns)
            .put("route", route)
    }

    // ---------------------------------------------------------------------
    // Exit IP check (runs through our own TUN, so it sees the real exit)

    private fun scheduleExitCheck() {
        val seq = ++exitCheckSeq
        VpnState.exitIp = ""
        VpnState.exitCountry = ""
        VpnState.changed()

        fun attempt(n: Int) {
            if (seq != exitCheckSeq) return
            mainHandler.postDelayed({
                if (seq != exitCheckSeq || destroyed) return@postDelayed
                try {
                    exitExecutor.execute {
                        if (seq != exitCheckSeq) return@execute
                        val result = fetchExitIp()
                        mainHandler.post {
                            if (seq != exitCheckSeq || destroyed) return@post
                            if (result != null) {
                                VpnState.exitIp = result.first
                                VpnState.exitCountry = result.second
                                VpnState.changed()
                            } else if (n < 1) {
                                attempt(n + 1)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "exit executor rejected", t)
                }
            }, if (n == 0) 1200L else 1500L)
        }
        attempt(0)
    }

    private fun fetchExitIp(): Pair<String, String>? {
        val conn = URL("https://api.country.is/").openConnection() as HttpURLConnection
        try {
            // A fresh TLS handshake to some gateway regions can take several
            // seconds, so keep the check patient enough to report the exit IP.
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "TomatoVPN-Android/0.2.0")
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val obj = JSONObject(text)
            val ip = obj.optString("ip")
            if (ip.isEmpty()) return null
            return Pair(ip, obj.optString("country").uppercase(Locale.ROOT))
        } catch (t: Throwable) {
            return null
        } finally {
            conn.disconnect()
        }
    }

    // ---------------------------------------------------------------------
    // CommandServerHandler

    private inner class CommandHandler : CommandServerHandler {
        override fun connectSSHAgent(): Int = throw UnsupportedOperationException("SSH agent is not supported")

        override fun getSystemProxyStatus(): SystemProxyStatus {
            val status = SystemProxyStatus()
            status.setAvailable(false)
            status.setEnabled(false)
            return status
        }

        override fun serviceReload() {
            startService(
                Intent(this@ZoneBladeVpnService, ZoneBladeVpnService::class.java).apply {
                    action = ACTION_RELOAD
                    putExtra(EXTRA_COUNTRY, SessionStore(this@ZoneBladeVpnService).country)
                },
            )
        }

        override fun serviceStop() {
            mainHandler.post { stopVpn() }
        }

        override fun setSystemProxyEnabled(enabled: Boolean) {}

        override fun triggerNativeCrash() {
            throw UnsupportedOperationException("crash trigger is not supported")
        }

        override fun writeDebugMessage(message: String) {
            Log.d(TAG, message)
        }
    }

    // ---------------------------------------------------------------------
    // PlatformInterface

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        protect(fd)
    }

    override fun openTun(options: TunOptions): Int {
        if (prepare(this) != null) throw IllegalStateException("VPN permission is missing")
        val builder = Builder()
            .setSession(Loc.brand())
            .setMtu(options.getMTU())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        var hasInet4 = false
        var hasInet6 = false
        forEachPrefix(options.getInet4Address()) { prefix ->
            builder.addAddress(prefix.address(), prefix.prefix())
            hasInet4 = true
        }
        forEachPrefix(options.getInet6Address()) { prefix ->
            builder.addAddress(prefix.address(), prefix.prefix())
            hasInet6 = true
        }

        if (options.getAutoRoute()) {
            val dnsMode = options.getDNSMode()?.value ?: ""
            if (dnsMode != Libbox.DNSModeDisabled) {
                forEachString(options.getDNSServerAddress()) { server ->
                    builder.addDnsServer(server)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var added4 = false
                var added6 = false
                forEachPrefix(options.getInet4RouteAddress()) { prefix ->
                    builder.addRoute(IpPrefix(InetAddress.getByName(prefix.address()), prefix.prefix()))
                    added4 = true
                }
                if (!added4 && hasInet4) builder.addRoute("0.0.0.0", 0)
                forEachPrefix(options.getInet6RouteAddress()) { prefix ->
                    builder.addRoute(IpPrefix(InetAddress.getByName(prefix.address()), prefix.prefix()))
                    added6 = true
                }
                if (!added6 && hasInet6) builder.addRoute("::", 0)
                forEachPrefix(options.getInet4RouteExcludeAddress()) { prefix ->
                    builder.excludeRoute(
                        IpPrefix(InetAddress.getByName(prefix.address()), prefix.prefix()),
                    )
                }
                forEachPrefix(options.getInet6RouteExcludeAddress()) { prefix ->
                    builder.excludeRoute(
                        IpPrefix(InetAddress.getByName(prefix.address()), prefix.prefix()),
                    )
                }
            } else {
                forEachPrefix(options.getInet4RouteRange()) { prefix ->
                    builder.addRoute(prefix.address(), prefix.prefix())
                }
                forEachPrefix(options.getInet6RouteRange()) { prefix ->
                    builder.addRoute(prefix.address(), prefix.prefix())
                }
            }
            forEachString(options.getIncludePackage()) { pkg ->
                if (pkg != packageName) {
                    try {
                        builder.addAllowedApplication(pkg)
                    } catch (e: PackageManager.NameNotFoundException) {
                        Log.w(TAG, "include package $pkg is not installed")
                    }
                }
            }
            forEachString(options.getExcludePackage()) { pkg ->
                if (pkg != packageName) {
                    try {
                        builder.addDisallowedApplication(pkg)
                    } catch (e: PackageManager.NameNotFoundException) {
                        Log.w(TAG, "exclude package $pkg is not installed")
                    }
                }
            }
        }

        val pfd = builder.establish()
            ?: throw IllegalStateException("Android refused to establish the VPN interface")
        val previous = tunPfd
        tunPfd = pfd
        if (previous != null) {
            try {
                previous.close()
            } catch (t: Throwable) {
                Log.w(TAG, "close previous tun", t)
            }
        }
        return pfd.fd
    }

    private fun forEachString(iterator: StringIterator?, block: (String) -> Unit) {
        if (iterator == null) return
        while (iterator.hasNext()) block(iterator.next())
    }

    private fun forEachPrefix(iterator: RoutePrefixIterator?, block: (RoutePrefix) -> Unit) {
        if (iterator == null) return
        while (iterator.hasNext()) block(iterator.next())
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val result = ArrayList<LibNetworkInterface>()
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val javaIfs = JavaNetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                val lp = cm.getLinkProperties(network) ?: continue
                val name = lp.interfaceName ?: continue
                val jif = javaIfs.firstOrNull { it.name == name } ?: continue
                val type = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                    else -> Libbox.InterfaceTypeOther
                }
                var flags = 0
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    flags = flags or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
                }
                if (jif.isLoopback) flags = flags or OsConstants.IFF_LOOPBACK
                if (jif.isPointToPoint) flags = flags or OsConstants.IFF_POINTOPOINT
                if (jif.supportsMulticast()) flags = flags or OsConstants.IFF_MULTICAST
                // netip.MustParsePrefix on the Go side rejects IPv6 zone ids
                // ("fe80::...%eth0/64"), which Java appends for scoped addresses.
                val addresses = jif.interfaceAddresses.mapNotNull { ia ->
                    ia.address?.hostAddress?.substringBefore('%')?.let {
                        "${it.removePrefix("/")}/${ia.networkPrefixLength}"
                    }
                }
                val dns = lp.dnsServers.mapNotNull { it.hostAddress?.substringBefore('%') }
                val gateway = lp.routes
                    .filter { it.destination.prefixLength == 0 }
                    .mapNotNull { it.gateway }
                    .filterNot { it.isAnyLocalAddress }
                    .mapNotNull { it.hostAddress?.substringBefore('%') }
                val item = LibNetworkInterface()
                item.setIndex(jif.index)
                item.setMTU(try {
                    jif.mtu
                } catch (t: Throwable) {
                    1500
                })
                item.setName(name)
                item.setAddresses(StringListIterator(addresses))
                item.setFlags(flags)
                item.setType(type)
                item.setDNSServer(StringListIterator(dns))
                item.setGateway(StringListIterator(gateway))
                item.setMetered(!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
                result.add(item)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "getInterfaces", t)
        }
        return object : NetworkInterfaceIterator {
            private var index = 0
            override fun hasNext(): Boolean = index < result.size
            override fun next(): LibNetworkInterface = result[index++]
        }
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        if (listener == null) return
        mainHandler.post {
            if (destroyed) return@post
            unregisterMonitor()
            defaultListener = listener
            trackedNetworks.clear()
            val cm = getSystemService(ConnectivityManager::class.java)
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = trackNetwork(network)
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                    trackNetwork(network)
                override fun onLost(network: Network) {
                    trackedNetworks.remove(network)
                    publishDefaultInterface()
                }
            }
            monitorCallback = callback
            try {
                cm.registerNetworkCallback(request, callback)
            } catch (t: Throwable) {
                Log.w(TAG, "registerNetworkCallback", t)
                publishDefaultInterface()
            }
        }
    }

    private fun trackNetwork(network: Network) {
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(network)
            val lp = cm.getLinkProperties(network)
            if (caps == null || lp == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                trackedNetworks.remove(network)
                publishDefaultInterface()
                return
            }
            val name = lp.interfaceName ?: return
            val index = JavaNetworkInterface.getByName(name)?.index ?: return
            val priority = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 0
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 1
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 2
                else -> 3
            }
            trackedNetworks[network] = NetState(
                name = name,
                index = index,
                expensive = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                constrained = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED),
                validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                priority = priority,
            )
            publishDefaultInterface()
        } catch (t: Throwable) {
            Log.w(TAG, "trackNetwork", t)
        }
    }

    private fun publishDefaultInterface() {
        val listener = defaultListener ?: return
        val best = trackedNetworks.values.sortedWith(
            compareByDescending<NetState> { it.validated }
                .thenBy { it.priority }
                .thenBy { it.index },
        ).firstOrNull()
        try {
            if (best != null) {
                listener.updateDefaultInterface(best.name, best.index, best.expensive, best.constrained)
            } else {
                listener.updateDefaultInterface("", -1, false, false)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "updateDefaultInterface", t)
        }
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        mainHandler.post {
            if (listener == null || defaultListener === listener) unregisterMonitor()
        }
    }

    private fun unregisterMonitor() {
        val callback = monitorCallback
        monitorCallback = null
        defaultListener = null
        trackedNetworks.clear()
        if (callback != null) {
            try {
                getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback)
            } catch (t: Throwable) {
                Log.w(TAG, "unregisterNetworkCallback", t)
            }
        }
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw UnsupportedOperationException("connection owner lookup requires Android 10")
        }
        val uid = getSystemService(ConnectivityManager::class.java).getConnectionOwnerUid(
            ipProtocol,
            InetSocketAddress(sourceAddress, sourcePort),
            InetSocketAddress(destinationAddress, destinationPort),
        )
        if (uid == Process.INVALID_UID) throw IllegalStateException("connection owner not found")
        val owner = ConnectionOwner()
        owner.setUserId(uid)
        owner.setUserName(packageManager.getNameForUid(uid) ?: "")
        owner.setProcessPath("")
        val names = packageManager.getPackagesForUid(uid)?.toList() ?: emptyList()
        owner.setAndroidPackageNames(StringListIterator(names))
        return owner
    }

    override fun localDNSTransport(): LocalDNSTransport? = null

    override fun readWIFIState(): WIFIState = WIFIState("", "")

    override fun sendNotification(notification: LibNotification) {}

    override fun cancelNotification(identifier: String, typeID: Int) {}

    override fun clearDNSCache() {}

    override fun registerMyInterface(name: String) {}

    override fun underNetworkExtension(): Boolean = false

    override fun underAppStore(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun usePlatformBridge(): Boolean = false

    override fun usePlatformShell(): Boolean = false

    override fun checkPlatformShell() {}

    override fun tailscaleHostname(): String = ""

    override fun startNeighborMonitor(listener: NeighborUpdateListener?) {}

    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) {}

    override fun createBridge(options: BridgeOptions): BridgeSession =
        throw UnsupportedOperationException("bridge is not supported")

    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: StringIterator,
        term: String,
        rows: Int,
        cols: Int,
    ): ShellSession = throw UnsupportedOperationException("shell is not supported")

    override fun lookupUser(username: String): PlatformUser =
        throw UnsupportedOperationException("users are not supported")

    override fun lookupSFTPServer(): String = throw UnsupportedOperationException("SFTP is not supported")

    override fun readSystemSSHHostKey(): String =
        throw UnsupportedOperationException("SSH host key is not supported")
}
