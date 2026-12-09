package dev.framecraft.app

import dev.framecraft.app.connect.AwgParams
import dev.framecraft.app.connect.Cidr
import dev.framecraft.app.connect.Endpoint
import dev.framecraft.app.connect.Keys
import dev.framecraft.app.connect.MasqueConfig
import dev.framecraft.app.connect.TunnelConfigs
import dev.framecraft.app.connect.TunnelProtocol
import dev.framecraft.app.connect.WarpConfig
import dev.framecraft.app.connect.WgConfig
import dev.framecraft.app.connect.WgPeer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class TunnelConfigsTest {
    private val key = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
    private val key2 = Base64.getEncoder().encodeToString(ByteArray(32) { 9 })

    private fun wg(awg: AwgParams = AwgParams()) = WgConfig(
        privateKey = key,
        addresses = listOf("10.0.0.2/32", "fd00::2/128"),
        peer = WgPeer(publicKey = key2, endpoint = "203.0.113.10:51820"),
        awg = awg,
    )

    @Test
    fun keysValidateBase64Length() {
        assertTrue(Keys.isValid(key))
        assertFalse(Keys.isValid("short"))
        assertEquals(64, Keys.toHex(key).length)
    }

    @Test
    fun cidrValidationCoversV4AndV6() {
        assertTrue(Cidr.isValid("10.0.0.0/8"))
        assertTrue(Cidr.isValid("192.168.1.1"))
        assertTrue(Cidr.isValid("fd00::/8"))
        assertTrue(Cidr.isValid("::1"))
        assertFalse(Cidr.isValid("10.0.0.0/33"))
        assertFalse(Cidr.isValid("999.1.1.1/8"))
        assertFalse(Cidr.isValid("fd00::/129"))
    }

    @Test
    fun endpointValidation() {
        assertTrue(Endpoint.isValid("example.com:51820"))
        assertTrue(Endpoint.isValid("[fd00::1]:51820"))
        assertFalse(Endpoint.isValid("example.com"))
        assertFalse(Endpoint.isValid(":51820"))
        assertFalse(Endpoint.isValid("example.com:0"))
    }

    @Test
    fun validWireGuardProducesIni() {
        val ini = TunnelConfigs.build(TunnelProtocol.WIREGUARD, wg = wg()).getOrThrow()
        assertTrue(ini.contains("[Interface]"))
        assertTrue(ini.contains("PrivateKey = $key"))
        assertTrue(ini.contains("Endpoint = 203.0.113.10:51820"))
        assertTrue(ini.contains("AllowedIPs = 0.0.0.0/0, ::/0"))
        assertTrue(ini.contains("PersistentKeepalive = 25"))
    }

    @Test
    fun invalidKeysAndEndpointAreRejected() {
        val bad = wg().copy(
            privateKey = "nope",
            peer = WgPeer("bad", endpoint = "no-port"),
        )
        val errors = bad.validate()
        assertTrue(errors.any { it.contains("privateKey") })
        assertTrue(errors.any { it.contains("peer.publicKey") })
        assertTrue(errors.any { it.contains("endpoint") })
        assertTrue(TunnelConfigs.build(TunnelProtocol.WIREGUARD, wg = bad).isFailure)
    }

    @Test
    fun awgParametersAppearInIni() {
        val params = AwgParams(jc = 5, jmin = 50, jmax = 500, s1 = 30, s2 = 40, h1 = 1, h2 = 2, h3 = 3, h4 = 4)
        val ini = TunnelConfigs.build(TunnelProtocol.AMNEZIAWG_15, wg = wg(params)).getOrThrow()
        assertTrue(ini.contains("Jc = 5"))
        assertTrue(ini.contains("Jmin = 50"))
        assertTrue(ini.contains("H4 = 4"))
    }

    @Test
    fun awgVersionGatesSpecialPackets() {
        assertTrue(
            TunnelConfigs.build(
                TunnelProtocol.AMNEZIAWG_15,
                wg = wg(AwgParams(jc = 3, i1 = "<b 0x01>")),
            ).isFailure,
        )
        assertTrue(
            TunnelConfigs.build(
                TunnelProtocol.AMNEZIAWG_20,
                wg = wg(AwgParams(jc = 3, i1 = "<b 0x01>", j1 = "<b 0x02>")),
            ).isFailure,
        )
        assertTrue(
            TunnelConfigs.build(
                TunnelProtocol.AMNEZIAWG_20,
                wg = wg(AwgParams(jc = 3, i1 = "<b 0x01>")),
            ).isSuccess,
        )
        assertTrue(
            TunnelConfigs.build(TunnelProtocol.AMNEZIAWG_30, wg = wg(AwgParams(jc = 3))).isFailure,
        )
        assertTrue(
            TunnelConfigs.build(
                TunnelProtocol.AMNEZIAWG_30,
                wg = wg(AwgParams(jc = 3, j1 = "<b 0x03>")),
            ).isSuccess,
        )
        assertTrue(
            TunnelConfigs.build(TunnelProtocol.AMNEZIAWG_31, wg = wg(AwgParams(jc = 3))).isFailure,
        )
        assertTrue(
            TunnelConfigs.build(
                TunnelProtocol.AMNEZIAWG_31,
                wg = wg(AwgParams(jc = 3, i1 = "<b 0x01>", j1 = "<b 0x03>")),
            ).isSuccess,
        )
    }

    @Test
    fun warpConfigBuildsAndValidatesReserved() {
        val warp = WarpConfig(privateKey = key, addresses = listOf("172.16.0.2/32"), peerPublicKey = key2)
        assertTrue(warp.validate().isEmpty())
        assertTrue(warp.toIni().contains("engage.cloudflareclient.com:2408"))
        assertTrue(warp.copy(reserved = byteArrayOf(1, 2)).validate().any { it.contains("reserved") })
        assertTrue(TunnelConfigs.build(TunnelProtocol.WARP, warp = warp).isSuccess)
    }

    @Test
    fun masqueRequiresHttpsAndPairing() {
        val ok = MasqueConfig(proxyUrl = "https://proxy.example:443", certPins = listOf("sha256/abc="))
        assertTrue(ok.validate().isEmpty())
        val bad = MasqueConfig(proxyUrl = "http://proxy", certPins = listOf("abc"), clientCertPath = "/c")
        val errors = bad.validate()
        assertTrue(errors.any { it.contains("https") })
        assertTrue(errors.any { it.contains("sha256") })
        assertTrue(errors.any { it.contains("clientKeyPath") })
        assertEquals("https://proxy.example:443", TunnelConfigs.build(TunnelProtocol.MASQUE_H3, masque = ok).getOrThrow())
    }

    @Test
    fun missingConfigIsFailure() {
        assertTrue(TunnelConfigs.build(TunnelProtocol.WIREGUARD).isFailure)
        assertTrue(TunnelConfigs.build(TunnelProtocol.WARP).isFailure)
        assertTrue(TunnelConfigs.build(TunnelProtocol.MASQUE_H3).isFailure)
    }
}
