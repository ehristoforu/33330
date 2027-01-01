package dev.framecraft.app
import dev.framecraft.app.ui.UiText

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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.tunnel.ConnectionCooldown
import dev.framecraft.app.tunnel.CoreController
import dev.framecraft.app.tunnel.FrameCraftVpnService
import dev.framecraft.app.ui.FrameCraftApp
import dev.framecraft.app.ui.LocalHaptics
import dev.framecraft.app.ui.rememberHaptics
import dev.framecraft.app.ui.theme.FrameCraftTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    companion object {
        private val PROFILE_FREE_MODES = setOf("tor", "base", "ray", "xray")
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val wait = ConnectionCooldown.remainingSeconds()
            if (wait > 0) {
                vm.notify(UiText.get(R.string.ui_podozhdite_s_posle_otklyucheniya, wait))
            } else {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
                )
            }
        } else {
            vm.notify(UiText.get(R.string.ui_razreshenie_ne_vydano))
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
        dev.framecraft.app.base.TgProxyService.ensureStarted(this)
        setContent {
            val cfg by vm.cfg.collectAsStateWithLifecycle()
            val haptics = rememberHaptics(cfg.settings.hapticsEnabled)
            FrameCraftTheme(themeMode = cfg.settings.theme) {
                CompositionLocalProvider(LocalHaptics provides haptics) {
                    FrameCraftApp(
                        vm = vm,
                        onConnect = { startSession() },
                        onDisconnect = { stopSession() },
                        onVkLogin = { launchAuth("vk") },
                        onMaxLogin = { launchAuth("max") },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        dev.framecraft.app.base.TgProxyService.ensureStarted(this)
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

    private fun startSession() {
        val c = vm.cfg.value
        val compatibleCount = c.profiles.count { it.compatibleWithMode(c.settings.netMode) }
        if (c.settings.autoPickBestProfile && c.settings.netMode !in PROFILE_FREE_MODES && c.settings.netMode != "dns" && compatibleCount > 1) {
            vm.autoPickBestThenStart { startSessionNow() }
            return
        }
        startSessionNow()
    }

    private fun startSessionNow() {
        val wait = ConnectionCooldown.remainingSeconds()
        if (wait > 0) {
            vm.notify(UiText.get(R.string.ui_podozhdite_s_posle_otklyucheniya, wait))
            return
        }
        val mode = vm.cfg.value.settings.netMode
        val autoDns = mode == "dns" && vm.cfg.value.settings.dnsAuto
        if (mode in PROFILE_FREE_MODES || autoDns) {
            val prep = VpnService.prepare(this)
            if (prep != null) {
                permissionLauncher.launch(prep)
            } else {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
                )
            }
            return
        }
        val p = vm.active()
        if (p == null) {
            vm.notify(UiText.get(R.string.ui_net_profilya_dobavte_ssylku_ili_sozdayte_profil))
            return
        }
        if (p.carrier == "tor") {
            val prep = VpnService.prepare(this)
            if (prep != null) {
                permissionLauncher.launch(prep)
            } else {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
                )
            }
            return
        }
        if (p.server.host.isBlank()) {
            vm.notify(UiText.get(R.string.ui_ukazhite_ip_domen_servera_v_profile))
            return
        }
        val missing = dev.framecraft.app.data.ProfileCompat.blockers(vm.effectiveProfile(p))
        if (missing.isNotEmpty()) {
            vm.notify(UiText.get(R.string.ui_profil_1cb503) + missing.joinToString(", "))
            return
        }
        val prep = VpnService.prepare(this)
        if (prep != null) {
            permissionLauncher.launch(prep)
        } else {
            ContextCompat.startForegroundService(
                this,
                Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_START),
            )
        }
    }

    private fun stopSession() {
        ConnectionCooldown.arm()
        val sent = runCatching {
            startService(Intent(this, FrameCraftVpnService::class.java).setAction(FrameCraftVpnService.ACTION_STOP))
        }.isSuccess
        if (!sent) {
            CoreController.stop(preserveError = false)
            vm.notify(UiText.get(R.string.ui_otklyucheno))
        }
    }
}
