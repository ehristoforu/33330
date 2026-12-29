package dev.framecraft.app.ui.screens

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
            title = if (isNew) "Новый ${info.title}" else "Настройка ${info.title}",
            onBack = onBack,
        )

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(info.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(info.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DeployField(h.name, { h = h.copy(name = it) }, "Название")
            DeployField(h.host, { h = h.copy(host = it.trim()) }, "IP / домен VPS")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                DeployField(h.sshUser, { h = h.copy(sshUser = it.trim()) }, "SSH пользователь", Modifier.weight(1f))
                DeployField(h.sshPort.toString(), { v -> v.filter(Char::isDigit).toIntOrNull()?.let { h = h.copy(sshPort = it) } }, "SSH порт", Modifier.width(100.dp), number = true)
            }
            DeployField(sshPass, { sshPass = it; h = h.copy(sshPassword = it) }, "SSH пароль", password = true)
            DeployField(h.keyPassword, { h = h.copy(keyPassword = it) }, "Пароль SSH-ключа", password = true)
            DeployField(h.sshKey, { h = h.copy(sshKey = it) }, "SSH приватный ключ (если без пароля)", singleLine = false, minLines = 2)
            DeployField(h.sudoPassword, { h = h.copy(sudoPassword = it) }, "Пароль sudo (если не root)", password = true)
        }

        AppSectionCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (h.kind) {
                DeployKinds.QWDTT -> {
                    DeployField(h.password, { h = h.copy(password = it) }, "Пароль туннеля")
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
                    }) { Text("Сгенерировать пароль и токен") }
                }
                DeployKinds.CSQTT -> {
                    DeployField(h.password, { h = h.copy(password = it) }, "Пароль туннеля (16 латинских букв и цифр)")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PortField(h, "dtlsPort", "Peer", { v -> h = h.copy(dtlsPort = v)  }, Modifier.weight(1f))
                        PortField(h, "webPort", "Панель", { v -> setPort("webPort", v)  }, Modifier.weight(1f))
                    }
                    DeployField(DeployKinds.extraString(h, "webUser", "admin"), { setExtra("webUser", it) }, "Логин панели")
                    DeployField(DeployKinds.extraString(h, "webSecret"), { setExtra("webSecret", it) }, "Пароль панели")
                    DeployField(DeployKinds.extraString(h, "secretPath"), { setExtra("secretPath", it) }, "Секретный путь панели")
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
                    }) { Text("Сгенерировать пароли и путь") }
                }
                DeployKinds.WDTT_PLUS -> {
                    DeployField(h.password, { h = h.copy(password = it) }, "Главный пароль (8–256 символов)")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PortField(h, "dtlsPort", "DTLS", { v -> h = h.copy(dtlsPort = v)  }, Modifier.weight(1f))
                        PortField(h, "wgPort", "WG", { v -> setPort("wgPort", v)  }, Modifier.weight(1f))
                    }
                    PortField(h, "localPort", "Local", { v -> setPort("localPort", v)  })
                    DeployField(DeployKinds.extraString(h, "dns", "1.1.1.1"), { setExtra("dns", it) }, "DNS")
                    Text("При обновлении клиенты, ключи и привязки сохраняются", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DeployKinds.MRTT -> {
                    DeployField(h.password, { h = h.copy(password = it) }, "Пароль владельца")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PortField(h, "dtlsPort", "DTLS / peer", { v -> h = h.copy(dtlsPort = v)  }, Modifier.weight(1f))
                        PortField(h, "adminPort", "Admin API", { v -> h = h.copy(adminPort = v)  }, Modifier.weight(1f))
                    }
                    PortField(h, "mrttRawPort", "RAW UDP", { v -> setPort("rawPort", v)  })
                    DeployField(DeployKinds.extraString(h, "mdttDomain"), { setExtra("mdttDomain", it.trim()) }, "Домен MDTT (необязательно)")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip("systemd", !DeployKinds.extraBool(h, "docker", false), modifier = Modifier.weight(1f)) { setExtra("docker", false) }
                        ProtocolChip("docker", DeployKinds.extraBool(h, "docker", false), modifier = Modifier.weight(1f)) { setExtra("docker", true) }
                    }
                }
                DeployKinds.FREETURN -> {
                    Text("Способ установки", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip("docker", DeployKinds.extraString(h, "ftMethod", "docker") == "docker", modifier = Modifier.weight(1f)) { setExtra("ftMethod", "docker") }
                        ProtocolChip("systemd", DeployKinds.extraString(h, "ftMethod", "docker") == "systemd", modifier = Modifier.weight(1f)) { setExtra("ftMethod", "systemd") }
                    }
                    Text("VPN на сервере", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip("новый WG", DeployKinds.extraString(h, "ftBackend", "new") == "new", modifier = Modifier.weight(1f)) { setExtra("ftBackend", "new") }
                        ProtocolChip("внешний", DeployKinds.extraString(h, "ftBackend", "new") == "external", modifier = Modifier.weight(1f)) { setExtra("ftBackend", "external") }
                    }
                    PortField(h, "dtlsPort", "Порт FreeTurn", { v -> h = h.copy(dtlsPort = v)  })
                    if (DeployKinds.extraString(h, "ftBackend", "new") == "external") {
                        DeployField(DeployKinds.extraString(h, "ftConnect"), { setExtra("ftConnect", it.trim()) }, "Адрес VPN хост:порт")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            ProtocolChip("udp", DeployKinds.extraString(h, "ftMode", "udp") == "udp", modifier = Modifier.weight(1f)) { setExtra("ftMode", "udp") }
                            ProtocolChip("tcp", DeployKinds.extraString(h, "ftMode", "udp") == "tcp", modifier = Modifier.weight(1f)) { setExtra("ftMode", "tcp") }
                        }
                    } else {
                        PortField(h, "wgPort", "Порт WireGuard", { v -> setPort("wgPort", v)  })
                    }
                    DeployField(DeployKinds.extraString(h, "ftObf", "rtpopus3"), { setExtra("ftObf", it.trim()) }, "Профиль обфускации")
                }
                DeployKinds.OLCRTC -> {
                    val service = DeployKinds.extraString(h, "olService", "jitsi")
                    Text("Сервис звонков", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip("Jitsi", service == "jitsi", modifier = Modifier.weight(1f)) { setExtra("olService", "jitsi") }
                        ProtocolChip("VK Teams", service == "vkteams", modifier = Modifier.weight(1f)) { setExtra("olService", "vkteams") }
                    }
                    DeployField(
                        DeployKinds.extraString(h, "olRoom"),
                        { setExtra("olRoom", it.trim()) },
                        if (service == "vkteams") "Ссылка на звонок VK Teams (необязательно)" else "Ссылка на комнату Jitsi",
                    )
                    Text(
                        if (service == "vkteams") "Если ссылку не указать, сервер создаст гостевой звонок VK Teams сам"
                        else "Ссылка вида https://meet.example.org/room",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> {
                    Text("TLS и панель", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        for (mode in listOf("ip", "domain", "http")) {
                            ProtocolChip(mode, DeployKinds.extraString(h, "tlsMode", "ip") == mode, modifier = Modifier.weight(1f)) { setExtra("tlsMode", mode) }
                        }
                    }
                    if (DeployKinds.extraString(h, "tlsMode", "ip") == "domain") {
                        DeployField(DeployKinds.extraString(h, "domain"), { setExtra("domain", it.trim()) }, "Домен панели")
                        DeployField(DeployKinds.extraString(h, "leEmail"), { setExtra("leEmail", it.trim()) }, "Email для Let's Encrypt")
                    }
                    PortField(h, "httpsPort", "HTTPS порт", { v -> setPort("httpsPort", v)  })
                    DeployField(h.adminToken, { h = h.copy(adminToken = it) }, "Admin token")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ProtocolChip("панель", DeployKinds.extraBool(h, "webPanel", true), modifier = Modifier.weight(1f)) { setExtra("webPanel", true) }
                        ProtocolChip("без панели", !DeployKinds.extraBool(h, "webPanel", true), modifier = Modifier.weight(1f)) { setExtra("webPanel", false) }
                    }
                    if (h.kind == DeployKinds.OPENFLUX_KEY) {
                        DeployField(DeployKinds.extraString(h, "docUrl"), { setExtra("docUrl", it.trim()) }, "Ссылка на документ для ключа")
                    }
                    TextButton(onClick = { h = h.copy(adminToken = DeployKinds.randomToken()) }) { Text("Сгенерировать admin token") }
                }
            }
            AppPrimaryButton(
                text = if (running) "Выполняется…" else if (isNew) "Установить по SSH" else "Установить / обновить по SSH",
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
                    Text("Остановить", color = MaterialTheme.colorScheme.error)
                }
            }
        }

        val log = deployState.logs
        if (log.isNotBlank() && (!isNew || deployState.running || deployState.error.isNotBlank())) {
            AppSectionCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Вывод установщика", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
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
