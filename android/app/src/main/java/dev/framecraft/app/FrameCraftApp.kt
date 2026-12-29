package dev.framecraft.app

import android.app.Application
import dev.framecraft.app.tor.HevTunnel

class FrameCraftApp : Application() {
    override fun onCreate() {
        super.onCreate()
        HevTunnel.ensure(this)
        CrashGuard.install(this)
        dev.framecraft.app.base.TgProxyService.ensureStarted(this)
        dev.framecraft.app.connect.WarpBackgroundScan.maybeStart(this)
    }
}
