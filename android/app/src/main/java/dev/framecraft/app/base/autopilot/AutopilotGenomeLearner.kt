package dev.framecraft.app.base.autopilot
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

data class GenomeDecision(
    val dslArgs: String? = null,
    val generation: Int = 0,
    val reason: String = "",
    val warpHint: Boolean = false,
    val changed: Boolean = false,
)

class AutopilotGenomeLearner {
    private var baseline = ""
    private var groups: MutableList<String> = ArrayList()
    private var baseCount = 0
    private var generation = 0
    private var lastMutationAtMs = -COOLDOWN_MS
    private var lastRxBytes = -1L
    private var lastNowMs = 0L
    private var warpHint = false
    private var healthyTicks = 0
    private var operatorKey = ""
    private var fakePrimary = false

    fun reset(dslArgs: String, operatorKey: String = "", fakePrimary: Boolean = false) {
        baseline = dslArgs.trim()
        groups = splitGroups(baseline).toMutableList()
        baseCount = groups.size
        generation = 0
        lastMutationAtMs = -COOLDOWN_MS
        lastRxBytes = -1L
        lastNowMs = 0L
        warpHint = false
        healthyTicks = 0
        this.operatorKey = operatorKey
        this.fakePrimary = fakePrimary
    }

    fun evaluate(rxBytes: Long, failures: Int, nowMs: Long): GenomeDecision {
        if (baseline.isBlank()) return GenomeDecision()
        if (lastRxBytes < 0) {
            lastRxBytes = rxBytes
            lastNowMs = nowMs
            return GenomeDecision(generation = generation, warpHint = warpHint)
        }
        val delta = (rxBytes - lastRxBytes).coerceAtLeast(0L)
        val dt = (nowMs - lastNowMs).coerceAtLeast(1L)
        lastRxBytes = rxBytes
        lastNowMs = nowMs
        val stalled = failures > 0 || (delta in 1L..4096L && dt >= 3_000L)
        if (!stalled) {
            healthyTicks++
            if (warpHint && healthyTicks >= 2) {
                warpHint = false
                return GenomeDecision(generation = generation, reason = UiText.get(R.string.ui_vosstanovleno), warpHint = false, changed = true)
            }
            return GenomeDecision(generation = generation, warpHint = warpHint)
        }
        healthyTicks = 0
        if (nowMs - lastMutationAtMs < COOLDOWN_MS) {
            return GenomeDecision(generation = generation, warpHint = warpHint)
        }
        if (generation >= MAX_MUTATIONS) {
            val changed = !warpHint
            warpHint = true
            lastMutationAtMs = nowMs
            return GenomeDecision(generation = generation, reason = UiText.get(R.string.ui_smena_kanala), warpHint = true, changed = changed)
        }
        generation++
        lastMutationAtMs = nowMs
        val reason = mutate(generation)
        val dsl = groups.joinToString(GROUP_SEPARATOR)
        return GenomeDecision(
            dslArgs = dsl,
            generation = generation,
            reason = reason,
            warpHint = warpHint,
            changed = true,
        )
    }

    private fun mutate(step: Int): String = when {
        fakePrimary || operatorKey == "tele2" -> when (step) {
            1 -> replaceOrAdd(CHAMELEON_RNDSNI_GROUP, "-f-", UiText.get(R.string.ui_klon_s_rndsni))
            2 -> if (hasDisorder()) UiText.get(R.string.ui_disorder_uzhe_est) else appendGroup(DISORDER_GROUP, UiText.get(R.string.ui_dobavlen_disorder))
            else -> if (hasOob()) UiText.get(R.string.ui_srochnyy_bayt_uzhe_est) else appendGroup(DISOOB_GROUP, UiText.get(R.string.ui_dobavlen_srochnyy_bayt))
        }
        operatorKey == "rostelecom" -> when (step) {
            1 -> ensureGroup(ROSTELECOM_HOSTFAKE_GROUP, "--hostfakesplit", UiText.get(R.string.ui_razbienie_hosta))
            2 -> ensureGroup(CHAMELEON_RNDSNI_GROUP, "-f-", UiText.get(R.string.ui_klon_s_rndsni))
            else -> ensureGroup(DISOOB_GROUP, "-q1", UiText.get(R.string.ui_dobavlen_srochnyy_bayt))
        }
        operatorKey == "mts" || operatorKey == "megafon" -> when (step) {
            1 -> ensureGroup(ANTI_16KB_MSS_GROUP, "--wssize", UiText.get(R.string.ui_okno_16_kb_i_multirec))
            2 -> ensureGroup(CHAMELEON_RNDSNI_GROUP, "-f-", UiText.get(R.string.ui_klon_s_rndsni))
            else -> ensureGroup(DISOOB_GROUP, "-q1", UiText.get(R.string.ui_dobavlen_srochnyy_bayt))
        }
        else -> when (step) {
            1 -> ensureGroup(ANTI_16KB_GROUP, "--wssize", UiText.get(R.string.ui_okno_16_kb_e67627))
            2 -> ensureGroup(CHAMELEON_GROUP, "-f-", UiText.get(R.string.ui_klon_clienthello))
            else -> ensureGroup(DISOOB_GROUP, "-q", UiText.get(R.string.ui_dobavlen_srochnyy_bayt))
        }
    }

    private fun replaceOrAdd(group: String, marker: String, reason: String): String {
        val index = groups.indexOfFirst { it.contains(marker) && !hasServiceSplit(it) }
        if (index >= 0) {
            val prefix = selectionPrefix(groups[index])
            val body = if (prefix.isNotBlank() && group.startsWith(TLS_HEAD)) group.removePrefix(TLS_HEAD) else group
            val replacement = listOf(prefix, body).filter { it.isNotBlank() }.joinToString(" ")
            if (groups[index] == replacement) return UiText.get(R.string.ui_uzhe_est, reason)
            groups[index] = replacement
            return reason
        }
        return appendGroup(group, reason)
    }

    private fun appendGroup(group: String, reason: String): String {
        val limit = maxOf(MAX_GROUPS, baseCount + 1)
        if (groups.size >= limit) {
            if (groups.lastIndex < baseCount) return UiText.get(R.string.ui_limit_grupp, reason)
            groups.removeAt(groups.lastIndex)
        }
        groups += group
        return reason
    }

    private fun hasServiceSplit(group: String): Boolean =
        group.split(Regex("\\s+")).any { it == "-An" }

    private fun selectionPrefix(group: String): String {
        val tokens = group.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token == "-H" || token == "-K" || token == "-V" -> {
                    if (i + 1 >= tokens.size) break
                    out += token
                    out += tokens[i + 1]
                    i += 2
                }
                token.startsWith("-H") || token.startsWith("-K") || token.startsWith("-V") || token.startsWith("-T") -> {
                    out += token
                    i++
                }
                token.startsWith("-W") && (token.contains('.') || token.count { it == ':' } >= 2) -> {
                    out += token
                    i++
                }
                token == "--circular" || token == "--host-cache" -> {
                    out += token
                    i++
                }
                else -> break
            }
        }
        return out.joinToString(" ")
    }

    private fun hasDisorder(): Boolean = groups.any { group ->
        group.split(Regex("\\s+")).any { token -> token.startsWith("-d") && !token.startsWith("--") }
    }

    private fun hasOob(): Boolean = groups.any { group ->
        group.split(Regex("\\s+")).any { token ->
            token == "-o" || token == "-q" ||
                (token.startsWith("-o") || token.startsWith("-q")) && !token.startsWith("--")
        }
    }

    private fun ensureGroup(group: String, marker: String, reason: String): String {
        if (groups.any { it.contains(marker) }) return UiText.get(R.string.ui_uzhe_est, reason)
        val limit = maxOf(MAX_GROUPS, baseCount + 1)
        if (groups.size >= limit) {
            if (groups.lastIndex < baseCount) return UiText.get(R.string.ui_limit_grupp, reason)
            groups.removeAt(groups.lastIndex)
        }
        groups += group
        return reason
    }

    private fun splitGroups(dsl: String): List<String> =
        dsl.split(GROUP_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }

    companion object {
        const val COOLDOWN_MS = 12_000L
        const val MAX_MUTATIONS = 3
        const val MAX_GROUPS = 4
        const val GROUP_SEPARATOR = " -At,r,s "
        private const val TLS_HEAD = "-Kt -V443 "
        const val ANTI_16KB_GROUP = TLS_HEAD + "--wssize 1024:2097152 -Y -r1+sm -s0+sm -s3+s"
        const val CHAMELEON_GROUP = TLS_HEAD + "-f-1 -r1+s --autottl 2:2-4 -n www.google.com -Q orig,rand"
        const val DISOOB_GROUP = TLS_HEAD + "-q1 -t1 -r1+s"
        const val CHAMELEON_RNDSNI_GROUP = TLS_HEAD + "-f-1 -r1+s --autottl 2:2-4 -n www.google.com -Q orig,rand,rndsni"
        const val DISORDER_GROUP = TLS_HEAD + "-r1+sm -d1 -s0+sm -s3+s --no-drop-sack"
        const val ROSTELECOM_HOSTFAKE_GROUP = TLS_HEAD + "-r1+s -r1+sm -s0+sm --hostfakesplit midsld,disorder -n mail.ru"
        const val ANTI_16KB_MSS_GROUP = TLS_HEAD + "--wssize 1024:2097152 -r1+s -r1+sm -s0+s -s0+sm -s0+se -d1 -s0+sm -s3+s --no-drop-sack"
    }
}
