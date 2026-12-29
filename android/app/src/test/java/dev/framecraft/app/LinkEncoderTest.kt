package dev.framecraft.app

import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.Server
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LinkEncoderTest {
    private fun profile(protocol: String, cfg: String, port: Int = 56000, password: String = "0123456789abcdef") =
        Profile(
            name = "Test",
            server = Server("1.2.3.4", port, 56003, password),
            protocol = protocol,
            carrier = "turn",
            provider = "vk",
            authMode = "account",
            invite = "abcdefghijklmnop1234",
            carrierConfig = cfg,
        )

    @Test
    fun qwdttRoundTrip() {
        val p = profile("qwdtt", """{"type":"qwdtt","server":"1.2.3.4","server_port":56000,"password":"0123456789abcdef","hashes":"abcdefghijklmnop1234"}""")
        val link = dev.framecraft.app.data.LinkEncoder.encode(p)
        assertEquals(true, link.startsWith("qwdtt://config?"))
        val got = LinkParser.parse(link)
        assertEquals("qwdtt", got.protocol)
        assertEquals("1.2.3.4", got.server.host)
        assertEquals("0123456789abcdef", got.server.password)
    }

    @Test
    fun wdttPlusRoundTrip() {
        val p = profile("wdttplus", """{"type":"wdttplus","server":"1.2.3.4","server_port":56000,"password":"0123456789abcdef","hashes":"abcdefghijklmnop1234","wg_port":56001,"local_port":9000}""")
        val link = dev.framecraft.app.data.LinkEncoder.encode(p)
        assertEquals(true, link.startsWith("wdtt://connect?"))
        val got = LinkParser.parse(link)
        assertEquals("wdttplus", got.protocol)
        assertEquals("1.2.3.4", got.server.host)
        assertEquals("0123456789abcdef", got.server.password)
    }

    @Test
    fun csqttRoundTrip() {
        val p = profile("csqtt", """{"type":"csqtt","server":"1.2.3.4","server_port":46000,"password":"Abcdefgh12345678","hashes":[]}""", port = 46000, password = "Abcdefgh12345678")
        val link = dev.framecraft.app.data.LinkEncoder.encode(p)
        assertEquals(true, link.startsWith("csqtt://connect?"))
        val got = LinkParser.parse(link)
        assertEquals("csqtt", got.protocol)
        assertEquals("Abcdefgh12345678", got.server.password)
    }

    @Test
    fun mrttRoundTrip() {
        val p = profile("mrtt", """{"type":"mrtt","server":"1.2.3.4","server_port":46000,"password":"0123456789abcdef"}""", port = 46000)
        val link = dev.framecraft.app.data.LinkEncoder.encode(p)
        assertEquals(true, link.startsWith("mrtt://"))
        val got = LinkParser.parse(link)
        assertEquals("mrtt", got.protocol)
        assertEquals("0123456789abcdef", got.server.password)
    }

    @Test
    fun freeturnRoundTrip() {
        val p = profile("freeturn", """{"type":"freeturn","server":"1.2.3.4","server_port":56000,"provider":"vk","links":"abcdefghijklmnop1234"}""")
        val link = dev.framecraft.app.data.LinkEncoder.encode(p)
        assertEquals(true, link.startsWith("freeturn://"))
        val got = LinkParser.parse(link)
        assertEquals("freeturn", got.protocol)
        assertEquals("1.2.3.4", got.server.host)
    }

    @Test
    fun openFluxRoundTrip() {
        val p = profile("openflux", """{"transports":[{"type":"direct","dial":"1.2.3.4:56000"}]}""")
        val link = dev.framecraft.app.data.LinkEncoder.encode(p)
        assertEquals(true, link.startsWith("openflux://v1/"))
        val got = LinkParser.parse(link)
        assertEquals("openflux", got.protocol)
        assertEquals("0123456789abcdef", got.server.password)
    }

    @Test
    fun openFluxKeyRoundTrip() {
        val p = profile("openfluxkey", """{"transport":"yandex","doc_url":"https://docs.yandex.ru/doc","key_token":"of_key_123"}""")
        val link = dev.framecraft.app.data.LinkEncoder.encode(p)
        assertEquals(true, link.startsWith("openflux://import?data="))
        val got = LinkParser.parse(link)
        assertEquals("openfluxkey", got.protocol)
    }

    @Test
    fun toTsRoundTrip() {
        val inner = """{"version":1,"peer":"1.2.3.4","webrtc_port":56000,"turn_port":56003,"password":"password123","device_id":"00000000-0000-4000-8000-000000000001","provider":"vk","provider_data":{}}"""
        val p = profile("tots", """{"type":"tots","config":$inner}""")
        val link = dev.framecraft.app.data.LinkEncoder.encode(p)
        assertEquals(true, link.startsWith("tots://"))
        val got = LinkParser.parse(link)
        assertEquals("tots", got.protocol)
        assertEquals("1.2.3.4", got.server.host)
        assertEquals(56000, got.server.port)
        assertEquals("password123", got.server.password)
    }

    @Test
    fun joreyRoundTrip() {
        val inner = """{"version":1,"wss":"1.2.3.4:4141","https":"1.2.3.4:4142","tlsName":"example.com","seed":"seed","caPem":"-----BEGIN CERTIFICATE-----\nAA==\n-----END CERTIFICATE-----","psk":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"}"""
        val p = profile("jorey", """{"type":"jorey","config":$inner}""")
        val link = dev.framecraft.app.data.LinkEncoder.encode(p)
        assertEquals(true, link.startsWith("jorey://"))
        val got = LinkParser.parse(link)
        assertEquals("jorey", got.protocol)
        assertEquals("1.2.3.4", got.server.host)
    }

    @Test
    fun customFrameCraftLinkRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            LinkParser.parse("framecraft://v1/abc")
        }
        val p = profile("turn", "{}")
        assertThrows(IllegalArgumentException::class.java) {
            dev.framecraft.app.data.LinkEncoder.encode(p)
        }
    }
}
