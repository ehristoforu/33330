package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONObject

data class BackupSummary(
    val profiles: Int,
    val managedHosts: Int,
    val bridgeSets: Int,
    val subscriptions: Int,
    val netMode: String,
    val source: String = "framecraft",
)

object SettingsBackup {
    const val FORMAT = "framecraft_backup"
    const val FORMAT_VERSION = 1
    const val MAX_BYTES = 2 * 1024 * 1024

    fun export(cfg: AppConfig, nowMs: Long = System.currentTimeMillis()): String =
        JSONObject().apply {
            put("format", FORMAT)
            put("formatVersion", FORMAT_VERSION)
            put("exportedAtMs", nowMs)
            put("config", cfg.toJson())
        }.toString(2)

    fun import(current: AppConfig, raw: String): Result<Pair<AppConfig, BackupSummary>> = runCatching {
        if (raw.isBlank()) throw IllegalArgumentException(UiText.get(R.string.ui_pustoy_fayl_rezervnoy_kopii))
        if (raw.toByteArray(Charsets.UTF_8).size > MAX_BYTES) throw IllegalArgumentException(UiText.get(R.string.ui_fayl_rezervnoy_kopii_slishkom_bolshoy))
        val root = JSONObject(raw)
        val format = root.optString("format")
        if (format.isNotBlank() && format != FORMAT) {
            if (LegacyBackupImport.detect(root) == null) throw IllegalArgumentException(UiText.get(R.string.ui_neizvestnyy_format_rezervnoy_kopii))
        }
        val legacy = LegacyBackupImport.detect(root)
        if (legacy != null && format != FORMAT) {
            val result = LegacyBackupImport.apply(current.settings, root)
            val merged = current.copy(settings = result.settings)
            val summary = BackupSummary(
                profiles = merged.profiles.size,
                managedHosts = merged.managedHosts.size,
                bridgeSets = merged.bridgeSets.size,
                subscriptions = merged.subscriptions.size,
                netMode = result.settings.netMode,
                source = result.format,
            )
            return@runCatching merged to summary
        }
        val incoming = AppConfig.fromJson(root.optJSONObject("config") ?: root)
        val profiles = incoming.profiles.ifEmpty { current.profiles }
        val managedHosts = incoming.managedHosts.ifEmpty { current.managedHosts }
        val bridgeSets = incoming.bridgeSets.ifEmpty { current.bridgeSets }
        val subscriptions = incoming.subscriptions.ifEmpty { current.subscriptions }
        val activeId = incoming.activeId.takeIf { id -> profiles.any { it.id == id } }
            ?: current.activeId.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.firstOrNull()?.id.orEmpty()
        val settings = incoming.settings.copy(
            netMode = if (incoming.settings.netMode == "ray" || incoming.settings.netMode == "xray") "base" else incoming.settings.netMode,
        )
        val merged = current.copy(
            activeId = activeId,
            settings = settings,
            profiles = profiles,
            managedHosts = managedHosts,
            bridgeSets = bridgeSets,
            subscriptions = subscriptions,
        )
        val summary = BackupSummary(
            profiles = profiles.size,
            managedHosts = managedHosts.size,
            bridgeSets = bridgeSets.size,
            subscriptions = subscriptions.size,
            netMode = settings.netMode,
        )
        merged to summary
    }
}
