package dev.framecraft.app.tor
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import IPtProxy.IPtProxy
import android.content.Context
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.Profile

enum class TorTransport(val id: String) {
    AUTO("auto"),
    CUSTOM("custom"),
    SNOWFLAKE("snowflake"),
    SNOWFLAKE_AMP("snowflake-amp"),
    OBFS4("obfs4"),
    MEEK("meek"),
    DIRECT("direct");

    val hasBuiltinBridges: Boolean
        get() = this == SNOWFLAKE || this == SNOWFLAKE_AMP || this == OBFS4 || this == MEEK

    companion object {
        fun normalize(stored: String, hasOwnBridges: Boolean): TorTransport = when (stored.lowercase().trim()) {
            "custom" -> CUSTOM
            "snowflake" -> SNOWFLAKE
            "snowflake-amp", "snowflake_amp" -> SNOWFLAKE_AMP
            "obfs4" -> OBFS4
            "meek", "meek_lite" -> MEEK
            "direct" -> DIRECT
            "auto", "webtunnel" -> AUTO
            "" -> if (hasOwnBridges) CUSTOM else AUTO
            else -> AUTO
        }

        fun label(t: TorTransport): String = when (t) {
            AUTO -> UiText.get(R.string.ui_avto)
            CUSTOM -> UiText.get(R.string.ui_svoi_mosty_a3008c)
            SNOWFLAKE -> "Snowflake"
            SNOWFLAKE_AMP -> "Snowflake AMP"
            OBFS4 -> "obfs4"
            MEEK -> "Meek"
            DIRECT -> "Direct"
        }
    }
}

data class TorSpec(
    val mode: TorTransport,
    val plugin: String?,
    val pluginKey: String,
    val bridges: List<String>,
    val amp: Boolean,
    val source: String,
) {
    val label: String get() = TorTransport.label(mode)
}

object TorPlanner {
    fun modeFor(cfg: AppConfig, p: Profile): TorTransport = TorTransport.normalize(
        p.torTransport.ifBlank { cfg.settings.torTransport },
        p.torBridges.isNotBlank() || p.torBridgeSetId.isNotBlank() || p.torBridgeGroup.isNotBlank(),
    )

    fun build(ctx: Context, cfg: AppConfig, p: Profile): TorSpec =
        specFor(ctx, cfg, p, modeFor(cfg, p))

    fun specFor(ctx: Context, cfg: AppConfig, p: Profile, mode: TorTransport): TorSpec {
        if (mode == TorTransport.AUTO) {
            return autoSpecs(ctx, cfg).firstOrNull() ?: tune(cfg, snowflakeSpec(ctx))
        }
        val spec = when (mode) {
            TorTransport.CUSTOM -> customSpec(cfg, p)
            TorTransport.SNOWFLAKE -> snowflakeSpec(ctx)
            TorTransport.SNOWFLAKE_AMP -> snowflakeAmpSpec(ctx)
            TorTransport.OBFS4 -> builtinSpec(ctx, TorTransport.OBFS4, BuiltinBridges.obfs4(ctx), IPtProxy.Obfs4, "obfs4")
            TorTransport.MEEK -> builtinSpec(ctx, TorTransport.MEEK, BuiltinBridges.meek(ctx), IPtProxy.MeekLite, "meek_lite")
            TorTransport.DIRECT -> TorSpec(TorTransport.DIRECT, null, "", emptyList(), false, "direct")
            TorTransport.AUTO -> snowflakeSpec(ctx)
        }
        return tune(cfg, spec)
    }

    fun autoSpecs(ctx: Context, cfg: AppConfig): List<TorSpec> = autoSpecs(cfg)

    fun autoSpecs(cfg: AppConfig): List<TorSpec> {
        val lines = cfg.autoBridges.bridges.map { it.trim() }.filter { TorBridges.kindOf(it) != null }
        if (lines.isEmpty()) return emptyList()
        val grouped = lines.groupBy { TorBridges.kindOf(it) ?: "" }
        return TorBridges.AUTO_KINDS.mapNotNull { kind ->
            val selected = grouped[kind]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val plugin = when (kind) {
                "webtunnel" -> IPtProxy.Webtunnel
                "obfs4" -> IPtProxy.Obfs4
                "snowflake" -> IPtProxy.Snowflake
                "meek" -> IPtProxy.MeekLite
                "vanilla" -> null
                else -> return@mapNotNull null
            }
            tune(cfg, TorSpec(TorTransport.AUTO, plugin, pluginKeyFor(plugin), selected, false, "auto"))
        }
    }

    fun builtinWebtunnelSpec(ctx: Context): TorSpec? {
        val lines = BuiltinBridges.webtunnel(ctx)
        if (lines.isEmpty()) return null
        return TorSpec(TorTransport.AUTO, IPtProxy.Webtunnel, "webtunnel", lines, false, "builtin")
    }

    private fun tune(cfg: AppConfig, spec: TorSpec): TorSpec =
        if (cfg.settings.torMasking && cfg.settings.torIatJunk && spec.bridges.isNotEmpty()) {
            spec.copy(bridges = TorBridges.applyIat(spec.bridges, 2))
        } else spec

    private fun customSpec(cfg: AppConfig, p: Profile): TorSpec = customSpecs(cfg, p).first()

    fun customSpecs(cfg: AppConfig, p: Profile): List<TorSpec> {
        val (bridges, source) = customBridges(cfg, p)
        if (bridges.isEmpty()) {
            throw IllegalStateException(UiText.get(R.string.ui_net_mostov_dobavte_gruppu_vo_vkladke_profili))
        }
        val grouped = LinkedHashMap<String, MutableList<String>>()
        for (line in bridges) {
            val kind = TorBridges.kindOf(line) ?: continue
            grouped.getOrPut(kind) { mutableListOf() } += line
        }
        if (grouped.isEmpty()) throw IllegalStateException(UiText.get(R.string.ui_net_podderzhannyh_mostov))
        return grouped.map { (kind, lines) ->
            val plugin = pluginForKind(kind)
            tune(cfg, TorSpec(TorTransport.CUSTOM, plugin, pluginKeyFor(plugin), lines, false, source))
        }
    }

    private fun customBridges(cfg: AppConfig, p: Profile): Pair<List<String>, String> {
        val own = p.torBridges.lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }
        if (own.isNotEmpty()) {
            return own to p.torBridgeGroup.ifBlank { p.name.ifBlank { "custom" } }
        }
        if (p.torBridgeGroup.isNotBlank()) {
            val sibling = cfg.profiles.firstOrNull {
                it.torBridgeGroup == p.torBridgeGroup && it.torBridges.isNotBlank()
            }
            if (sibling != null) return customBridges(cfg, sibling)
        }
        val set = cfg.bridgeSets.firstOrNull { it.id == cfg.settings.torCustomBridgeSetId }
            ?: cfg.bridgeSets.firstOrNull { it.id == p.torBridgeSetId }
            ?: cfg.bridgeSets.firstOrNull { it.profileId == p.id }
        return set?.bridges.orEmpty() to (set?.name ?: "custom")
    }

    private fun snowflakeSpec(ctx: Context): TorSpec =
        builtinSpec(ctx, TorTransport.SNOWFLAKE, BuiltinBridges.snowflake(ctx), IPtProxy.Snowflake, "snowflake")

    private fun snowflakeAmpSpec(ctx: Context): TorSpec {
        val base = BuiltinBridges.snowflake(ctx)
        if (base.isEmpty()) throw IllegalStateException(UiText.get(R.string.ui_net_vstroennyh_snowflake_mostov))
        val bridges = base.mapIndexed { i, line -> TorBridges.ampRebuild(line, i) }
        return TorSpec(TorTransport.SNOWFLAKE_AMP, IPtProxy.Snowflake, "snowflake", bridges, true, "snowflake-amp")
    }

    private fun builtinSpec(
        ctx: Context,
        mode: TorTransport,
        bridges: List<String>,
        plugin: String,
        key: String,
    ): TorSpec = TorSpec(mode, plugin, key, bridges, false, mode.id)

    fun pluginFor(lines: List<String>): String? {
        val kind = lines.firstNotNullOfOrNull { TorBridges.kindOf(it) } ?: return null
        return pluginForKind(kind)
    }

    private fun pluginForKind(kind: String): String? = when (kind) {
        "webtunnel" -> IPtProxy.Webtunnel
        "obfs4" -> IPtProxy.Obfs4
        "snowflake" -> IPtProxy.Snowflake
        "meek" -> IPtProxy.MeekLite
        "vanilla" -> null
        "dnstt" -> throw IllegalStateException(UiText.get(R.string.ui_dnstt_ne_podderzhivaetsya_etoy_sborkoy_iptproxy))
        else -> null
    }

    fun pluginKeyFor(plugin: String?): String = when (plugin) {
        IPtProxy.Webtunnel -> "webtunnel"
        IPtProxy.Obfs4 -> "obfs4"
        IPtProxy.MeekLite -> "meek_lite"
        IPtProxy.Snowflake -> "snowflake"
        else -> ""
    }
}
