package io.zoneblade.android

import android.app.Application
import android.util.Log

class ZoneBladeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Loc.init(this)
        // Fresh process: no service backs any leftover VPN state. Clear it
        // (login/session in prefs is untouched) so reopening never wedges
        // on a stale running/connecting flag.
        VpnState.reconcileStale()
        try {
            // gobind's RunOnJvm bridge needs an Android Context before libbox starts.
            go.Seq.setContext(this)
        } catch (t: Throwable) {
            Log.w("TomatoVPN", "libbox native library is not available for this ABI", t)
        }
    }
}
