package dev.framecraft.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.DnsResolverPreset
import dev.framecraft.app.data.Profile
import dev.framecraft.app.dns.DnsRouter
import dev.framecraft.app.proxy.LocalHttpProxy
import dev.framecraft.app.ui.components.AppSecondaryButton
import dev.framecraft.app.ui.components.AppSectionCard
import dev.framecraft.app.ui.components.HintText
import dev.framecraft.app.ui.components.ProtocolChip

@Composable
fun DnsMainPanel(
    vm: AppViewModel,
    cfg: AppConfig,
    router: DnsRouter.State,
    profiles: List<Profile>,
    selectedProfile: Profile?,
    resolver: DnsResolverPreset?,
    onSelectProfile: (Profile) -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenResolvers: () -> Unit,
    speedMode: String,
    onSpeedMode: (String) -> Unit,
) {
    val auto = cfg.settings.dnsAuto
    DnsAutoModeCard(auto = auto) { enabled -> vm.setDnsAuto(enabled) }
    if (auto) {
        DnsAutoCard(vm = vm, cfg = cfg, router = router)
    } else {
        AppSectionCard(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "DNS-профиль",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "Все профили",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickableText { onOpenProfiles() },
                )
            }
            if (profiles.isEmpty()) {
                HintText("Импортируйте DNS-ключ во вкладке «Профили».")
            } else {
                profiles.forEach { profile ->
                    val on = selectedProfile?.id == profile.id
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        ProtocolChip(
                            profile.name.ifBlank { profile.server.host },
                            on,
                            modifier = Modifier.fillMaxWidth(),
                        ) { onSelectProfile(profile) }
                        Text(
                            profileSummary(profile),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        AppSectionCard(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Резолверы",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                resolver?.let { "${it.name} · ${it.servers.size} серверов" } ?: "Список не выбран",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (resolver != null && resolver.servers.isNotEmpty()) {
                Text(
                    resolver.servers.take(3).joinToString(", ") + if (resolver.servers.size > 3) " …" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AppSecondaryButton(
                text = "Пресеты резолверов",
                onClick = onOpenResolvers,
                modifier = Modifier.fillMaxWidth(),
                height = 44.dp,
            )
        }
    }
    DnsSpeedCard(speedMode = speedMode, onSelect = onSpeedMode)
    DnsProxyCard(vm = vm, cfg = cfg)
    ProbeCard(vm = vm)
}

@Composable
private fun DnsSpeedCard(speedMode: String, onSelect: (String) -> Unit) {
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Скорость DNS",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProtocolChip("Обычный", speedMode == "balanced", modifier = Modifier.weight(1f)) { onSelect("balanced") }
            ProtocolChip("Быстрый", speedMode == "fast", modifier = Modifier.weight(1f)) { onSelect("fast") }
            ProtocolChip("Турбо", speedMode == "turbo", modifier = Modifier.weight(1f)) { onSelect("turbo") }
        }
        HintText(
            when (speedMode) {
                "fast" -> "Быстрый: больше окон, параллельных запросов и повторов пакетов. Применяется при следующем подключении."
                "turbo" -> "Турбо: максимальные окна, буферы и FEC-восстановление для максимальной пропускной способности. Применяется при следующем подключении."
                else -> "Обычный: сбалансированные параметры движка."
            },
        )
    }
}

@Composable
private fun DnsProxyCard(vm: AppViewModel, cfg: AppConfig) {
    val s = cfg.settings
    var portText by remember(s.dnsHttpProxyPort) { mutableStateOf(s.dnsHttpProxyPort.toString()) }
    val active = LocalHttpProxy.isRunning() && LocalHttpProxy.port == s.dnsHttpProxyPort
    AppSectionCard(
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "HTTP-прокси",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    when {
                        s.dnsHttpProxyEnabled && active -> "Активен на 127.0.0.1:${s.dnsHttpProxyPort}"
                        s.dnsHttpProxyEnabled -> "Запустится вместе с DNS-туннелем"
                        else -> "Выключен"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (s.dnsHttpProxyEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = s.dnsHttpProxyEnabled,
                onCheckedChange = { enabled -> vm.updateSettings { it.copy(dnsHttpProxyEnabled = enabled) } },
            )
        }
        if (s.dnsHttpProxyEnabled) {
            Text(
                "Локальный порт (только 127.0.0.1)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { value -> portText = value.filter(Char::isDigit).take(5) },
                    label = { Text("Порт") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                val parsed = portText.toIntOrNull()
                AppSecondaryButton(
                    text = "Применить",
                    onClick = {
                        if (parsed != null) {
                            vm.updateSettings { it.copy(dnsHttpProxyPort = parsed.coerceIn(1024, 65535)) }
                            vm.notify("Порт HTTP-прокси: ${parsed.coerceIn(1024, 65535)}")
                        }
                    },
                    enabled = parsed != null && parsed in 1024..65535 && parsed != s.dnsHttpProxyPort,
                    modifier = Modifier.weight(0.8f),
                    height = 46.dp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(8080, 8888, 10809).forEach { port ->
                    ProtocolChip("$port", s.dnsHttpProxyPort == port, modifier = Modifier.weight(1f)) {
                        vm.updateSettings { it.copy(dnsHttpProxyPort = port) }
                    }
                }
            }
            HintText("Работает поверх SOCKS5-туннеля DNS-ядра. Подключите приложения к http://127.0.0.1:${s.dnsHttpProxyPort}. Порт меняется при следующем подключении.")
        }
    }
}

private fun Modifier.clickableText(onClick: () -> Unit): Modifier = clickable(onClick = onClick)

private fun profileSummary(profile: Profile): String = buildString {
    append(profile.protocol)
    if (profile.server.host.isNotBlank()) append(" · ${profile.server.host}")
    if (profile.dns.isNotEmpty()) append(" · ${profile.dns.size} резолверов")
}
