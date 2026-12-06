package dev.unitt.app.tunnel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import dev.unitt.app.data.AppConfig
import dev.unitt.app.data.UnittStore

/** Автозапуск VPN после перезагрузки, если включено в настройках. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != "android.intent.action.LOCKED_BOOT_COMPLETED") {
            return
        }
        val cfg = runCatching { UnittStore(ctx).load() }.getOrNull() ?: return
        if (!shouldConnect(cfg)) return
        if (runCatching { VpnService.prepare(ctx) }.getOrNull() != null) return
        runCatching {
            ContextCompat.startForegroundService(
                ctx,
                Intent(ctx, UnittVpnService::class.java).setAction(UnittVpnService.ACTION_START),
            )
        }
    }

    companion object {
        fun shouldConnect(cfg: AppConfig): Boolean {
            if (!cfg.settings.autoConnect || !cfg.settings.keepConnected) return false
            if (cfg.settings.netMode == "tor") return true
            val active = cfg.profiles.firstOrNull { it.id == cfg.activeId } ?: cfg.profiles.firstOrNull()
            return active != null && (active.carrier == "tor" || active.server.host.isNotBlank())
        }
    }
}
