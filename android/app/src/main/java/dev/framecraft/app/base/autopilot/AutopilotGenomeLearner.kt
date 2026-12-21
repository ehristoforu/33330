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

    fun reset(dslArgs: String) {
        baseline = dslArgs.trim()
        groups = splitGroups(baseline).toMutableList()
        generation = 0
        lastMutationAtMs = -COOLDOWN_MS
        lastRxBytes = -1L
        lastNowMs = 0L
        warpHint = false
        healthyTicks = 0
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
        val reason = when (generation) {
            1 -> ensureGroup(ANTI_16KB_GROUP, "--wssize", "anti16kb")
            2 -> ensureGroup(CHAMELEON_GROUP, "-f-", "chameleon")
            else -> ensureGroup(DISOOB_GROUP, "-q", "disoob")
        }
        val dsl = groups.joinToString(GROUP_SEPARATOR)
        return GenomeDecision(
            dslArgs = dsl,
            generation = generation,
            reason = reason,
            warpHint = warpHint,
            changed = true,
        )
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
    }
}
