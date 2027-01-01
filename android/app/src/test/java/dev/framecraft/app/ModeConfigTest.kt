package dev.framecraft.app

import dev.framecraft.app.connect.AwgJunk
import dev.framecraft.app.connect.AwgParams
import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.DirectModeConfigBuilder
import dev.framecraft.app.connect.DnsCatalog
import dev.framecraft.app.connect.MasqueSmartDns
import dev.framecraft.app.connect.ModeSecrets
import dev.framecraft.app.connect.ParsedVpnConfig
import dev.framecraft.app.connect.VpnConfigParser
import dev.framecraft.app.connect.WarpEndpoints
import dev.framecraft.app.connect.WarpEngine
import dev.framecraft.app.connect.WarpIdentity
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ModeConfigTest {
    @Test
    fun catalogResolvesModesAndPresets() {
        assertEquals(BaseModeCatalog.BASE, BaseModeCatalog.normalize("unknown"))
        assertEquals(BaseModeCatalog.AUTOWARP, BaseModeCatalog.normalize(" WARP "))
        assertEquals(BaseModeCatalog.AUTOWARP, BaseModeCatalog.normalize("awg"))
        assertEquals(BaseModeCatalog.AUTOWARP, BaseModeCatalog.normalize("autowarp"))
        assertEquals("Гибрид", BaseModeCatalog.label("hybrid"))
        assertEquals("162.159.192.1:500", BaseModeCatalog.endpointFor(AppSettings(warpEndpointPreset = "engage")))
        assertEquals("1.2.3.4:2408", BaseModeCatalog.endpointFor(AppSettings(warpEndpointPreset = "custom", customWarpEndpoint = " 1.2.3.4:2408 ")))
        assertEquals("", BaseModeCatalog.endpointFor(AppSettings(warpEndpointPreset = "auto")))
        assertEquals(AwgJunk(8, 24, 88), BaseModeCatalog.junkFor("aggressive"))
        assertEquals("", BaseModeCatalog.i1For("off"))
        assertTrue(BaseModeCatalog.i1For("compact").isNotEmpty())
        assertEquals("", BaseModeCatalog.i1For("auto"))
        assertEquals("https://dns.google/dns-query", BaseModeCatalog.dnsUrlFor("google"))
        assertEquals(listOf("8.8.8.8", "8.8.4.4"), BaseModeCatalog.dnsServersFor("google"))
        assertEquals(listOf("1.1.1.1", "1.0.0.1"), BaseModeCatalog.dnsServersFor("auto"))
        assertEquals("https://d.webshiftvpn.ru/dns-query", BaseModeCatalog.dnsUrlFor("webshift"))
        assertEquals(listOf("31.31.207.68"), BaseModeCatalog.dnsServersFor("webshift"))
        assertEquals("https://dns.dns-ai.ru/dns-query", DnsCatalog.dohFor("dnsai"))
        assertEquals("https://dns.wlrus.cfd/dns-query", DnsCatalog.dohFor("wlrus"))
        assertEquals("auto", DnsCatalog.normalize("unknown"))
    }

    @Test
    fun parserReadsAwgConfAndReserved() {
        val conf = """
            [Interface]
            PrivateKey = $modeConfigTestKey
            Address = 172.16.0.2/32, 2606:4700::2/128
            DNS = 1.1.1.1, 1.0.0.1
            MTU = 1280
            Jc = 4
            Jmin = 40
            Jmax = 70
            S1 = 20
            S2 = 12
            S3 = 7
            S4 = 9
            H1 = 101
            H2 = 202
            H3 = 303
            H4 = 404
            I1 = <b 0x01>

            [Peer]
            PublicKey = $modeConfigTestPeer
            PresharedKey = $modeConfigTestPsk
            Endpoint = engage.cloudflareclient.com:2408
            Reserved = 108, 125, 1
        """.trimIndent()
        val parsed = VpnConfigParser.parse(conf, "my-awg.conf").getOrThrow()
        assertEquals("my-awg", parsed.label)
        assertEquals(modeConfigTestKey, parsed.privateKey)
        assertEquals(modeConfigTestPeer, parsed.peerPublicKey)
        assertEquals(modeConfigTestPsk, parsed.presharedKey)
        assertEquals("172.16.0.2", parsed.addressV4)
        assertEquals("2606:4700::2", parsed.addressV6)
        assertEquals(listOf("1.1.1.1", "1.0.0.1"), parsed.dns)
        assertEquals(listOf(108, 125, 1), parsed.reserved)
        assertTrue(parsed.isWarp)
        assertEquals(4, parsed.awg.jc)
        assertEquals(40, parsed.awg.jmin)
        assertEquals(70, parsed.awg.jmax)
        assertEquals(20, parsed.awg.s1)
        assertEquals(12, parsed.awg.s2)
        assertEquals(7, parsed.awg.s3)
        assertEquals(9, parsed.awg.s4)
        assertEquals(101L, parsed.awg.h1)
        assertEquals(404L, parsed.awg.h4)
        assertEquals("<b 0x01>", parsed.awg.i1)
        val ini = VpnConfigParser.toIni(parsed)
        assertTrue(ini.contains("S3 = 7"))
        assertTrue(ini.contains("Reserved = 108, 125, 1"))
        assertTrue(VpnConfigParser.parse("", "x").isFailure)
        assertTrue(VpnConfigParser.parse("[Interface]\nPrivateKey = bad\n[Peer]\nPublicKey = $modeConfigTestPeer\nEndpoint = 1.2.3.4:2408", "x").isFailure)
        val clientIdConf = conf.replace("Reserved = 108, 125, 1", "ClientId = bH0B")
        assertEquals(listOf(108, 125, 1), VpnConfigParser.parse(clientIdConf, "cid.conf").getOrThrow().reserved)
        val ranged = conf.replace("Jmax = 70", "Jmax = 2000").replace("H1 = 101", "H1 = 101-202")
        val rangedParsed = VpnConfigParser.parse(ranged).getOrThrow()
        assertEquals(1024, rangedParsed.awg.jmax)
        assertEquals(101L, rangedParsed.awg.h1)
    }

    @Test
    fun parserAcceptsReservedFormats() {
        assertEquals(listOf(108, 125, 1), VpnConfigParser.parseReserved("108, 125, 1"))
        assertEquals(listOf(108, 125, 1), VpnConfigParser.parseReserved("bH0B"))
        assertEquals(listOf(108, 125, 1), VpnConfigParser.parseReserved("6c7d01"))
        assertEquals(listOf(0, 0, 0), VpnConfigParser.parseReserved(""))
        assertEquals(listOf(0, 0, 0), VpnConfigParser.parseReserved("300,1,2"))
    }

    @Test
    fun identityAndProfileRoundTrip() {
        val identity = WarpIdentity(
            privateKey = modeConfigTestKey,
            publicKey = modeConfigTestPeer,
            peerPublicKey = modeConfigTestPeer,
            clientId = "bH0B",
            reserved = listOf(108, 125, 1),
            addressV4 = "172.16.0.2",
            addressV6 = "2606:4700::2",
        )
        assertTrue(identity.isValid())
        val restored = WarpIdentity.fromJson(identity.toJson().toString())
        assertEquals(identity, restored)
        val raw = identity.toJson().put("addressV4", "172.16.0.2/32").put("addressV6", "2606:4700::2/128")
        val stripped = WarpIdentity.fromJson(raw.toString())
        assertEquals("172.16.0.2", stripped?.addressV4)
        assertEquals("2606:4700::2", stripped?.addressV6)
        assertNull(WarpIdentity.fromJson(JSONObject().put("ok", false).toString()))

        val profile = ParsedVpnConfig(
            label = "awg",
            privateKey = modeConfigTestKey,
            peerPublicKey = modeConfigTestPeer,
            endpoint = "1.2.3.4:51820",
            dns = listOf("9.9.9.9"),
            reserved = listOf(1, 2, 3),
            awg = AwgParams(jc = 3, jmin = 10, jmax = 20, s1 = 1, s2 = 2, s3 = 3, s4 = 4, h1 = 5, h2 = 6, h3 = 7, h4 = 8, i1 = "<r 4>"),
        )
        val back = ParsedVpnConfig.fromJson(profile.toJson().toString())
        assertEquals(profile, back)
    }
}
