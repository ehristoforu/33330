package dev.framecraft.app.base.autopilot

object AutopilotSynthesizer {
    private const val ANTI_16KB_GROUP = "--wssize 1024:2097152 -Y -r1+sm -s0+sm -s3+s"
    private const val DISORDER_FALLBACK = "-r1+sm -d1 -s0+sm -s3+s"
    private const val DISOOB_RESCUE = "-q1 -t1 -r1+s"
    private const val MAX_GROUPS = 4

    fun synthesize(
        observations: List<ProbeObservation>,
        measuredInTtl: Int?,
        isMobile: Boolean,
    ): AutopilotPlan? {
        val winners = observations.filter { it.ok && it.args.isNotBlank() }
        if (winners.isEmpty()) return null
        val profile = AutopilotAnalyzer.buildProfile(observations, measuredInTtl, isMobile)
        val hasNonOobPq = winners.any { it.pqOk && !AutopilotAnalyzer.isOobArgs(it.args) }
        val hasNonOobAny = winners.any { !AutopilotAnalyzer.isOobArgs(it.args) }
        val preferMobileDisorder = isMobile && winners.any { obs ->
            obs.pqOk && AutopilotAnalyzer.hasDisorder(obs.args)
        }
        val best = winners.sortedWith(
            compareByDescending<ProbeObservation> { it.pqOk }
                .thenByDescending { if (hasNonOobPq || hasNonOobAny) !AutopilotAnalyzer.isOobArgs(it.args) else true }
                .thenByDescending { if (preferMobileDisorder) AutopilotAnalyzer.hasDisorder(it.args) else true }
                .thenByDescending { it.bytes }
                .thenBy { it.ms },
        ).first()

        val groups = ArrayList<String>()
        val categories = HashSet<String>()
        fun addGroup(args: String, category: String) {
            val clean = args.trim()
            if (clean.isEmpty() || groups.size >= MAX_GROUPS) return
            if (groups.any { it == clean } || category in categories) return
            groups += clean
            categories += category
        }

        addGroup(best.args, categoryOf(best.args))
        for (winner in winners) {
            if (groups.size >= MAX_GROUPS) break
            if (!isMobile && hasNonOobAny && AutopilotAnalyzer.isOobArgs(winner.args)) continue
            if (isMobile && profile.disorderOk && groups.size >= 2 && AutopilotAnalyzer.isCleanSplitArgs(winner.args)) continue
            addGroup(winner.args, categoryOf(winner.args))
        }
        if (profile.shaper16kbDetected && groups.none { it.contains("--wssize") && it.contains("1024:2097152") }) {
            addGroup(ANTI_16KB_GROUP, "anti16kb")
        }
        val minTtl = (if (isMobile) 2 else 3).coerceAtMost(profile.safeFakeTtlMax)
        if (!AutopilotAnalyzer.hasFake(best.args) && groups.none { AutopilotAnalyzer.hasFake(it) }) {
            val anti = if (profile.shaper16kbDetected) " --wssize 1024:2097152" else ""
            addGroup(
                "-f-1 -r1+s --autottl 2:$minTtl-${profile.safeFakeTtlMax} -n www.google.com -Q orig,rand$anti",
                "chameleon",
            )
        }
        if (!AutopilotAnalyzer.hasFake(best.args) && groups.none { AutopilotAnalyzer.hasDisorder(it) }) {
            val anti = if (profile.shaper16kbDetected) " --wssize 1024:2097152" else ""
            addGroup("$DISORDER_FALLBACK$anti", "disorder")
        }
        if (isMobile || !profile.cleanSplitOk) {
            val anti = if (profile.shaper16kbDetected) " --wssize 1024:2097152" else ""
            addGroup("$DISOOB_RESCUE$anti", "disoob")
        }
        val dsl = groups.joinToString(" -At,r,s ")
        val preset = when {
            profile.shaper16kbDetected -> "aggressive16kb"
            isMobile -> "mobile"
            else -> "balanced"
        }
        return AutopilotPlan(
            preset = preset,
            groups = groups,
            dslArgs = dsl,
            tspuProfile = profile.compactTag(),
            profile = profile,
            primaryLabel = best.label,
            primaryStrategyId = best.strategyId,
        )
    }

    fun categoryOf(args: String): String = when {
        AutopilotAnalyzer.hasFake(args) -> "chameleon"
        AutopilotAnalyzer.isCleanSplitArgs(args) -> "clean_split"
        AutopilotAnalyzer.isOobArgs(args) -> "disoob"
        AutopilotAnalyzer.hasDisorder(args) -> "disorder"
        else -> "other"
    }
}
