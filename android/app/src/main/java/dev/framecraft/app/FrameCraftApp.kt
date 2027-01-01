package dev.framecraft.app

import android.app.Application
import android.content.Context
import dev.framecraft.app.tor.HevTunnel
import dev.framecraft.app.ui.UiText

class FrameCraftApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        UiText.init(base)
    }

    override fun onCreate() {
        super.onCreate()
        HevTunnel.ensure(this)
        CrashGuard.install(this)
        dev.framecraft.app.base.TgProxyService.ensureStarted(this)
        dev.framecraft.app.connect.WarpBackgroundScan.maybeStart(this)
    }
}
