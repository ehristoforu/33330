package dev.framecraft.app.base.autopilot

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
                return GenomeDecision(generation = generation, reason = "recovered", warpHint = false, changed = true)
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
            return GenomeDecision(generation = generation, reason = "transport_hint", warpHint = true, changed = changed)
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
            1 -> replaceOrAdd(CHAMELEON_RNDSNI_GROUP, "-f-", "chameleon_rndsni")
            2 -> if (hasDisorder()) "disorder_present" else appendGroup(DISORDER_GROUP, "disorder")
            else -> if (hasOob()) "disoob_present" else appendGroup(DISOOB_GROUP, "disoob")
        }
        operatorKey == "rostelecom" -> when (step) {
            1 -> ensureGroup(ROSTELECOM_HOSTFAKE_GROUP, "--hostfakesplit", "hostfake_disorder")
            2 -> ensureGroup(CHAMELEON_RNDSNI_GROUP, "-f-", "chameleon_rndsni")
            else -> ensureGroup(DISOOB_GROUP, "-q1", "disoob")
        }
        operatorKey == "mts" || operatorKey == "megafon" -> when (step) {
            1 -> ensureGroup(ANTI_16KB_MSS_GROUP, "--mss", "mss_anti16kb")
            2 -> ensureGroup(CHAMELEON_RNDSNI_GROUP, "-f-", "chameleon_rndsni")
            else -> ensureGroup(DISOOB_GROUP, "-q1", "disoob")
        }
        else -> when (step) {
            1 -> ensureGroup(ANTI_16KB_GROUP, "--wssize", "anti16kb")
            2 -> ensureGroup(CHAMELEON_GROUP, "-f-", "chameleon")
            else -> ensureGroup(DISOOB_GROUP, "-q", "disoob")
        }
    }

    private fun replaceOrAdd(group: String, marker: String, reason: String): String {
        val index = groups.indexOfFirst { it.contains(marker) }
        if (index >= 0) {
            if (groups[index] == group) return "${reason}_present"
            groups[index] = group
            return reason
        }
        return appendGroup(group, reason)
    }

    private fun appendGroup(group: String, reason: String): String {
        if (groups.size >= MAX_GROUPS) groups.removeAt(groups.lastIndex)
        groups += group
        return reason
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
        if (groups.any { it.contains(marker) }) return "${reason}_present"
        if (groups.size >= MAX_GROUPS) groups.removeAt(groups.lastIndex)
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
        const val ANTI_16KB_GROUP = "--wssize 1024:2097152 -Y -r1+sm -s0+sm -s3+s"
        const val CHAMELEON_GROUP = "-f-1 -r1+s --autottl 2:2-4 -n www.google.com -Q orig,rand"
        const val DISOOB_GROUP = "-q1 -t1 -r1+s"
        const val CHAMELEON_RNDSNI_GROUP = "-f-1 -r1+s --autottl 2:2-4 -n www.google.com -Q orig,rand,rndsni"
        const val DISORDER_GROUP = "-r1+sm -d1 -s0+sm -s3+s --no-drop-sack"
        const val ROSTELECOM_HOSTFAKE_GROUP = "-r1+s -r1+sm -s0+sm --hostfakesplit midsld,disorder -n mail.ru"
        const val ANTI_16KB_MSS_GROUP = "--mss 216 --wssize 1024:2097152 -r1+s -r1+sm -d1 -s0+sm -s3+s"
    }
}
