package dev.framecraft.app.connect

import dev.framecraft.app.tunnel.CoreController

internal object LanternIdleReaper {
    private const val SIDECAR_IDLE_TIMEOUT_MS = 4 * 60_000L

    @Volatile private var lastUse = 0L
    @Volatile private var reaper: Thread? = null

    fun touch() {
        lastUse = System.currentTimeMillis()
    }

    fun ensure() {
        if (reaper?.isAlive == true) return
        val thread = Thread({
            while (true) {
                runCatching { Thread.sleep(30_000L) }.getOrElse { return@Thread }
                if (LanternEngine.isBusy()) {
                    touch()
                    continue
                }
                if (!LanternProcess.isAlive()) return@Thread
                if (System.currentTimeMillis() - lastUse >= SIDECAR_IDLE_TIMEOUT_MS) {
                    CoreController.log("[lantern] idle sidecar stopped")
                    LanternControl.token = ""
                    LanternControl.socketPath = ""
                    LanternProcess.stop()
                    return@Thread
                }
            }
        }, "lantern-idle-reaper").apply { isDaemon = true }
        reaper = thread
        thread.start()
    }
}
