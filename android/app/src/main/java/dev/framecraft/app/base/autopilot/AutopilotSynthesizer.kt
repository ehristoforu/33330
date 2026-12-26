package dev.framecraft.app.base.autopilot

import dev.framecraft.app.base.BaseBuiltins
import dev.framecraft.app.base.StrategyOperatorCatalog

object AutopilotSynthesizer {
    private const val TLS_HEAD = "-Kt -V443 "
    private const val ANTI_16KB_GROUP = TLS_HEAD + "--wssize 1024:2097152 -Y -r1+sm -s0+sm -s3+s"
    private const val MSS_ANTI_16KB_GROUP = TLS_HEAD + "--wssize 1024:2097152 -r1+s -r1+sm -s0+s -s0+sm -s0+se -d1 -s0+sm -s3+s --no-drop-sack"
    private const val DISORDER_FALLBACK = TLS_HEAD + "-r1+sm -d1 -s0+sm -s3+s"
    private const val ROSTELECOM_FALLBACK = TLS_HEAD + "-r1+s -r1+sm -s0+sm --hostfakesplit midsld,disorder -n mail.ru"
    private const val DISOOB_RESCUE = TLS_HEAD + "-q1 -t1 -r1+s"
    private const val MAX_GROUPS = 4

    fun synthesize(
        observations: List<ProbeObservation>,
        measuredInTtl: Int?,
        isMobile: Boolean,
        operatorKey: String = "",
    ): AutopilotPlan? {
        val winners = observations.filter { it.ok && it.args.isNotBlank() }
        if (winners.isEmpty()) return null
        val operator = StrategyOperatorCatalog.profile(operatorKey)
        val profile = AutopilotAnalyzer.buildProfile(observations, measuredInTtl, isMobile, operatorKey)
        val hasNonOobPq = winners.any { it.pqOk && !AutopilotAnalyzer.isOobArgs(it.args) }
        val hasNonOobAny = winners.any { !AutopilotAnalyzer.isOobArgs(it.args) }
        val preferFakePrimary = operator?.prefersFakePrimary == true && winners.any { obs ->
            obs.pqOk && AutopilotAnalyzer.hasFake(obs.args)
        }
        val preferMobileDisorder = isMobile && !preferFakePrimary && winners.any { obs ->
            obs.pqOk && AutopilotAnalyzer.hasDisorder(obs.args)
        }
        val best = winners.sortedWith(
            compareByDescending<ProbeObservation> { it.pqOk }
                .thenByDescending { if (hasNonOobPq || hasNonOobAny) !AutopilotAnalyzer.isOobArgs(it.args) else true }
                .thenByDescending { AutopilotAnalyzer.hasYoutubeFilter(it.args) }
                .thenByDescending { if (preferFakePrimary) AutopilotAnalyzer.hasFake(it.args) else true }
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
            val mss = operator?.recommendsMss == true && groups.none { it.contains("--mss") }
            addGroup(if (mss) MSS_ANTI_16KB_GROUP else ANTI_16KB_GROUP, "anti16kb")
        }
        val minTtl = (if (isMobile) 2 else 3).coerceAtMost(profile.safeFakeTtlMax)
        if (!AutopilotAnalyzer.hasFake(best.args) && groups.none { AutopilotAnalyzer.hasFake(it) }) {
            val anti = if (profile.shaper16kbDetected) " --wssize 1024:2097152" else ""
            val mods = if (isMobile || operator?.prefersFakePrimary == true) "-Q orig,rand,rndsni" else "-Q orig,rand"
            addGroup(
                TLS_HEAD + "-f-1 -r1+s --autottl 2:$minTtl-${profile.safeFakeTtlMax} -n www.google.com $mods$anti",
                "chameleon",
            )
        }
        if (!AutopilotAnalyzer.hasFake(best.args) && groups.none { AutopilotAnalyzer.hasDisorder(it) }) {
            val anti = if (profile.shaper16kbDetected) " --wssize 1024:2097152" else ""
            val fallback = if (operator?.avoidOobFirstGroup == true || operator?.prefersCleanSplit == true) {
                ROSTELECOM_FALLBACK
            } else {
                DISORDER_FALLBACK
            }
            addGroup("$fallback$anti", "disorder")
        }
        if (isMobile || !profile.cleanSplitOk) {
            val anti = if (profile.shaper16kbDetected) " --wssize 1024:2097152" else ""
            addGroup("$DISOOB_RESCUE$anti", "disoob")
        }
        val structured = Regex("(^|\\s)(-K[trhudq]|-An\\b|-T\\d|-V\\d|--filter)").containsMatchIn(best.args)
        val youtubeFiltered = AutopilotAnalyzer.hasYoutubeFilter(best.args)
        val head = if (structured && !youtubeFiltered) BaseBuiltins.youtubeHead(isMobile) + " -An " else ""
        val dsl = head + groups.joinToString(" -At,r,s ")
        val preset = when {
            profile.shaper16kbDetected -> "aggressive16kb"
            isMobile -> if (operator?.prefersFakePrimary == true) "mobile_chameleon" else "mobile"
            else -> if (operator?.prefersCleanSplit == true) "clean_isp" else "balanced"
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
