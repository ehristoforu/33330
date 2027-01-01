package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployKinds
import dev.framecraft.app.ui.components.AppBackHeader
import dev.framecraft.app.ui.components.AppPrimaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
private fun DeployField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    number: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        minLines = minLines,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun PortField(h: ManagedHost, key: String, label: String, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    DeployField(
        value = DeployKinds.port(h, key).toString(),
        onChange = { v -> v.filter(Char::isDigit).toIntOrNull()?.takeIf { it in 1..65535 }?.let(onChange) },
        label = label,
        modifier = modifier,
        number = true,
    )
}

@Composable
internal fun ServerDeployScreen(
    vm: AppViewModel,
    initial: ManagedHost,
    isNew: Boolean,
    onBack: () -> Unit,
    onInstalled: (String) -> Unit,
) {
    val deployState by vm.deployState.collectAsStateWithLifecycle()
    var h by remember(initial.id) { mutableStateOf(initial) }
    var sshPass by remember(initial.id) { mutableStateOf(initial.sshPassword) }
    val running = deployState.running
    val info = DeployKinds.info(h.kind)

    fun setExtra(key: String, value: Any?) {
        h = DeployKinds.withExtra(h, key to value)
    }
    fun setPort(key: String, value: Int) {
        h = DeployKinds.withPort(h, key, value)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AppBackHeader(
            title = if (isNew) UiText.get(R.string.ui_novyy_b12011, info.title) else UiText.get(R.string.ui_nastroyka, info.title),
            onBack = onBack,
        )

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(info.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(info.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DeployField(h.name, { h = h.copy(name = it) }, UiText.get(R.string.ui_nazvanie))
            DeployField(h.host, { h = h.copy(host = it.trim()) }, UiText.get(R.string.ui_ip_domen_vps))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                DeployField(h.sshUser, { h = h.copy(sshUser = it.trim()) }, UiText.get(R.string.ui_ssh_polzovatel), Modifier.weight(1f))
                DeployField(h.sshPort.toString(), { v -> v.filter(Char::isDigit).toIntOrNull()?.let { h = h.copy(sshPort = it) } }, UiText.get(R.string.ui_ssh_port), Modifier.width(100.dp), number = true)
            }
            DeployField(sshPass, { sshPass = it; h = h.copy(sshPassword = it) }, UiText.get(R.string.ui_ssh_parol), password = true)
            DeployField(h.keyPassword, { h = h.copy(keyPassword = it) }, UiText.get(R.string.ui_parol_ssh_klyucha), password = true)
            DeployField(h.sshKey, { h = h.copy(sshKey = it) }, UiText.get(R.string.ui_ssh_privatnyy_klyuch_esli_bez_parolya), singleLine = false, minLines = 2)
            DeployField(h.sudoPassword, { h = h.copy(sudoPassword = it) }, UiText.get(R.string.ui_parol_sudo_esli_ne_root), password = true)
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (h.kind) {
                DeployKinds.QWDTT -> {
                    DeployField(h.password, { h = h.copy(password = it) }, UiText.get(R.string.ui_parol_kanala))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PortField(h, "dtlsPort", "DTLS / peer", { v -> h = h.copy(dtlsPort = v)  }, Modifier.weight(1f))
                        PortField(h, "wgPort", "WG", { v -> setPort("wgPort", v)  }, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PortField(h, "rawPort", "RAW", { v -> h = h.copy(rawPort = v)  }, Modifier.weight(1f))
                        PortField(h, "directPort", "Direct", { v -> setPort("directPort", v)  }, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PortField(h, "adminPort", "Admin", { v -> h = h.copy(adminPort = v)  }, Modifier.weight(1f))
                        DeployField(DeployKinds.extraString(h, "adminId", "1"), { setExtra("adminId", it.filter(Char::isDigit)) }, "Admin ID", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        DeployField(DeployKinds.extraString(h, "dns1", "1.1.1.1"), { setExtra("dns1", it) }, "DNS 1", Modifier.weight(1f))
                        DeployField(DeployKinds.extraString(h, "dns2", "1.0.0.1"), { setExtra("dns2", it) }, "DNS 2", Modifier.weight(1f))
                    }
                    TextButton(onClick = {
                        h = h.copy(password = DeployKinds.randomPassword(h.kind), adminToken = DeployKinds.randomToken())
                    }) { Text(UiText.get(R.string.ui_sgenerirovat_parol_i_token)) }
                }
                DeployKinds.CSQTT -> {
                    DeployField(h.password, { h = h.copy(password = it) }, UiText.get(R.string.ui_parol_kanala_16_latinskih_bukv_i_tsifr))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PortField(h, "dtlsPort", "Peer", { v -> h = h.copy(dtlsPort = v)  }, Modifier.weight(1f))
                        PortField(h, "webPort", UiText.get(R.string.ui_panel), { v -> setPort("webPort", v)  }, Modifier.weight(1f))
                    }
                    DeployField(DeployKinds.extraString(h, "webUser", "admin"), { setExtra("webUser", it) }, UiText.get(R.string.ui_login_paneli))
                    DeployField(DeployKinds.extraString(h, "webSecret"), { setExtra("webSecret", it) }, UiText.get(R.string.ui_parol_paneli))
                    DeployField(DeployKinds.extraString(h, "secretPath"), { setExtra("secretPath", it) }, UiText.get(R.string.ui_sekretnyy_put_paneli))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip("systemd", !DeployKinds.extraBool(h, "docker", false), modifier = Modifier.weight(1f)) { setExtra("docker", false) }
                        ProtocolChip("docker", DeployKinds.extraBool(h, "docker", false), modifier = Modifier.weight(1f)) { setExtra("docker", true) }
                    }
                    TextButton(onClick = {
                        h = DeployKinds.withExtra(
                            h.copy(password = DeployKinds.randomPassword(h.kind)),
                            "webSecret" to DeployKinds.randomPassword(h.kind),
                            "secretPath" to DeployKinds.randomSecretPath(),
                        )
                    }) { Text(UiText.get(R.string.ui_sgenerirovat_paroli_i_put)) }
                }
                DeployKinds.WDTT_PLUS -> {
                    DeployField(h.password, { h = h.copy(password = it) }, UiText.get(R.string.ui_glavnyy_parol_8_256_simvolov))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PortField(h, "dtlsPort", "DTLS", { v -> h = h.copy(dtlsPort = v)  }, Modifier.weight(1f))
                        PortField(h, "wgPort", "WG", { v -> setPort("wgPort", v)  }, Modifier.weight(1f))
                    }
                    PortField(h, "localPort", "Local", { v -> setPort("localPort", v)  })
                    DeployField(DeployKinds.extraString(h, "dns", "1.1.1.1"), { setExtra("dns", it) }, "DNS")
                    Text(UiText.get(R.string.ui_klienty_klyuchi_i_privyazki_sohranyayutsya_pri_o), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DeployKinds.MRTT -> {
                    DeployField(h.password, { h = h.copy(password = it) }, UiText.get(R.string.ui_parol_vladeltsa))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PortField(h, "dtlsPort", "DTLS / peer", { v -> h = h.copy(dtlsPort = v)  }, Modifier.weight(1f))
                        PortField(h, "adminPort", "Admin API", { v -> h = h.copy(adminPort = v)  }, Modifier.weight(1f))
                    }
                    PortField(h, "mrttRawPort", "RAW UDP", { v -> setPort("rawPort", v)  })
                    DeployField(DeployKinds.extraString(h, "mdttDomain"), { setExtra("mdttDomain", it.trim()) }, UiText.get(R.string.ui_domen_mdtt_neobyazatelno))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip("systemd", !DeployKinds.extraBool(h, "docker", false), modifier = Modifier.weight(1f)) { setExtra("docker", false) }
                        ProtocolChip("docker", DeployKinds.extraBool(h, "docker", false), modifier = Modifier.weight(1f)) { setExtra("docker", true) }
                    }
                }
                DeployKinds.FREETURN -> {
                    Text(UiText.get(R.string.ui_sposob_ustanovki), style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip("docker", DeployKinds.extraString(h, "ftMethod", "docker") == "docker", modifier = Modifier.weight(1f)) { setExtra("ftMethod", "docker") }
                        ProtocolChip("systemd", DeployKinds.extraString(h, "ftMethod", "docker") == "systemd", modifier = Modifier.weight(1f)) { setExtra("ftMethod", "systemd") }
                    }
                    Text(UiText.get(R.string.ui_server), style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip(UiText.get(R.string.ui_novyy_wg), DeployKinds.extraString(h, "ftBackend", "new") == "new", modifier = Modifier.weight(1f)) { setExtra("ftBackend", "new") }
                        ProtocolChip(UiText.get(R.string.ui_vneshniy), DeployKinds.extraString(h, "ftBackend", "new") == "external", modifier = Modifier.weight(1f)) { setExtra("ftBackend", "external") }
                    }
                    PortField(h, "dtlsPort", UiText.get(R.string.ui_port_freeturn), { v -> h = h.copy(dtlsPort = v)  })
                    if (DeployKinds.extraString(h, "ftBackend", "new") == "external") {
                        DeployField(DeployKinds.extraString(h, "ftConnect"), { setExtra("ftConnect", it.trim()) }, UiText.get(R.string.ui_adres_servera_host_port_71b782))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ProtocolChip("udp", DeployKinds.extraString(h, "ftMode", "udp") == "udp", modifier = Modifier.weight(1f)) { setExtra("ftMode", "udp") }
                            ProtocolChip("tcp", DeployKinds.extraString(h, "ftMode", "udp") == "tcp", modifier = Modifier.weight(1f)) { setExtra("ftMode", "tcp") }
                        }
                    } else {
                        PortField(h, "wgPort", UiText.get(R.string.ui_port_wireguard), { v -> setPort("wgPort", v)  })
                    }
                    DeployField(DeployKinds.extraString(h, "ftObf", "rtpopus3"), { setExtra("ftObf", it.trim()) }, UiText.get(R.string.ui_profil_obfuskatsii))
                }
                DeployKinds.OLCRTC -> {
                    val service = DeployKinds.extraString(h, "olService", "jitsi")
                    Text(UiText.get(R.string.ui_servis_zvonkov), style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip("Jitsi", service == "jitsi", modifier = Modifier.weight(1f)) { setExtra("olService", "jitsi") }
                        ProtocolChip("VK Teams", service == "vkteams", modifier = Modifier.weight(1f)) { setExtra("olService", "vkteams") }
                    }
                    DeployField(
                        DeployKinds.extraString(h, "olRoom"),
                        { setExtra("olRoom", it.trim()) },
                        if (service == "vkteams") UiText.get(R.string.ui_ssylka_na_zvonok_vk_teams_neobyazatelno) else UiText.get(R.string.ui_ssylka_na_komnatu_jitsi),
                    )
                    Text(
                        if (service == "vkteams") UiText.get(R.string.ui_bez_ssylki_server_sozdast_gostevoy_zvonok_vk_tea)
                        else UiText.get(R.string.ui_ssylka_vida_https_meet_example_org_room),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> {
                    Text(UiText.get(R.string.ui_tls_i_panel), style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        for (mode in listOf("ip", "domain", "http")) {
                            ProtocolChip(mode, DeployKinds.extraString(h, "tlsMode", "ip") == mode, modifier = Modifier.weight(1f)) { setExtra("tlsMode", mode) }
                        }
                    }
                    if (DeployKinds.extraString(h, "tlsMode", "ip") == "domain") {
                        DeployField(DeployKinds.extraString(h, "domain"), { setExtra("domain", it.trim()) }, UiText.get(R.string.ui_domen_paneli))
                        DeployField(DeployKinds.extraString(h, "leEmail"), { setExtra("leEmail", it.trim()) }, UiText.get(R.string.ui_email_dlya_let_s_encrypt))
                    }
                    PortField(h, "httpsPort", UiText.get(R.string.ui_https_port), { v -> setPort("httpsPort", v)  })
                    DeployField(h.adminToken, { h = h.copy(adminToken = it) }, "Admin token")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip(UiText.get(R.string.ui_panel_c86b88), DeployKinds.extraBool(h, "webPanel", true), modifier = Modifier.weight(1f)) { setExtra("webPanel", true) }
                        ProtocolChip(UiText.get(R.string.ui_bez_paneli), !DeployKinds.extraBool(h, "webPanel", true), modifier = Modifier.weight(1f)) { setExtra("webPanel", false) }
                    }
                    if (h.kind == DeployKinds.OPENFLUX_KEY) {
                        DeployField(DeployKinds.extraString(h, "docUrl"), { setExtra("docUrl", it.trim()) }, UiText.get(R.string.ui_ssylka_na_dokument_dlya_klyucha))
                    }
                    TextButton(onClick = { h = h.copy(adminToken = DeployKinds.randomToken()) }) { Text(UiText.get(R.string.ui_sgenerirovat_admin_token)) }
                }
            }
            AppPrimaryButton(
                text = if (running) UiText.get(R.string.ui_vypolnyaetsya) else if (isNew) UiText.get(R.string.ui_ustanovit_po_ssh) else UiText.get(R.string.ui_ustanovit_obnovit_po_ssh),
                onClick = {
                    val prepared = h.copy(sshPassword = sshPass).let { base ->
                        when (base.kind) {
                            DeployKinds.CSQTT -> DeployKinds.withExtra(base, "docker" to DeployKinds.extraBool(base, "docker", false))
                            else -> base
                        }
                    }
                    vm.deployServer(prepared) { outcome ->
                        if (outcome.ok) onInstalled(outcome.host.id)
                    }
                },
                enabled = !running && h.host.isNotBlank() && (sshPass.isNotBlank() || h.sshKey.isNotBlank()),
                icon = if (running) null else Icons.Filled.CloudUpload,
                modifier = Modifier.fillMaxWidth(),
            )
            if (running) {
                TextButton(onClick = { vm.cancelDeploy() }, modifier = Modifier.fillMaxWidth()) {
                    Text(UiText.get(R.string.ui_ostanovit), color = MaterialTheme.colorScheme.error)
                }
            }
        }

        val log = deployState.logs
        if (log.isNotBlank() && (!isNew || deployState.running || deployState.error.isNotBlank())) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(UiText.get(R.string.ui_vyvod_ustanovschika), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(
                    deployState.error.ifBlank { deployState.step },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (deployState.error.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    log.takeLast(3200),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
