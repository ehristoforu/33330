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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.unitt.app.tunnel.UnittVpnService
import dev.unitt.app.ui.UnittApp
import dev.unitt.app.ui.theme.UnittTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) startService(
            Intent(this, UnittVpnService::class.java).setAction(UnittVpnService.ACTION_START),
        )
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private var authMode = "vk"
    private val authLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val token = result.data?.getStringExtra("token").orEmpty()
            if (token.isNotBlank()) vm.saveAuthToken(authMode, token)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        handleIntent(intent)
        setContent {
            val cfg by vm.cfg.collectAsStateWithLifecycle()
            UnittTheme(cfg.settings.theme) {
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
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.dataString?.let { vm.addFromLink(it) }
        }
    }

    private fun launchAuth(mode: String) {
        authMode = mode
        authLauncher.launch(Intent(this, AuthActivity::class.java).putExtra("mode", mode))
    }

    private fun startVpn() {
        val p = vm.active()
        if (p == null || p.server.host.isBlank()) {
            vm.notify("Нет профиля с сервером. Добавьте ссылку unitt://.")
            return
        }
        val prep = VpnService.prepare(this)
        if (prep != null) {
            vpnPermission.launch(prep)
        } else {
            startService(Intent(this, UnittVpnService::class.java).setAction(UnittVpnService.ACTION_START))
        }
    }

    private fun stopVpn() {
        startService(Intent(this, UnittVpnService::class.java).setAction(UnittVpnService.ACTION_STOP))
        vm.disconnect()
    }
}
