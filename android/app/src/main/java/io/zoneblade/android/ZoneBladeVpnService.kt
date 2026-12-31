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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

object VpnState {
    @Volatile var running = false
    @Volatile var connecting = false
    @Volatile var country = "GB"
    @Volatile var error = ""
    @Volatile var exitIp = ""
    @Volatile var exitCountry = ""
    /** True when the gateway is chained through the WARP middle layer. */
    @Volatile var viaWarp = false
    /**
     * Per-app "only" mode: our own UID bypasses the TUN by design, so the
     * exit IP can never be verified from this process. UI must treat
     * running && unverifiablePerAppOnly as connected (exitIp stays empty);
     * it must NOT show connecting/problem forever.
     */
    @Volatile var unverifiablePerAppOnly = false
    /** True while a ZoneBladeVpnService instance exists in this process. */
    @Volatile var serviceAlive = false
    /** Last watchdog/verified-traffic heartbeat (epoch ms), 0 when idle. */
    @Volatile var lastHeartbeatMs = 0L

    /**
     * Drops a running/connecting state that no live service backs (e.g. the
     * service was revoked/destroyed while the process stayed alive and the
     * user reopened the app). Never touches the stored login/session.
     * Returns true when stale state was cleared. UI should call this from
     * onCreate/onResume before trusting [running]/[connecting].
     */
    fun reconcileStale(): Boolean {
        if (serviceAlive || (!running && !connecting)) return false
        running = false
        connecting = false
        exitIp = ""
        exitCountry = ""
        viaWarp = false
        unverifiablePerAppOnly = false
        lastHeartbeatMs = 0L
        changed()
        return true
    }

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
        /** Health probe cadence while connected; also the tunnel keepalive. */
        private const val WATCHDOG_INTERVAL_MS = 30_000L
        /** Consecutive failed probes before the tunnel is declared dead. */
        private const val PROBE_FAIL_LIMIT = 2
        private const val MAX_RECONNECT_ATTEMPTS = 6
        private val RECONNECT_BACKOFF_MS = longArrayOf(2_000, 5_000, 10_000, 20_000, 40_000, 60_000)
        /**
         * A single engine stage (session refresh, DNS, libbox start/close)
         * that makes no progress for this long is treated as wedged: the
         * executor thread is abandoned and replaced so stop/connect can
         * never queue forever behind a hung native call.
         */
        private const val OP_TIMEOUT_MS = 45_000L

        fun countryName(code: String): String = Countries.name(code)

        /**
         * Free gateway only: unknown or non-free countries fall back to GB.
         * Plan/premium is never consulted for server selection.
         */
        fun allowedCountry(session: Session?, requested: String): String {
            val cc = requested.uppercase(Locale.ROOT)
            if (Countries.find(cc) == null || !Countries.isFree(cc)) return "GB"
            return cc
        }

        @Volatile private var setupDone = false
    }

    /**
     * Serializes every libbox call. Replaceable: if a task wedges past
     * [OP_TIMEOUT_MS] the thread is abandoned (see checkOpTimeout) and a
     * fresh executor takes over, instead of wedging the whole service.
     */
    @Volatile private var executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val executorLock = Any()
    private val exitExecutor = Executors.newSingleThreadExecutor()
    /** Bumped by every connect/stop/revoke/reconnect; stale tasks no-op. */
    private val opSeq = AtomicInteger(0)
    /** User intent: true from CONNECT until STOP/revoke/final failure. */
    @Volatile private var wantConnected = false
    /** openTun is only honoured while a current connect/reload runs. */
    @Volatile private var acceptTun = false
    @Volatile private var connectedAtMs = 0L
    @Volatile private var probeFailures = 0
    @Volatile private var reconnectAttempt = 0
    @Volatile private var reconnectScheduled = false
    @Volatile private var watchdogScheduled = false
    @Volatile private var underlyingAvailable = true
    @Volatile private var hadUnderlying = false
    private var lastBestInterface: String? = null
    @Volatile private var opLabel = ""
    @Volatile private var opLastProgressAt = 0L
    @Volatile private var engineThread: Thread? = null
    /** Connect queued behind a possibly-wedged op, resubmitted on abandon. */
    @Volatile private var pendingConnect: Pair<Int, String>? = null

    private var commandServer: CommandServer? = null
    private var tunPfd: ParcelFileDescriptor? = null
    @Volatile private var lastToken: String = ""
    @Volatile private var lastSession: Session? = null
    @Volatile private var warpActive = false
    @Volatile private var warpEscalated = false
    @Volatile private var lastPerAppSignature: String = ""
    @Volatile private var exitCheckSeq: Int = 0
    private var defaultListener: InterfaceUpdateListener? = null
    private var monitorCallback: ConnectivityManager.NetworkCallback? = null
    private val trackedNetworks = LinkedHashMap<Network, NetState>()
    @Volatile private var destroyed = false

    private data class NetState(
        val network: Network,
        val name: String,
        val index: Int,
        val expensive: Boolean,
        val constrained: Boolean,
        val validated: Boolean,
        val priority: Int,
    )

    private val tokenTicker = object : Runnable {
        override fun run() {
            if (destroyed) return
            mainHandler.postDelayed(this, 5 * 60 * 1000L)
            submitEngine("token-refresh") { refreshTokenIfNeeded() }
        }
    }

    private val opWatchdog = object : Runnable {
        override fun run() {
            if (destroyed) return
            checkOpTimeout()
            mainHandler.postDelayed(this, 5_000L)
        }
    }

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (destroyed || !wantConnected) {
                watchdogScheduled = false
                return
            }
            VpnState.lastHeartbeatMs = System.currentTimeMillis()
            probeHealth()
            mainHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    private val reconnectRunnable = object : Runnable {
        override fun run() {
            reconnectScheduled = false
            if (destroyed || !wantConnected) return
            val gen = opSeq.incrementAndGet()
            val country = SessionStore(this@ZoneBladeVpnService).country
            pendingConnect = gen to country
            submitEngine("reconnect", gen) {
                if (pendingConnect?.first == gen) pendingConnect = null
                // Tear the dead tunnel down first: session refresh and DNS
                // must go over the plain network, not into the dead TUN.
                tearDownEngine()
                if (gen == opSeq.get() && wantConnected && !destroyed) {
                    connectBody(gen, country)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Loc.init(this)
        // A fresh service instance owns no engine/TUN yet, so any
        // running/connecting state left by a previous instance in this
        // process is stale (revoked/destroyed while the app stayed alive).
        // Clear it without touching the stored login/session.
        VpnState.serviceAlive = true
        if (VpnState.running || VpnState.connecting) {
            Log.w(TAG, "clearing stale VpnState on service create")
            VpnState.running = false
            VpnState.connecting = false
            VpnState.exitIp = ""
            VpnState.exitCountry = ""
            VpnState.viaWarp = false
            VpnState.unverifiablePerAppOnly = false
            VpnState.lastHeartbeatMs = 0L
            VpnState.changed()
        }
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
        mainHandler.postDelayed(opWatchdog, 5_000L)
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
                // A fresh user-initiated connect cancels any pending
                // auto-reconnect and resets its backoff.
                wantConnected = true
                cancelReconnect()
                reconnectAttempt = 0
                probeFailures = 0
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
        // User turned the VPN off in Android settings (or another VPN took
        // over). Tear down synchronously: queueing this behind a possibly
        // wedged connect/close on the engine executor is what left the
        // profile active and the app stuck on "operation timeout".
        Log.i(TAG, "VPN revoked by system/user")
        stopVpn()
    }

    override fun onDestroy() {
        destroyed = true
        wantConnected = false
        acceptTun = false
        opSeq.incrementAndGet()
        mainHandler.removeCallbacks(tokenTicker)
        mainHandler.removeCallbacks(opWatchdog)
        stopWatchdog()
        cancelReconnect()
        exitCheckSeq++
        unregisterMonitor()
        closeTun()
        stopForegroundCompat()
        // Close libbox on a throwaway daemon thread: the engine executor
        // may be wedged in a native call, and onDestroy must not wait.
        val server = commandServer
        commandServer = null
        if (server != null) closeServerAsync(server)
        synchronized(executorLock) { executor.shutdownNow() }
        exitExecutor.shutdownNow()
        VpnState.serviceAlive = false
        VpnState.running = false
        VpnState.connecting = false
        VpnState.exitIp = ""
        VpnState.exitCountry = ""
        VpnState.viaWarp = false
        VpnState.unverifiablePerAppOnly = false
        VpnState.lastHeartbeatMs = 0L
        VpnState.changed()
        super.onDestroy()
    }

    private fun closeServerAsync(server: CommandServer) {
        Thread({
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
        }, "tomato-libbox-close").apply { isDaemon = true }.start()
    }

    // ---------------------------------------------------------------------
    // Lifecycle helpers

    /**
     * Runs [task] on the serial engine executor, tracking progress for the
     * op watchdog. [gen] tasks that have been superseded by a newer
     * connect/stop/reconnect no-op instead of resurrecting stale state.
     */
    private fun submitEngine(label: String, gen: Int = -1, task: () -> Unit) {
        val exec = synchronized(executorLock) { executor }
        try {
            exec.execute {
                if (gen >= 0 && gen != opSeq.get()) {
                    Log.i(TAG, "skipping superseded $label (gen $gen)")
                    return@execute
                }
                engineThread = Thread.currentThread()
                opLabel = label
                opLastProgressAt = System.currentTimeMillis()
                try {
                    task()
                } catch (t: Throwable) {
                    Log.e(TAG, "engine task $label failed", t)
                } finally {
                    if (engineThread === Thread.currentThread()) {
                        opLabel = ""
                        engineThread = null
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "executor rejected $label", t)
        }
    }

    /** Progress checkpoint from the engine thread; resets the op timeout. */
    private fun touchOp() {
        if (Thread.currentThread() === engineThread) {
            opLastProgressAt = System.currentTimeMillis()
        }
    }

    private fun isCurrent(gen: Int): Boolean =
        gen == opSeq.get() && wantConnected && !destroyed

    /**
     * Timeout recovery: an engine stage with no progress for
     * [OP_TIMEOUT_MS] is wedged (hung libbox/native call). Abandon that
     * thread, force-close TUN + libbox, and either resubmit the queued
     * connect on a fresh executor or schedule a backoff reconnect. The
     * service stays usable without clearing app data / re-login.
     */
    private fun checkOpTimeout() {
        val label = opLabel
        if (label.isEmpty() || opLastProgressAt == 0L) return
        val stuckMs = System.currentTimeMillis() - opLastProgressAt
        if (stuckMs <= OP_TIMEOUT_MS) return
        Log.e(TAG, "engine op '$label' wedged for ${stuckMs}ms; abandoning thread")
        opLabel = ""
        opLastProgressAt = 0L
        engineThread = null
        acceptTun = false
        synchronized(executorLock) {
            val old = executor
            executor = Executors.newSingleThreadExecutor()
            old.shutdownNow()
        }
        val server = commandServer
        commandServer = null
        if (server != null) closeServerAsync(server)
        closeTun()
        lastPerAppSignature = ""
        val pending = pendingConnect
        pendingConnect = null
        when {
            destroyed || !wantConnected -> {
                VpnState.running = false
                VpnState.connecting = false
                VpnState.changed()
            }
            pending != null && pending.first == opSeq.get() -> {
                Log.i(TAG, "resubmitting queued connect after op timeout")
                pendingConnect = pending
                submitEngine("connect", pending.first) {
                    if (pendingConnect?.first == pending.first) pendingConnect = null
                    connectBody(pending.first, pending.second)
                }
            }
            else -> scheduleReconnect("operation timeout in $label")
        }
    }

    private fun cancelReconnect() {
        reconnectScheduled = false
        mainHandler.removeCallbacks(reconnectRunnable)
    }

    private fun startWatchdog() {
        if (watchdogScheduled || destroyed) return
        watchdogScheduled = true
        mainHandler.postDelayed(watchdogRunnable, WATCHDOG_INTERVAL_MS)
    }

    private fun stopWatchdog() {
        watchdogScheduled = false
        mainHandler.removeCallbacks(watchdogRunnable)
    }

    /**
     * Auto-reconnect with backoff while the user still wants the VPN.
     * After [MAX_RECONNECT_ATTEMPTS] the tunnel is torn down cleanly
     * (profile removed, error shown) instead of blackholing traffic.
     */
    private fun scheduleReconnect(reason: String) {
        if (destroyed || !wantConnected || reconnectScheduled) return
        reconnectAttempt++
        if (reconnectAttempt > MAX_RECONNECT_ATTEMPTS) {
            Log.e(TAG, "reconnect attempts exhausted ($reason)")
            failConnect(Loc.t("connection_problem"))
            return
        }
        val delay = RECONNECT_BACKOFF_MS[
            minOf(reconnectAttempt - 1, RECONNECT_BACKOFF_MS.lastIndex)
        ]
        Log.w(TAG, "scheduling reconnect #$reconnectAttempt in ${delay}ms: $reason")
        reconnectScheduled = true
        exitCheckSeq++
        VpnState.running = false
        VpnState.connecting = true
        VpnState.exitIp = ""
        VpnState.exitCountry = ""
        VpnState.unverifiablePerAppOnly = false
        VpnState.error = ""
        VpnState.changed()
        mainHandler.post {
            if (!destroyed && wantConnected) {
                startForegroundCompat(
                    buildNotification(
                        Loc.t("notif_connecting", countryName(VpnState.country)),
                    ),
                )
            }
        }
        mainHandler.postDelayed(reconnectRunnable, delay)
    }

    /**
     * Dead-core detection: probe real traffic through the tunnel every
     * [WATCHDOG_INTERVAL_MS] (this doubles as keepalive through the
     * gateway/NAT). Two consecutive failures => auto-reconnect. In
     * per-app "only" mode our own traffic bypasses the TUN by design, so
     * probe gateway reachability instead of the exit IP.
     */
    private fun probeHealth() {
        if (!VpnState.running) return
        if (!hasUnderlyingNetwork()) {
            underlyingAvailable = false
            Log.i(TAG, "watchdog: no underlying network, waiting")
            return
        }
        underlyingAvailable = true
        // Initial verification / WARP escalation owns the first minute.
        if (VpnState.exitIp.isEmpty() &&
            System.currentTimeMillis() - connectedAtMs < 60_000L
        ) return
        val onlyMode = try {
            SessionStore(this).let { it.proxyServerMode || currentPerAppPlan(it).mode == PER_APP_ONLY }
        } catch (t: Throwable) {
            false
        }
        if (onlyMode) {
            // Own UID bypasses the TUN in only-mode: no probe from this
            // process can verify (or refute) the tunnel. A direct gateway
            // ping failing may just mean direct is filtered while the
            // WARP/gateway chain works. Heartbeat only; never reconnect
            // or escalate based on own-app traffic.
            VpnState.unverifiablePerAppOnly = true
            probeFailures = 0
            VpnState.lastHeartbeatMs = System.currentTimeMillis()
            return
        }
        try {
            exitExecutor.execute {
                val result: Pair<String, String>? = fetchExitIp()
                mainHandler.post {
                    if (destroyed || !wantConnected || !VpnState.running) return@post
                    if (result != null) {
                        probeFailures = 0
                        reconnectAttempt = 0
                        VpnState.lastHeartbeatMs = System.currentTimeMillis()
                        if (result.first.isNotEmpty() &&
                            (result.first != VpnState.exitIp ||
                                result.second != VpnState.exitCountry)
                        ) {
                            VpnState.exitIp = result.first
                            if (result.second.isNotEmpty()) {
                                VpnState.exitCountry = result.second
                            }
                            VpnState.error = ""
                            VpnState.changed()
                        }
                    } else {
                        probeFailures++
                        Log.w(TAG, "watchdog probe failed ($probeFailures/$PROBE_FAIL_LIMIT)")
                        if (probeFailures >= PROBE_FAIL_LIMIT) {
                            probeFailures = 0
                            scheduleReconnect("tunnel probe failed")
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "watchdog executor rejected", t)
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
        val gen = opSeq.incrementAndGet()
        // Reloads of a live tunnel and auto-reconnects retry transient
        // failures with backoff; a first user connect reports them.
        val retryOnFailure = VpnState.running || reconnectAttempt > 0
        pendingConnect = gen to country
        submitEngine("connect", gen) {
            if (pendingConnect?.first == gen) pendingConnect = null
            connectBody(gen, country, retryOnFailure)
        }
    }

    /** Runs on the engine executor. [gen] must still be current to apply. */
    private fun connectBody(gen: Int, country: String, retryOnFailure: Boolean = true) {
        try {
            if (!isCurrent(gen)) return
            if (!VpnState.running) VpnState.connecting = true
            val result = SessionKeeper.ensureBlocking(
                this,
                force = false,
                minRemainingMs = 5 * 60 * 1000L,
            )
            touchOp()
            if (!isCurrent(gen)) return
            val session = result.session
            if (session == null) {
                val message = when {
                    result.suspended -> result.error.ifEmpty { Loc.t("err_suspended") }
                    result.error.isNotEmpty() -> result.error
                    else -> Loc.t("vpn_need_setup")
                }
                failConnect(message, gen)
                return
            }
            if (!session.isValid()) {
                failConnect(Loc.t("vpn_session_incomplete"), gen)
                return
            }
            if (result.error.isNotEmpty() &&
                session.expiresAtMs() <= System.currentTimeMillis() + 5000L
            ) {
                // Refresh failed (often: it rode the dead tunnel) and the
                // token is dead. Reconnect tears the TUN down first, so
                // the next refresh goes over the plain network.
                failOrRetry(gen, result.error, retryOnFailure)
                return
            }
            val store = SessionStore(this)
            val perApp = currentPerAppPlan(store)
            // Android can only apply per-app allow/disallow rules when the
            // VpnService interface is established, so a change must tear
            // the tunnel down and rebuild it instead of a soft reload.
            if (VpnState.running && lastPerAppSignature != perApp.signature) {
                tearDownEngine()
                touchOp()
            }
            val activeCountry = allowedCountry(session, country)
            if (activeCountry != country) store.country = activeCountry
            lastSession = session
            // WARP middle layer (Arman trick): ping the gateway first;
            // only when direct reachability fails after a retry do we
            // chain user -> WARP -> gateway. A user-configured upstream
            // proxy already is a middle layer, so WARP stays off then.
            warpActive = false
            warpEscalated = false
            var warpReg: WarpBootstrap.Registration? = null
            if (!VpnState.running && store.warpFallback &&
                !VpnFeatures.parseUpstream(store.upstreamProxy).configured &&
                !gatewayReachable(session, activeCountry)
            ) {
                touchOp()
                warpReg = ensureWarpRegistration(store)
                touchOp()
                if (warpReg != null) {
                    warpActive = true
                    warpEscalated = true
                    Log.i(TAG, "gateway unreachable directly, chaining through WARP")
                }
            }
            if (!isCurrent(gen)) return
            VpnState.viaWarp = warpActive
            ensureServer()
            val config = buildConfig(session, activeCountry, warpReg, perApp)
            touchOp()
            if (!isCurrent(gen)) return
            acceptTun = true
            commandServer!!.startOrReloadService(
                config.toString(),
                buildOverrideOptions(perApp),
            )
            touchOp()
            if (!isCurrent(gen)) {
                // Superseded while libbox was starting (stop / newer
                // connect). Never resurrect state; if the user stopped,
                // make sure the just-established TUN/profile is gone.
                if (!wantConnected) tearDownEngine()
                return
            }
            lastPerAppSignature = perApp.signature
            lastToken = session.accessToken
            connectedAtMs = System.currentTimeMillis()
            probeFailures = 0
            VpnState.running = true
            VpnState.connecting = false
            VpnState.unverifiablePerAppOnly = store.proxyServerMode || perApp.mode == PER_APP_ONLY
            VpnState.error = ""
            VpnState.country = activeCountry
            VpnState.lastHeartbeatMs = connectedAtMs
            VpnState.changed()
            mainHandler.post {
                if (!destroyed && wantConnected) {
                    startForegroundCompat(
                        buildNotification(Loc.t("notif_connected", countryName(activeCountry))),
                    )
                }
            }
            startWatchdog()
            scheduleExitCheck()
        } catch (t: Throwable) {
            if (!isCurrent(gen)) {
                Log.i(TAG, "connect superseded, ignoring failure: ${t.message}")
                return
            }
            Log.e(TAG, "connect failed", t)
            failOrRetry(gen, friendlyError(t), retryOnFailure)
        }
    }

    private fun failOrRetry(gen: Int, message: String, retryable: Boolean) {
        if (gen != opSeq.get()) return
        if (retryable && wantConnected && !destroyed) {
            // Force a full rebuild on the next attempt: the current
            // engine/TUN may be the thing that is broken.
            submitEngine("pre-reconnect-teardown") { tearDownEngine() }
            scheduleReconnect(message)
        } else {
            failConnect(message, gen)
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

    /**
     * Final failure: clean teardown of libbox, TUN fd and foreground
     * state, synchronously where it matters. The old code only called
     * closeService() and left the TUN fd open, so the Android VPN profile
     * stayed active blackholing traffic until app data was cleared.
     */
    private fun failConnect(message: String, gen: Int = -1) {
        if (gen >= 0 && gen != opSeq.get()) return
        wantConnected = false
        acceptTun = false
        opSeq.incrementAndGet()
        pendingConnect = null
        cancelReconnect()
        stopWatchdog()
        exitCheckSeq++
        VpnState.running = false
        VpnState.connecting = false
        VpnState.exitIp = ""
        VpnState.exitCountry = ""
        VpnState.viaWarp = false
        VpnState.unverifiablePerAppOnly = false
        VpnState.lastHeartbeatMs = 0L
        warpActive = false
        VpnState.error = message
        VpnState.changed()
        closeTun()
        stopForegroundCompat()
        stopSelf()
        submitEngine("fail-teardown") { tearDownEngine() }
    }

    /**
     * User/system stop. State, TUN fd and foreground notification are
     * cleared synchronously on the calling thread — never queued behind a
     * possibly wedged engine op — so disconnect/revoke always works.
     * libbox close is serialized on the engine executor afterwards.
     */
    private fun stopVpn(finalError: String = "") {
        wantConnected = false
        acceptTun = false
        opSeq.incrementAndGet()
        pendingConnect = null
        cancelReconnect()
        stopWatchdog()
        exitCheckSeq++
        VpnState.running = false
        VpnState.connecting = false
        VpnState.exitIp = ""
        VpnState.exitCountry = ""
        VpnState.viaWarp = false
        VpnState.unverifiablePerAppOnly = false
        VpnState.lastHeartbeatMs = 0L
        warpActive = false
        VpnState.error = finalError
        VpnState.changed()
        closeTun()
        stopForegroundCompat()
        stopSelf()
        submitEngine("stop-teardown") { tearDownEngine() }
    }

    /** Closes the running libbox service, command server and TUN device. */
    private fun tearDownEngine() {
        acceptTun = false
        val server = commandServer
        commandServer = null
        lastPerAppSignature = ""
        try {
            server?.closeService()
        } catch (t: Throwable) {
            Log.w(TAG, "closeService", t)
        }
        touchOp()
        try {
            server?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "close server", t)
        }
        closeTun()
    }

    private val tunLock = Any()

    private fun closeTun() {
        val pfd = synchronized(tunLock) {
            val current = tunPfd
            tunPfd = null
            current
        }
        try {
            pfd?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "close tun", t)
        }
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
        // Only set the active list: an empty iterator for the other side
        // can override/conflict with the real list inside libbox.
        if (plan.mode == PER_APP_ONLY && plan.packages.isNotEmpty()) {
            options.setIncludePackage(StringListIterator(plan.packages))
        }
        if (plan.mode == PER_APP_EXCLUDE && plan.packages.isNotEmpty()) {
            options.setExcludePackage(StringListIterator(plan.packages))
        }
        Log.i(TAG, "per-app plan mode=${plan.mode} packages=${plan.packages}")
        return options
    }

    private fun refreshTokenIfNeeded() {
        if (destroyed || !wantConnected) return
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
        touchOp()
        val session = result.session ?: return
        if (result.error.isNotEmpty() && VpnState.running &&
            session.expiresAtMs() <= System.currentTimeMillis() + 5 * 60 * 1000L
        ) {
            // Refresh is failing (it rides the tunnel) and the token is
            // about to die: rebuild so refresh can use the plain network
            // instead of silently expiring into a dead tunnel.
            Log.w(TAG, "token refresh failing near expiry, reconnecting")
            scheduleReconnect("token refresh failed near expiry")
            return
        }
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
                lastSession = session
                ensureServer()
                val warpReg = if (warpActive) {
                    WarpBootstrap.registrationFromJson(store.warpRegistration)
                } else null
                val config = buildConfig(session, activeCountry, warpReg, perApp)
                touchOp()
                acceptTun = true
                commandServer?.startOrReloadService(
                    config.toString(),
                    buildOverrideOptions(perApp),
                )
                touchOp()
                lastPerAppSignature = perApp.signature
                lastToken = session.accessToken
                VpnState.unverifiablePerAppOnly = store.proxyServerMode || perApp.mode == PER_APP_ONLY
                connectedAtMs = System.currentTimeMillis()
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
                // A failed reload used to leave running=true on an expired
                // token until the gateway dropped us minutes later.
                Log.w(TAG, "token reload failed, reconnecting", t)
                scheduleReconnect("token reload failed")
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
            touchOp()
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

    private fun buildConfig(session: Session, country: String, warpReg: WarpBootstrap.Registration? = null, perApp: PerAppPlan? = null): JSONObject {
        val cc = allowedCountry(session, country)
        val host = VpnFeatures.freeGatewayHost(cc)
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
        else if (warpReg != null) outbound.put("detour", "warp")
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
            // strict_route off in per-app modes: with include/exclude_package
            // it makes libbox add system-wide route/exclude ranges (incl.
            // IPv6 default) around a TUN that has no IPv6 address, which
            // can blackhole selected apps. All-apps mode keeps it on.
            .put("strict_route", perApp == null || perApp.mode == PER_APP_OFF)
            .put("dns_mode", "hijack")
            // 1400: outer TLS/TCP overhead must not fragment/blackhole.
            .put("mtu", 1400)
            .put("stack", "mixed")
        // Put per-app lists in the tun config itself as well as in
        // OverrideOptions: some libbox builds ignore the override, which
        // silently turned selected-apps mode into a no-op.
        if (perApp != null && perApp.packages.isNotEmpty()) {
            val pkgs = JSONArray()
            perApp.packages.forEach { pkgs.put(it) }
            when (perApp.mode) {
                PER_APP_ONLY -> tun.put("include_package", pkgs)
                PER_APP_EXCLUDE -> tun.put("exclude_package", pkgs)
            }
        }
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
        // DNS first: selected apps' queries to any resolver (public UDP/53
        // cannot ride the HTTP-proxy outbound) are answered by our DoH
        // server detoured through the gateway.
        rules.put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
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
        // Private/LAN before package_name: in only-mode the old order
        // (package -> zb before ip_is_private) forced selected apps' LAN
        // and router traffic into the gateway, where it always fails.
        rules.put(JSONObject().put("ip_is_private", true).put("outbound", "direct"))
        // Belt and braces: enforce per-app routing in sing-box too, so the
        // mode still works if Android's allowed/disallowed list is ignored.
        if (perApp != null && perApp.packages.isNotEmpty()) {
            val pkgs = JSONArray()
            perApp.packages.forEach { pkgs.put(it) }
            when (perApp.mode) {
                PER_APP_ONLY -> {
                    // No catch-all "direct" rule here: only selected apps
                    // enter the TUN (include_package), and if the owner
                    // lookup ever fails to match package_name, the old
                    // catch-all sent the selected apps direct too, so
                    // NOTHING used the VPN. Route final ("zb") covers
                    // everything that entered the tunnel.
                    rules.put(JSONObject().put("package_name", pkgs).put("outbound", "zb"))
                }
                PER_APP_EXCLUDE -> {
                    rules.put(JSONObject().put("package_name", pkgs).put("outbound", "direct"))
                }
            }
        }
        val route = JSONObject()
            .put("auto_detect_interface", true)
            .put("default_domain_resolver", "local")
            .put("rules", rules)
            .put("final", "zb")
        val config = JSONObject()
            .put("log", JSONObject().put("level", "warn"))
            .put("inbounds", JSONArray().also { inbounds ->
                    if (store.proxyServerMode) {
                        val type = when (store.proxyServerType) {
                            PROXY_HTTP -> "http"
                            PROXY_SOCKS5 -> "socks"
                            else -> "mixed"
                        }
                        inbounds.put(JSONObject().put("type", type).put("tag", "proxy-in")
                            .put("listen", "127.0.0.1").put("listen_port", PROXY_SERVER_PORT))
                    } else inbounds.put(tun)
                })
            .put("outbounds", outbounds)
            .put("dns", dns)
            .put("route", route)
        if (warpReg != null && !hasUpstream) {
            val endpoint = WarpBootstrap.ENDPOINTS[
                store.warpEndpointIndex.mod(WarpBootstrap.ENDPOINTS.size)
            ]
            config.put(
                "endpoints",
                JSONArray().put(WarpBootstrap.endpointJson(warpReg, endpoint)),
            )
        }
        Log.i(
            TAG,
            "config summary country=$cc gateway=$host detour=" +
                (if (hasUpstream) "upstream" else if (warpReg != null) "warp" else "direct") +
                " perApp=${perApp?.mode ?: PER_APP_OFF} packages=${perApp?.packages ?: emptyList<String>()}" +
                " strict_route=${perApp == null || perApp.mode == PER_APP_OFF} dns_mode=hijack dnsFinal=doh/${provider.key}" +
                " rules=" + (0 until rules.length()).joinToString(",") { i ->
                    val r = rules.optJSONObject(i)
                    when {
                        r == null -> "?"
                        r.has("action") -> r.optString("action")
                        r.has("package_name") -> "package_name->" + r.optString("outbound")
                        r.has("ip_is_private") -> "private->" + r.optString("outbound")
                        r.has("domain_suffix") -> "bypass-domain->direct"
                        r.has("ip_cidr") -> "bypass-cidr->direct"
                        else -> r.keys().asSequence().joinToString("+")
                    }
                } + " final=zb",
        )
        return config
    }


    /** TCP+TLS ping of the free gateway (resolve + connect + handshake), retried once. */
    private fun gatewayReachable(session: Session, country: String): Boolean {
        val cc = allowedCountry(session, country)
        val host = VpnFeatures.freeGatewayHost(cc)
        val address = try {
            resolveHost(host, Loc.t("vpn_gateway_label"))
        } catch (t: Throwable) {
            Log.w(TAG, "gateway resolve failed: ${t.message}")
            return false
        }
        repeat(2) {
            touchOp()
            try {
                // TCP alone is not enough: filters often accept TCP then
                // kill TLS by SNI. Handshake with the gateway SNI so the
                // pre-connect WARP decision (the only escalation signal
                // available in per-app only-mode) is trustworthy.
                java.net.Socket().use { socket ->
                    socket.connect(InetSocketAddress(address, 443), 3000)
                    socket.soTimeout = 4000
                    val factory = javax.net.ssl.SSLSocketFactory.getDefault()
                        as javax.net.ssl.SSLSocketFactory
                    (factory.createSocket(socket, host, 443, true)
                        as javax.net.ssl.SSLSocket).use { tls ->
                        tls.soTimeout = 4000
                        val params = tls.sslParameters
                        params.serverNames = listOf(javax.net.ssl.SNIHostName(host))
                        tls.sslParameters = params
                        tls.startHandshake()
                    }
                }
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "gateway ping failed: ${t.message}")
            }
        }
        return false
    }

    /** Cached WARP registration, registering a fresh free device if needed. */
    private fun ensureWarpRegistration(store: SessionStore): WarpBootstrap.Registration? {
        WarpBootstrap.registrationFromJson(store.warpRegistration)?.let { return it }
        return try {
            val reg = WarpBootstrap.register()
            store.warpRegistration = WarpBootstrap.registrationToJson(reg)
            reg
        } catch (t: Throwable) {
            Log.w(TAG, "WARP registration failed: ${t.message}")
            null
        }
    }

    /**
     * Exit IP never verified on the direct chain: tear the engine down,
     * register WARP on the plain network (registration cannot ride the
     * broken tunnel), and restart chained user -> WARP -> gateway.
     */
    /**
     * Returns true when escalation was started. When it cannot help
     * (already on WARP, already escalated, upstream configured), the
     * caller falls back to backoff reconnect — previously those paths
     * returned silently and left running=true on a dead tunnel forever.
     */
    private fun maybeEscalateToWarp(): Boolean {
        if (destroyed || !wantConnected) return true
        // Only-mode exit checks are unverifiable (own UID bypasses TUN);
        // never tear a working selected-apps tunnel down to escalate.
        if (VpnState.unverifiablePerAppOnly) {
            Log.i(TAG, "skip WARP escalation: per-app only-mode is unverifiable")
            return true
        }
        if (warpActive) {
            // WARP chain also failed: rotate endpoint for the next attempt.
            val store = SessionStore(this)
            store.warpEndpointIndex =
                (store.warpEndpointIndex + 1).mod(WarpBootstrap.ENDPOINTS.size)
            return false
        }
        if (warpEscalated) return false
        val session = lastSession ?: return false
        val gen = opSeq.get()
        submitEngine("warp-escalate", gen) {
            val store = SessionStore(this)
            if (!store.warpFallback ||
                VpnFeatures.parseUpstream(store.upstreamProxy).configured
            ) {
                scheduleReconnect("exit check failed, no WARP fallback")
                return@submitEngine
            }
            if (!VpnState.running || VpnState.exitIp.isNotEmpty()) return@submitEngine
            warpEscalated = true
            Log.i(TAG, "exit check failed directly, escalating to WARP middle layer")
            tearDownEngine()
            touchOp()
            val reg = ensureWarpRegistration(store)
            touchOp()
            if (!isCurrent(gen)) return@submitEngine
            if (reg == null) {
                scheduleReconnect("WARP registration failed")
                return@submitEngine
            }
            try {
                val perApp = currentPerAppPlan(store)
                ensureServer()
                val config = buildConfig(session, VpnState.country, reg, perApp)
                touchOp()
                acceptTun = true
                commandServer!!.startOrReloadService(
                    config.toString(),
                    buildOverrideOptions(perApp),
                )
                touchOp()
                if (!isCurrent(gen)) {
                    if (!wantConnected) tearDownEngine()
                    return@submitEngine
                }
                lastPerAppSignature = perApp.signature
                warpActive = true
                VpnState.viaWarp = true
                VpnState.unverifiablePerAppOnly = store.proxyServerMode || perApp.mode == PER_APP_ONLY
                connectedAtMs = System.currentTimeMillis()
                VpnState.running = true
                VpnState.connecting = false
                VpnState.changed()
                startWatchdog()
                scheduleExitCheck()
            } catch (t: Throwable) {
                Log.e(TAG, "WARP escalation failed", t)
                // Rotate the endpoint so the next attempt tries another one.
                store.warpEndpointIndex =
                    (store.warpEndpointIndex + 1).mod(WarpBootstrap.ENDPOINTS.size)
                if (isCurrent(gen)) scheduleReconnect("WARP escalation failed")
            }
        }
        return true
    }

    // ---------------------------------------------------------------------
    // Exit IP check (runs through our own TUN, so it sees the real exit)

    private fun scheduleExitCheck() {
        val seq = ++exitCheckSeq
        VpnState.exitIp = ""
        VpnState.exitCountry = ""
        val plan = try {
            currentPerAppPlan(SessionStore(this))
        } catch (t: Throwable) {
            null
        }
        if (plan?.mode == PER_APP_ONLY) {
            // ROOT CAUSE of selected-mode breakage: fetchExitIp() runs from
            // our own UID, which addAllowedApplication excludes from the
            // TUN. Direct traffic is filtered/fails (or returns the real
            // IP), so the old code escalated to WARP and reconnect-looped,
            // tearing the selected-apps tunnel down forever. The exit IP
            // is unverifiable in this mode: mark it, heartbeat, stay up.
            // Escalation was already decided pre-connect by the gateway
            // TCP+TLS probe in connectBody.
            VpnState.unverifiablePerAppOnly = true
            VpnState.error = ""
            VpnState.lastHeartbeatMs = System.currentTimeMillis()
            probeFailures = 0
            reconnectAttempt = 0
            Log.i(TAG, "exit check skipped: per-app only-mode packages=${plan.packages}")
            VpnState.changed()
            return
        }
        VpnState.unverifiablePerAppOnly = false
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
                                probeFailures = 0
                                reconnectAttempt = 0
                                VpnState.lastHeartbeatMs = System.currentTimeMillis()
                                VpnState.exitIp = result.first
                                if (result.second.isNotEmpty()) {
                                    VpnState.exitCountry = result.second
                                }
                                VpnState.error = ""
                                VpnState.changed()
                            } else if (n < 4) {
                                attempt(n + 1)
                            } else if (!maybeEscalateToWarp()) {
                                scheduleReconnect("exit IP never verified")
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
        // Two independent endpoints: a single dead checker API must not
        // look like a dead tunnel to the watchdog.
        fetchExitIpFrom("https://api.country.is/")?.let { return it }
        return fetchExitIpFrom("https://api.ipify.org/?format=json")
    }

    private fun fetchExitIpFrom(url: String): Pair<String, String>? {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return null
        }
        try {
            // A fresh TLS handshake to some gateway regions can take several
            // seconds, so keep the check patient enough to report the exit IP.
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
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
            if (destroyed || !wantConnected) return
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
        if (!acceptTun || destroyed) {
            // A superseded/abandoned libbox start must not re-establish
            // the VPN profile after stop/revoke/timeout teardown.
            throw IllegalStateException("VPN start superseded")
        }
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
            val dnsServers = ArrayList<String>()
            if (dnsMode != Libbox.DNSModeDisabled) {
                forEachString(options.getDNSServerAddress()) { server ->
                    dnsServers.add(server)
                    builder.addDnsServer(server)
                }
            }
            Log.i(TAG, "openTun autoRoute=true strictRoute=${options.getStrictRoute()} dnsMode=$dnsMode dnsServers=$dnsServers mtu=${options.getMTU()}")
            if (dnsMode == Libbox.DNSModeHijack && dnsServers.isEmpty()) {
                Log.w(TAG, "openTun: dns_mode=hijack but libbox gave no DNS server address; hijack-dns route rule must catch resolver traffic")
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
            // Per-app lists: trust libbox (tun include_package merged with
            // OverrideOptions), but fall back to the stored plan if libbox
            // hands back empty lists — some builds drop the override, which
            // silently turned selected-apps mode into all-apps (or, with a
            // stale profile, no-apps). Never establish a TUN whose allowed
            // list does not match the plan.
            val plan = try {
                currentPerAppPlan(SessionStore(this))
            } catch (t: Throwable) {
                null
            }
            val includePkgs = ArrayList<String>()
            forEachString(options.getIncludePackage()) { includePkgs.add(it) }
            val excludePkgs = ArrayList<String>()
            forEachString(options.getExcludePackage()) { excludePkgs.add(it) }
            var includeSource = "libbox"
            var excludeSource = "libbox"
            if (includePkgs.isEmpty() && plan?.mode == PER_APP_ONLY) {
                includePkgs.addAll(plan.packages)
                includeSource = "stored-plan-fallback"
            }
            if (excludePkgs.isEmpty() && plan?.mode == PER_APP_EXCLUDE) {
                excludePkgs.addAll(plan.packages)
                excludeSource = "stored-plan-fallback"
            }
            Log.i(TAG, "openTun plan=${plan?.mode} planPackages=${plan?.packages} include_package=$includePkgs ($includeSource) exclude_package=$excludePkgs ($excludeSource)")
            var allowedApplied = 0
            for (pkg in includePkgs) {
                if (pkg != packageName) {
                    try {
                        builder.addAllowedApplication(pkg)
                        allowedApplied++
                    } catch (e: PackageManager.NameNotFoundException) {
                        Log.w(TAG, "include package $pkg is not installed")
                    }
                }
            }
            var disallowedApplied = 0
            for (pkg in excludePkgs) {
                if (pkg != packageName) {
                    try {
                        builder.addDisallowedApplication(pkg)
                        disallowedApplied++
                    } catch (e: PackageManager.NameNotFoundException) {
                        Log.w(TAG, "exclude package $pkg is not installed")
                    }
                }
            }
            Log.i(TAG, "openTun applied allowed=$allowedApplied disallowed=$disallowedApplied")
            if (plan?.mode == PER_APP_ONLY && allowedApplied == 0) {
                throw IllegalStateException(
                    "per-app only-mode but no selected app could be allowed into the VPN",
                )
            }
        }

        val pfd = builder.establish()
            ?: throw IllegalStateException("Android refused to establish the VPN interface")
        if (!acceptTun || destroyed) {
            try {
                pfd.close()
            } catch (t: Throwable) {
                Log.w(TAG, "close superseded tun", t)
            }
            throw IllegalStateException("VPN start superseded")
        }
        val previous = synchronized(tunLock) {
            val old = tunPfd
            tunPfd = pfd
            old
        }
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
                network = network,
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
        val best = trackedNetworks.values.sortedWith(
            compareByDescending<NetState> { it.validated }
                .thenBy { it.priority }
                .thenBy { it.index },
        ).firstOrNull()
        val wasAvailable = underlyingAvailable
        underlyingAvailable = best != null
        // Tell Android which physical network carries the VPN; without
        // this the system cannot migrate/meter the tunnel correctly when
        // Wi-Fi <-> cellular changes, and the profile looks orphaned.
        try {
            when {
                best != null -> {
                    setUnderlyingNetworks(arrayOf(best.network))
                    hadUnderlying = true
                }
                hadUnderlying -> setUnderlyingNetworks(emptyArray())
            }
        } catch (t: Throwable) {
            Log.w(TAG, "setUnderlyingNetworks", t)
        }
        val listener = defaultListener
        if (listener != null) {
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
        val interfaceChanged = best?.name != lastBestInterface
        lastBestInterface = best?.name
        if (interfaceChanged && best != null && wantConnected && VpnState.running) {
            // Underlying network changed under a live tunnel: the gateway
            // TCP/TLS session is almost certainly dead. Probe soon; the
            // watchdog reconnects if the tunnel did not survive.
            Log.i(TAG, "underlying network changed to ${best.name}, probing tunnel")
            probeFailures = 0
            mainHandler.postDelayed({ probeHealth() }, 3_000L)
        } else if (!wasAvailable && underlyingAvailable && wantConnected) {
            Log.i(TAG, "underlying network back, probing tunnel")
            probeFailures = 0
            mainHandler.postDelayed({ probeHealth() }, 2_000L)
        }
    }

    /** Live check (the monitor callback may be gone with a dead core). */
    private fun hasUnderlyingNetwork(): Boolean {
        return try {
            val cm = getSystemService(ConnectivityManager::class.java) ?: return true
            cm.allNetworks.any { network ->
                val caps = cm.getNetworkCapabilities(network) ?: return@any false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        } catch (t: Throwable) {
            true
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
