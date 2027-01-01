package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.res.AssetManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class LicenseDocument(
    val title: String,
    val asset: String,
)

internal object LicenseCatalog {
    private val titles = mapOf(
        "framecraft-LICENSE" to "FrameCraft · PolyForm Noncommercial 1.0.0",
        "THIRD-PARTY-NOTICES" to UiText.get(R.string.ui_storonnie_komponenty),
        "psiphon-LICENSE" to "Psiphon",
        "sstp-LICENSE" to "SSTP",
        "radiance-LICENSE" to "Radiance",
        "mirrly-LICENSE" to "Mirrly",
        "mirrly-tgproxy-masque-LICENSE" to "Mirrly TG Proxy · MASQUE",
        "hev-socks5-tunnel-LICENSE" to "hev-socks5-tunnel",
        "hev-socks5-tunnel-core-LICENSE" to "hev-socks5-tunnel core",
        "hev-task-system-LICENSE" to "hev-task-system",
        "hev-wintun-LICENSE" to "wintun",
        "lwip-LICENSE" to "lwIP",
        "hev-yaml-LICENSE" to "yaml",
    )

    fun documents(assets: AssetManager): List<LicenseDocument> {
        val own = assetNames(assets, "licenses").map { name ->
            LicenseDocument(title(name), "licenses/$name")
        }
        val carriers = assetNames(assets, "carrier-licenses").map { name ->
            LicenseDocument(title(name), "carrier-licenses/$name")
        }
        return own.sortedBy { it.title } + carriers.sortedBy { it.title }
    }

    private fun assetNames(assets: AssetManager, dir: String): List<String> =
        runCatching { assets.list(dir)?.toList().orEmpty() }
            .getOrNull()
            .orEmpty()
            .filter { it.endsWith(".txt") || it.endsWith(".md") || it.endsWith("LICENSE") }
            .sorted()

    internal fun title(name: String): String {
        val key = name.substringBeforeLast('.').ifBlank { name }
        titles[key]?.let { return it }
        return key.removeSuffix("-LICENSE").replace('-', ' ').replace('_', ' ')
    }
}

@Composable
internal fun LicensesDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val documents = remember(ctx) { LicenseCatalog.documents(ctx.assets) }
    var selected by remember { mutableStateOf<LicenseDocument?>(null) }
    var content by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(selected?.asset) {
        val asset = selected?.asset ?: return@LaunchedEffect
        content = null
        failed = false
        val loaded = withContext(Dispatchers.IO) {
            runCatching { ctx.assets.open(asset).bufferedReader().use { it.readText() } }.getOrNull()
        }
        if (loaded == null) failed = true else content = loaded
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                selected?.title ?: UiText.get(R.string.ui_litsenzii_otkrytogo_po),
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            val doc = selected
            if (doc == null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        UiText.get(R.string.ui_sobstvennyy_kod_framecraft_rasprostranyaetsya_po),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    ) {
                        documents.forEach { item ->
                            TextButton(
                                onClick = { selected = item },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(item.title)
                            }
                        }
                    }
                }
            } else {
                SelectionContainer {
                    Text(
                        text = when {
                            failed -> UiText.get(R.string.ui_ne_udalos_otkryt_dokument)
                            content == null -> UiText.get(R.string.ui_zagruzka)
                            else -> content.orEmpty()
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    )
                }
            }
        },
        confirmButton = {
            if (selected == null) {
                Button(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) }
            } else {
                TextButton(onClick = {
                    selected = null
                    content = null
                    failed = false
                }) { Text(UiText.get(R.string.ui_nazad)) }
            }
        },
        dismissButton = {
            if (selected != null) {
                TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) }
            }
        },
    )
}
