package dev.framecraft.app.tunnel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != "android.intent.action.LOCKED_BOOT_COMPLETED") {
            return
        }
        val cfg = runCatching { FrameCraftStore(ctx).load() }.getOrNull() ?: return
        if (!shouldConnect(cfg)) return
        if (runCatching { VpnService.prepare(ctx) }.getOrNull() != null) return
        runCatching {
            ContextCompat.startForegroundService(
                ctx,
                Intent(ctx, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
            )
        }
    }

    companion object {
        fun shouldConnect(cfg: AppConfig): Boolean {
            if (!cfg.settings.autoConnect || !cfg.settings.keepConnected) return false
            if (cfg.settings.netMode == "tor" || cfg.settings.netMode == "base") return true
            val active = cfg.profiles.firstOrNull { it.id == cfg.activeId } ?: cfg.profiles.firstOrNull()
            return active != null && (active.carrier == "tor" || active.server.host.isNotBlank())
        }
    }
}
