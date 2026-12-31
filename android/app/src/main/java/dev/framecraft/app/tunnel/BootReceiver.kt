package dev.framecraft.app.tunnel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import dev.framecraft.app.base.TgProxyService
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.FrameCraftStore
import dev.framecraft.app.data.compatibleWithMode

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action ?: return
        val boot = action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.LOCKED_BOOT_COMPLETED" ||
            action == "android.intent.action.QUICKBOOT_POWERON"
        val updated = action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!boot && !updated) return
        val cfg = runCatching { FrameCraftStore(ctx).load() }.getOrNull() ?: return
        if (cfg.settings.tgProxyEnabled || cfg.settings.tgProxyAutoStart || TgProxyService.wasDesiredRunning(ctx)) {
            TgProxyService.start(ctx)
        }
        val desired = FrameCraftVpnService.wasDesiredRunning(ctx)
        if (!shouldConnect(cfg, desired)) return
        if (runCatching { VpnService.prepare(ctx) }.getOrNull() != null) return
        runCatching {
            ContextCompat.startForegroundService(
                ctx,
                Intent(ctx, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
            )
        }
    }

    companion object {
        fun shouldConnect(cfg: AppConfig, desired: Boolean = false): Boolean {
            if (!cfg.settings.autoConnect && !desired) return false
            if (cfg.settings.netMode == "tor" || cfg.settings.netMode == "base" || cfg.settings.netMode == "ray" || cfg.settings.netMode == "xray") return true
            val compatible = cfg.profiles.filter { it.compatibleWithMode(cfg.settings.netMode) }
            val active = compatible.firstOrNull { it.id == cfg.activeId } ?: compatible.firstOrNull()
            return active != null && (cfg.settings.netMode == "dns" || active.server.host.isNotBlank())
        }
    }
}
