package dev.framecraft.app

import dev.framecraft.app.base.autopilot.AutopilotAnalyzer
import dev.framecraft.app.base.autopilot.AutopilotGenomeLearner
import dev.framecraft.app.base.autopilot.AutopilotSynthesizer
import dev.framecraft.app.base.autopilot.AutopilotTriplet
import dev.framecraft.app.base.autopilot.AutopilotTripletStore
import dev.framecraft.app.base.autopilot.ProbeObservation
import dev.framecraft.app.base.autopilot.TspuBlockKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutopilotTest {
    private fun ok(id: String, args: String, pq: Boolean = true, bytes: Long = 28_672, ms: Long = 400) =
        ProbeObservation(id, id, args, ok = true, pqOk = pq, bytes = bytes, ms = ms, errorKind = "")

    private fun fail(id: String, args: String, errorKind: String, bytes: Long = 0) =
        ProbeObservation(id, id, args, ok = false, pqOk = false, bytes = bytes, ms = 3000, errorKind = errorKind)

    @Test
    fun classifiesBlockSignaturesAndSafeTtl() {
        val obs = listOf(fail("f", "-s1+s", "timeout_body_16kb", 16_384))
        val (kind, shaper) = AutopilotAnalyzer.classifyBlockKind(obs)
        assertEquals(TspuBlockKind.THROTTLE_16KB, kind)
        assertTrue(shaper)
        assertEquals(4, AutopilotAnalyzer.safeTtlCap(119, true))
        assertEquals(5, AutopilotAnalyzer.safeTtlCap(54, false))
        assertEquals(4, AutopilotAnalyzer.safeTtlCap(null, true))
        val rst = AutopilotAnalyzer.classifyBlockKind(listOf(fail("r", "-s1+s", "reset")))
        assertEquals(TspuBlockKind.SNI_RESET, rst.first)
    }

    @Test
    fun wifiSynthesizesCleanGroupFirstWithoutOob() {
        val obs = listOf(
            ok("flow", "-r1+s -r1+sm -s0+s -s0+sm -s0+se"),
            ok("oob", "-q1 -t1 -r1+s"),
        )
        val plan = AutopilotSynthesizer.synthesize(obs, 54, isMobile = false)
        assertNotNull(plan)
        val p = plan!!
        assertEquals("flow", p.primaryStrategyId)
        assertTrue(p.dslArgs.startsWith("-r1+s -r1+sm"))
        assertTrue(p.dslArgs.contains(" -At,r,s "))
        assertTrue(p.dslArgs.contains("--chameleon").not() && p.dslArgs.contains("-f-1"))
        assertFalse(p.groups.any { AutopilotAnalyzer.isOobArgs(it) })
        assertTrue(p.tspuProfile.contains("pq_ok"))
        assertTrue(p.tspuProfile.contains("clean_split"))
    }

    @Test
    fun mobilePrefersDisorderAndAddsDisoobRescue() {
        val obs = listOf(
            ok("flow", "-r1+s -r1+sm -s0+s -s0+sm -s0+se"),
            ok("disorder", "-r1+sm -d1 -s0+sm -s3+s"),
            ok("tiny", "--mss 216 -r1+s -s0+sm"),
        )
        val plan = AutopilotSynthesizer.synthesize(obs, 119, isMobile = true)
        assertNotNull(plan)
        val p = plan!!
        assertEquals("disorder", p.primaryStrategyId)
        assertTrue(p.profile.disorderOk)
        assertTrue(p.groups.size <= 4)
        assertTrue(p.dslArgs.contains("-q1 -t1 -r1+s"))
        assertTrue(p.tspuProfile.contains("ttl4"))
    }

    @Test
    fun shaperAddsAnti16kbGroupAndChameleonTtl() {
        val obs = listOf(
            fail("flow_16kb", "-r1+s -r1+sm", "timeout_body_16kb", 16_384),
            ok("cham", "-f-1 -r1+s", pq = true),
        )
        val plan = AutopilotSynthesizer.synthesize(obs, 119, isMobile = true)
        assertNotNull(plan)
        val p = plan!!
        assertEquals("aggressive16kb", p.preset)
        assertTrue(p.dslArgs.contains("--wssize 1024:2097152"))
        assertTrue(p.tspuProfile.contains("16kb_shaper"))
        assertTrue(p.groups.size <= 4)
    }

    @Test
    fun operatorProfilesGuideSynthesisForTele2RostelecomAndMts() {
        val tele2Obs = listOf(
            ok("fake", "-f-1 -r1+s --autottl 2:2-4 -n www.google.com -Q orig,rand,rndsni"),
            ok("disorder", "-r1+sm -d1 -s0+sm -s3+s --no-drop-sack"),
        )
        val tele2 = AutopilotSynthesizer.synthesize(tele2Obs, 119, isMobile = true, operatorKey = "tele2")
        assertNotNull(tele2)
        assertEquals("fake", tele2!!.primaryStrategyId)
        assertEquals("tele2", tele2.profile.operatorKey)
        assertTrue(tele2.tspuProfile.contains("op_tele2"))
        assertTrue(tele2.tspuProfile.contains("mobile"))

        val rtObs = listOf(
            ok("flow", "-r1+s -r1+sm -s0+s -s0+sm -s0+se"),
            ok("oob", "-q1 -t1 -r1+s"),
        )
        val rt = AutopilotSynthesizer.synthesize(rtObs, 54, isMobile = false, operatorKey = "rostelecom")
        assertNotNull(rt)
        val rtPlan = rt!!
        assertEquals("flow", rtPlan.primaryStrategyId)
        assertFalse(rtPlan.groups.any { AutopilotAnalyzer.isOobArgs(it) })
        assertTrue(rtPlan.groups.any { it.contains("--hostfakesplit") })
        assertTrue(rtPlan.tspuProfile.contains("op_rostelecom"))
        assertTrue(rtPlan.tspuProfile.contains("wifi"))

        val mtsObs = listOf(
            fail("flow_16kb", "-r1+s -r1+sm", "timeout_body_16kb", 16_384),
            ok("cham", "-f-1 -r1+s", pq = true),
        )
        val mts = AutopilotSynthesizer.synthesize(mtsObs, 119, isMobile = true, operatorKey = "mts")
        assertNotNull(mts)
        val mtsPlan = mts!!
        assertFalse(mtsPlan.dslArgs.contains("--mss"))
        assertTrue(mtsPlan.dslArgs.contains("--wssize 1024:2097152"))
        assertTrue(mtsPlan.groups.size <= 4)
        assertTrue(mtsPlan.tspuProfile.contains("op_mts"))
    }

    @Test
    fun genomeLearnerKeepsFakeFamilyForTele2() {
        val learner = AutopilotGenomeLearner()
        learner.reset(
            "-f-1 -r1+s --autottl 2:3-4 -n www.google.com",
            operatorKey = "tele2",
            fakePrimary = true,
        )
        assertFalse(learner.evaluate(0, 0, 0).changed)
        val first = learner.evaluate(512, 0, 4_000)
        assertTrue(first.changed)
        assertEquals(1, first.generation)
        assertTrue(first.dslArgs!!.contains("rndsni"))
        assertTrue(first.dslArgs!!.contains("2:2-4"))
    }

    @Test
    fun structuredWinnerKeepsYoutubeCascadeThroughSynthesisAndGenome() {
        val obs = listOf(
            ok("flow", "-T2:16384 -Kq --drop-quic -An -Kt -V443 -r1+s -At,r,s"),
        )
        val plan = AutopilotSynthesizer.synthesize(obs, 54, isMobile = false)
        assertNotNull(plan)
        val dsl = plan!!.dslArgs
        assertTrue(dsl.contains("-H googlevideo.com,youtube.com"))
        val learner = AutopilotGenomeLearner()
        learner.reset(dsl, operatorKey = "tele2", fakePrimary = true)
        learner.evaluate(0, 0, 0)
        val decision = learner.evaluate(512, 0, 4_000)
        assertTrue(decision.changed)
        assertTrue(decision.dslArgs!!.contains("-H googlevideo.com,youtube.com"))
        assertTrue(decision.dslArgs!!.contains("rndsni"))
    }

    @Test
    fun tripletStoreRoundTripsAndExpiresFailures() {
        val store = AutopilotTripletStore()
        val rec = AutopilotTriplet(
            networkKey = "cell_1_mccmnc_25001",
            ispAsn = "mccmnc_25001",
            strategyId = "s1",
            label = "S1",
            args = "-r1+s -s0+sm",
            scoreBps = 120000,
            handshakeMs = 80,
            updatedAtMs = 1000,
            failures = 0,
            tspuProfile = "clean|pq_ok|ttl4|clean_split",
        )
        store.recordSuccess(rec)
        assertEquals("s1", store.lookup("cell_1_mccmnc_25001", "mccmnc_25001")?.strategyId)
        assertEquals("s1", store.lookup("wifi_other", "mccmnc_25001")?.strategyId)
        val restored = AutopilotTripletStore().loadText(store.serialize())
        assertEquals(rec.args, restored.lookup("cell_1_mccmnc_25001", "mccmnc_25001")?.args)
        restored.recordFailure("cell_1_mccmnc_25001", "mccmnc_25001", "s1")
        assertNotNull(restored.lookup("cell_1_mccmnc_25001", "mccmnc_25001"))
        restored.recordFailure("cell_1_mccmnc_25001", "mccmnc_25001", "s1")
        restored.recordFailure("cell_1_mccmnc_25001", "mccmnc_25001", "s1")
        assertNull(restored.lookup("cell_1_mccmnc_25001", "mccmnc_25001"))
        assertTrue(AutopilotTripletStore.computeScore(28_672, 200, 80) > 0)
    }

    @Test
    fun genomeLearnerMutatesCascadeAndEscalatesTransportHint() {
        val learner = AutopilotGenomeLearner()
        learner.reset("-r1+s")
        assertFalse(learner.evaluate(0, 0, 0).changed)
        var now = 4_000L
        val first = learner.evaluate(512, 0, now)
        assertTrue(first.changed)
        assertEquals(1, first.generation)
        assertTrue(first.dslArgs!!.contains("--wssize 1024:2097152"))
        assertTrue(learner.evaluate(2048, 0, now + 4_000).dslArgs == null)
        now += 12_000L
        val second = learner.evaluate(4096, 0, now)
        assertEquals(2, second.generation)
        assertTrue(second.dslArgs!!.contains("-f-1"))
        now += 12_000L
        val third = learner.evaluate(6144, 0, now)
        assertEquals(3, third.generation)
        assertTrue(third.dslArgs!!.contains("-q1 -t1"))
        now += 12_000L
        val fourth = learner.evaluate(8192, 0, now)
        assertTrue(fourth.warpHint)
        assertNull(fourth.dslArgs)
        val healthy = learner.evaluate(8192L + 512L * 1024, 0, now + 4_000)
        assertTrue(healthy.warpHint)
        val recovered = learner.evaluate(8192L + 1024L * 1024, 0, now + 8_000)
        assertFalse(recovered.warpHint)
    }
}
