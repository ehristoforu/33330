package dev.framecraft.app.base.autopilot

enum class TspuBlockKind(val tag: String) {
    NONE("clean"),
    SNI_RESET("sni_rst"),
    SNI_ZERO_EOF("zero_eof"),
    SNI_BLACKHOLE("sni_blackhole"),
    TLS_ALERT("tls_alert"),
    HTTP_REDIRECT("http_redirect"),
    THROTTLE_16KB("16kb_shaper"),
    HARD_BLOCK("hard_block"),
    OFFLINE("offline"),
}

data class ProbeObservation(
    val strategyId: String,
    val label: String,
    val args: String,
    val ok: Boolean,
    val pqOk: Boolean,
    val bytes: Long,
    val ms: Long,
    val errorKind: String,
    val attempts: Int = 1,
    val successes: Int = if (ok) 1 else 0,
)

data class TspuProfile(
    val blockKind: TspuBlockKind,
    val measuredInTtl: Int?,
    val safeFakeTtlMax: Int,
    val pqTlsVerified: Boolean,
    val shaper16kbDetected: Boolean,
    val cleanSplitOk: Boolean,
    val disorderOk: Boolean,
    val fakeOk: Boolean,
    val oobOk: Boolean,
    val operatorKey: String = "",
    val networkKind: String = "",
) {
    fun compactTag(): String {
        val tags = ArrayList<String>(7)
        if (blockKind != TspuBlockKind.NONE) tags += blockKind.tag
        if (pqTlsVerified) tags += "pq_ok"
        tags += "ttl$safeFakeTtlMax"
        if (networkKind.isNotBlank()) tags += networkKind
        if (operatorKey.isNotBlank()) tags += "op_$operatorKey"
        tags += when {
            cleanSplitOk -> "clean_split"
            disorderOk -> "disorder"
            fakeOk -> "chameleon"
            oobOk -> "disoob"
            else -> "fallback"
        }
        return tags.joinToString("|")
    }
}

data class AutopilotPlan(
    val preset: String,
    val groups: List<String>,
    val dslArgs: String,
    val tspuProfile: String,
    val profile: TspuProfile,
    val primaryLabel: String,
    val primaryStrategyId: String,
)

data class AutopilotSnapshot(
    val state: String = "idle",
    val diagnosis: String = "idle",
    val tspuProfile: String = "",
    val synthesizedArgs: String = "",
    val activeLabel: String = "",
    val activeStrategyId: String = "",
    val recommendControl: Boolean = false,
    val fromCache: Boolean = false,
    val cachedTriplets: Int = 0,
    val networkKey: String = "default",
    val ispAsn: String = "unknown",
    val whitelistSuspected: Boolean = false,
    val genomeGeneration: Int = 0,
    val genomeNote: String = "",
    val warpHint: Boolean = false,
    val updatedAtMs: Long = 0L,
)

data class AutopilotTriplet(
    val networkKey: String,
    val ispAsn: String,
    val strategyId: String,
    val label: String,
    val args: String,
    val scoreBps: Long,
    val handshakeMs: Long,
    val updatedAtMs: Long,
    val failures: Int,
    val tspuProfile: String,
)
