package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText
import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.ui.components.AppSwitch
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.AuthActivity
import dev.framecraft.app.data.AutoBridgeCache
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.tor.TorBridges
import dev.framecraft.app.tor.TorTransport
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppScreenHeader
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ConnectionHeroCard
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.connectionStatus
import dev.framecraft.app.ui.components.rememberConnectCooldown
import dev.framecraft.app.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.ui.Haptics

@Composable
internal fun TorAutoBridgesSection(
    vm: AppViewModel,
    s: AppSettings,
    haptics: Haptics,
    auto: AutoBridgeCache,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var repoInput by remember { mutableStateOf("") }

    fun saveAuto(fetched: TorBridges.AutoFetch) {
        vm.saveAutoBridges(
            AutoBridgeCache(
                bridges = fetched.bridges,
                fetchedAtMs = System.currentTimeMillis(),
                source = fetched.source,
                lastTestedAtMs = System.currentTimeMillis(),
                lastAliveCount = fetched.bridges.size,
            ),
        )
        vm.setTorTransport("auto")
    }

    fun fetchAuto() {
        busy = true
        status = UiText.get(R.string.ui_ischu_mosty)
        haptics.tick()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                TorBridges.fetchAuto(ctx, customRepos = s.torAutoRepos)
            }
            res.onSuccess {
                saveAuto(it)
                status = UiText.get(R.string.ui_avto_mostov, it.bridges.size, TorBridges.sourceLabel(it.source))
                haptics.confirm()
            }.onFailure {
                status = UiText.get(R.string.ui_avto_ne_vyshlo, it.message)
                haptics.reject()
            }
            busy = false
        }
    }

    val browser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = if (res.resultCode == Activity.RESULT_OK) {
            res.data?.getStringExtra("bridges").orEmpty()
        } else {
            ""
        }
        val lines = TorBridges.bridgeLines(text)
        if (lines.isEmpty()) {
            status = UiText.get(R.string.ui_na_stranitse_ne_nashlos_izvestnyh_mostov)
            return@rememberLauncherForActivityResult
        }
        saveAuto(TorBridges.AutoFetch(lines, "webview"))
        status = UiText.get(R.string.ui_cherez_brauzer_sohraneno_mostov, lines.size)
        haptics.confirm()
    }

    val autoAge = if (auto.fetchedAtMs > 0) {
        val sec = (System.currentTimeMillis() - auto.fetchedAtMs) / 1000
        when {
            sec < 3600 -> UiText.get(R.string.ui_min_nazad, sec / 60)
            sec < 86_400 -> UiText.get(R.string.ui_ch_nazad, sec / 3600)
            else -> UiText.get(R.string.ui_dn_nazad, sec / 86_400)
        }
    } else {
        UiText.get(R.string.ui_esche_ne_poluchali)
    }
    val colors = MaterialTheme.colorScheme
    AppSectionCard(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                UiText.get(R.string.ui_avto_mosty),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                "$autoAge",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
        Text(
            if (auto.bridges.isEmpty()) {
                UiText.get(R.string.ui_mosty_esche_ne_polucheny_zagruzyatsya_avtomatich)
            } else {
                UiText.get(R.string.ui_mostov, auto.bridges.size, TorBridges.sourceLabel(auto.source), autoAge)
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppPrimaryButton(
                text = if (auto.bridges.isEmpty()) UiText.get(R.string.ui_poluchit) else UiText.get(R.string.ui_obnovit),
                onClick = { fetchAuto() },
                enabled = !busy,
                icon = Icons.Filled.Refresh,
                modifier = Modifier.weight(1f),
            )
            AppSecondaryButton(
                text = UiText.get(R.string.ui_brauzer),
                onClick = {
                    haptics.tick()
                    val intent = Intent(ctx, AuthActivity::class.java).putExtra("mode", "bridges")
                    runCatching { browser.launch(intent) }
                },
                enabled = !busy,
                icon = Icons.Filled.Search,
                modifier = Modifier.weight(1f),
            )
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.labelSmall, color = colors.primary)
        }
        Text(
            UiText.get(R.string.ui_svoi_repozitorii),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        s.torAutoRepos.forEach { repo ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    repo,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = {
                    haptics.tick()
                    vm.updateSettings { st -> st.copy(torAutoRepos = st.torAutoRepos.filterNot { it == repo }) }
                }) {
                    Icon(Icons.Filled.Delete, contentDescription = UiText.get(R.string.ui_udalit_repozitoriy), tint = colors.onSurfaceVariant)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = repoInput,
                onValueChange = { repoInput = it.trim() },
                label = { Text(UiText.get(R.string.ui_ssylka_na_repozitoriy_mostov)) },
                placeholder = { Text("https://…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    val url = repoInput.trim()
                    if ((url.startsWith("http://") || url.startsWith("https://")) && url.length <= 512) {
                        haptics.confirm()
                        vm.updateSettings { st ->
                            st.copy(torAutoRepos = (st.torAutoRepos + url).distinct())
                        }
                        repoInput = ""
                    } else {
                        haptics.reject()
                        status = UiText.get(R.string.ui_nuzhna_ssylka_http_ili_https)
                    }
                },
                enabled = repoInput.isNotBlank(),
            ) {
                Icon(Icons.Filled.Add, contentDescription = UiText.get(R.string.ui_dobavit_repozitoriy), tint = colors.primary)
            }
        }
    }
}
