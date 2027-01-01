package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.tunnel.CoreController
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

object WarpBackgroundScan {
    private val running = AtomicBoolean(false)

    fun maybeStart(context: Context, settings: AppSettings? = null) {
        val app = context.applicationContext
        if (!running.compareAndSet(false, true)) return
        thread(name = "framecraft-warp-scan", isDaemon = true) {
            try {
                val current = settings ?: FrameCraftStore(app).load().settings
                if (!current.warpBackgroundScan) return@thread
                val identity = ModeSecrets.loadWarpIdentity(app)?.takeIf { it.isValid() } ?: return@thread
                WarpScanner.scan(app, identity).exceptionOrNull()?.let { error ->
                    CoreController.log(UiText.get(R.string.ui_warp_fonovyy_skan, error.message ?: UiText.get(R.string.ui_oshibka_de6012)))
                }
            } finally {
                running.set(false)
            }
        }
    }
}
