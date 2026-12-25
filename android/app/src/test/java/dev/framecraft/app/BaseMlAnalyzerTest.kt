package dev.framecraft.app

import dev.framecraft.app.base.BaseMlAnalyzer
import dev.framecraft.app.base.BaseMlFeedback
import dev.framecraft.app.base.BaseNetworkFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseMlAnalyzerTest {
    @Test
    fun mobileStrictCarrierProducesMobileTemplateAndSni() {
        val features = BaseNetworkFeatures(
            mobile = true,
            carrier = "MTS",
            networkType = "LTE",
            signalLevel = 3,
            validated = true,
            metered = true,
            downstreamKbps = 8000,
            googleMs = 180,
            youtubeMs = 120,
            discordMs = 400,
        )
        val strategy = BaseMlAnalyzer.analyze(features)
        assertEquals(BaseMlAnalyzer.DYNAMIC_ID, strategy.id)
        assertTrue(strategy.tags.any { it.startsWith("template:") })
        assertEquals("www.youtube.com", strategy.sni)
        assertTrue(strategy.args.any { it.contains("autottl") || it == "--autottl" })
    }

    @Test
    fun weakSignalChoosesLightTemplate() {
        val features = BaseNetworkFeatures(
            wifi = true,
            signalLevel = 1,
            validated = true,
            downstreamKbps = 600,
            googleMs = 1200,
            youtubeMs = 1100,
        )
        assertEquals("light", BaseMlAnalyzer.templateOf(BaseMlAnalyzer.analyze(features)))
    }

    @Test
    fun captivePortalStillSelectsStrategyQuickly() {
        val features = BaseNetworkFeatures(
            wifi = true,
            validated = false,
            captivePortal = true,
            signalLevel = 0,
        )
        val strategy = BaseMlAnalyzer.analyze(features)
        assertEquals("light", BaseMlAnalyzer.templateOf(strategy))
        assertTrue(strategy.args.isNotEmpty())
    }

    @Test
    fun feedbackPromotesPreviouslySuccessfulTemplate() {
        val features = BaseNetworkFeatures(wifi = true, signalLevel = 3, validated = true, downstreamKbps = 8000, googleMs = 100, youtubeMs = 100)
        assertEquals("balanced", BaseMlAnalyzer.templateOf(BaseMlAnalyzer.analyze(features)))
        val feedback = List(8) { BaseMlFeedback("aggressive", ok = true, pqOk = true, ms = 250) }
        assertEquals("aggressive", BaseMlAnalyzer.templateOf(BaseMlAnalyzer.analyze(features, feedback)))
    }

    @Test
    fun choosableSniPrefersReachableTarget() {
        val sni = BaseMlAnalyzer.chooseSni(
            BaseNetworkFeatures(youtubeMs = -1, googleMs = 150, discordMs = 300, validated = true),
        )
        assertEquals("www.google.com", sni)
        assertEquals(
            "discord.com",
            BaseMlAnalyzer.chooseSni(BaseNetworkFeatures(googleMs = 900, discordMs = 80, validated = true)),
        )
    }

    @Test
    fun dynamicStrategyUsesExistingBlobAliasesOnly() {
        val inputs = listOf(
            BaseNetworkFeatures(wifi = true, signalLevel = 4, validated = true, googleMs = 80, youtubeMs = 70, udpAvailable = true),
            BaseNetworkFeatures(mobile = true, carrier = "Beeline", signalLevel = 2, validated = true, googleMs = 300, youtubeMs = 250, udpAvailable = false),
            BaseNetworkFeatures(mobile = true, carrier = "MegaFon", signalLevel = 1, validated = true, googleMs = 900, youtubeMs = 850, udpAvailable = true),
        )
        val knownBlobs = setOf(
            "active_discord", "quic_google2", "quic_google3", "tls_google", "tls_google3",
            "tls_sochi_park", "tls_sferum", "tls_max",
        )
        inputs.forEach { features ->
            val args = BaseMlAnalyzer.analyze(features).args
            args.filter { it.contains("{blob:") }.forEach { token ->
                val name = token.substringAfter("{blob:").substringBefore("}")
                assertTrue("unknown blob $name", name in knownBlobs)
            }
            assertFalse(args.any { it.contains("{sni}") })
        }
    }

    @Test
    fun operatorProfilesDriveMlTemplatesAndTags() {
        val mts = BaseMlAnalyzer.analyze(
            BaseNetworkFeatures(
                mobile = true,
                carrier = "MTS",
                carrierCode = "25001",
                networkType = "LTE",
                signalLevel = 3,
                validated = true,
                googleMs = 200,
                youtubeMs = 150,
                udpAvailable = true,
            ),
        )
        assertEquals("mobile", BaseMlAnalyzer.templateOf(mts))
        assertTrue(mts.tags.contains("mts"))
        assertTrue(mts.tags.contains("operator"))
        assertTrue(mts.tags.contains("16kb"))
        assertFalse(mts.args.contains("--mss"))
        assertTrue(mts.args.contains("--wssize"))

        val tele2 = BaseMlAnalyzer.analyze(
            BaseNetworkFeatures(
                mobile = true,
                carrier = "Tele2",
                carrierCode = "25020",
                networkType = "LTE",
                signalLevel = 2,
                validated = true,
                googleMs = 350,
                youtubeMs = 300,
                udpAvailable = true,
            ),
        )
        assertEquals("mobile", BaseMlAnalyzer.templateOf(tele2))
        assertTrue(tele2.tags.contains("tele2"))
        assertTrue(tele2.tags.contains("chameleon"))
        assertTrue(tele2.args.any { it.contains("rndsni") })
        assertTrue(tele2.args.contains("2:2-4"))

        val rt = BaseMlAnalyzer.analyze(
            BaseNetworkFeatures(
                wifi = true,
                carrier = "Ростелеком",
                signalLevel = 4,
                validated = true,
                downstreamKbps = 10000,
                googleMs = 80,
                youtubeMs = 70,
                udpAvailable = true,
            ),
        )
        assertEquals("balanced", BaseMlAnalyzer.templateOf(rt))
        assertTrue(rt.tags.contains("rostelecom"))
        assertTrue(rt.tags.contains("16kb"))
        assertTrue(rt.args.contains("--hostfakesplit"))
        assertFalse(rt.args.any { it == "-o1" || it.startsWith("-o1") })
    }

    @Test
    fun everyTemplateArgumentsValidate() {
        val samples = listOf(
            BaseNetworkFeatures(wifi = true, signalLevel = 4, validated = true, googleMs = 80, youtubeMs = 70, udpAvailable = true),
            BaseNetworkFeatures(mobile = true, carrier = "MTS", signalLevel = 2, validated = true, googleMs = 300, youtubeMs = 250, udpAvailable = false),
            BaseNetworkFeatures(mobile = true, carrier = "MegaFon", signalLevel = 0, validated = true, googleMs = 900, youtubeMs = 850, udpAvailable = true),
            BaseNetworkFeatures(wifi = true, validated = false, signalLevel = 0),
        )
        samples.forEach { features ->
            val strategy = BaseMlAnalyzer.analyze(features)
            val validation = dev.framecraft.app.base.BaseStrategyBuilder.validateTokens(strategy.args)
            assertTrue("${BaseMlAnalyzer.templateOf(strategy)}: ${validation.errors}", validation.ok)
        }
    }
}
