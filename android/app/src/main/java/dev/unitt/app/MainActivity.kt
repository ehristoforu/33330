package dev.unitt.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.unitt.app.tunnel.UnittVpnService
import dev.unitt.app.ui.UnittApp
import dev.unitt.app.ui.theme.UnittTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            ContextCompat.startForegroundService(
                this,
                Intent(this, UnittVpnService::class.java).setAction(UnittVpnService.ACTION_START),
            )
        } else {
            vm.notify("VPN-разрешение не выдано")
        }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private var pendingAuthMode = "vk"
    private val authLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val token = result.data?.getStringExtra("token").orEmpty()
            val mode = result.data?.getStringExtra("mode").orEmpty().ifBlank { pendingAuthMode }
            if (token.isNotBlank()) vm.saveAuthToken(mode, token)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        handleIntent(intent)
        setContent {
            val cfg by vm.cfg.collectAsStateWithLifecycle()
            UnittTheme(
                themeMode = cfg.settings.theme,
                dynamicColor = cfg.settings.dynamicColor,
                palette = cfg.settings.palette,
            ) {
                UnittApp(
                    vm = vm,
                    onConnect = { startVpn() },
                    onDisconnect = { stopVpn() },
                    onVkLogin = { launchAuth("vk") },
                    onMaxLogin = { launchAuth("max") },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.dataString?.let { vm.addFromLink(it) }
        }
    }

    private fun launchAuth(mode: String) {
        pendingAuthMode = mode
        authLauncher.launch(Intent(this, AuthActivity::class.java).putExtra("mode", mode))
    }

    private fun startVpn() {
        val c = vm.cfg.value
        if (c.settings.autoPickBestProfile && c.settings.netMode != "tor" && c.profiles.size > 1) {
            vm.autoPickBestThenStart { startVpnNow() }
            return
        }
        startVpnNow()
    }

    private fun startVpnNow() {
        if (vm.cfg.value.settings.netMode == "tor") {
            val prep = VpnService.prepare(this)
            if (prep != null) {
                vpnPermission.launch(prep)
            } else {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, UnittVpnService::class.java).setAction(UnittVpnService.ACTION_START),
                )
            }
            return
        }
        val p = vm.active()
        if (p == null) {
            vm.notify("Нет профиля. Добавьте ссылку или создайте профиль.")
            return
        }
        if (p.carrier == "tor") {
            val prep = VpnService.prepare(this)
            if (prep != null) {
                vpnPermission.launch(prep)
            } else {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, UnittVpnService::class.java).setAction(UnittVpnService.ACTION_START),
                )
            }
            return
        }
        if (p.server.host.isBlank()) {
            vm.notify("Укажите IP / домен сервера в профиле.")
            return
        }
        val missing = dev.unitt.app.data.ProfileCompat.blockers(vm.effectiveProfile(p))
        if (missing.isNotEmpty()) {
            vm.notify("Профиль: " + missing.joinToString(", "))
            return
        }
        val prep = VpnService.prepare(this)
        if (prep != null) {
            vpnPermission.launch(prep)
        } else {
            ContextCompat.startForegroundService(
                this,
                Intent(this, UnittVpnService::class.java).setAction(UnittVpnService.ACTION_START),
            )
        }
    }

    private fun stopVpn() {
        startService(Intent(this, UnittVpnService::class.java).setAction(UnittVpnService.ACTION_STOP))
    }
}
