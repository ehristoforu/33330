package dev.framecraft.app

import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.ProfileCompat
import dev.framecraft.app.data.Room
import dev.framecraft.app.data.S3
import dev.framecraft.app.data.Server
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.data.modeCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileCompatBlockersTest {
    @Test
    fun nativeImportAndCredentialBlockers() {
        assertEquals(
            listOf("OpenFlux: импортируйте ссылку openflux://"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "openflux")),
        )
        assertEquals(
            listOf("OpenFlux: импортируйте ссылку openflux://"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "openfluxkey")),
        )
        assertEquals(
            listOf("olcRTC: импортируйте ссылку olcrtc://"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "olcrtc")),
        )
        assertEquals(
            listOf("S3-профиль: импортируйте профиль"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "s3bypass")),
        )
        assertEquals(
            listOf("AI-профиль: импортируйте ссылку aivpn://"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "aivpn")),
        )
        assertEquals(
            listOf("SSTP: импортируйте ссылку sstp://"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "sstp")),
        )
        for (protocol in listOf("dnstt", "vaydns", "slipstream", "masterdns", "stormdns", "cottendns", "soar", "slipnet")) {
            assertEquals(
                listOf("DNS-профиль: импортируйте профиль"),
                ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = protocol)),
            )
        }
        assertEquals(
            listOf("не задан сервер", "FreeTurn: добавьте ссылку на звонок VK"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "freeturn")),
        )
        val freeturnHost = Profile(id = profileCompatTestUuid, protocol = "freeturn", server = Server(host = "203.0.113.1"))
        assertEquals(listOf("FreeTurn: добавьте ссылку на звонок VK"), ProfileCompat.blockers(freeturnHost))
        assertEquals(emptyList<String>(), ProfileCompat.blockers(freeturnHost.copy(invite = "https://vk.com/call/join/abc")))
        assertEquals(emptyList<String>(), ProfileCompat.blockers(freeturnHost.copy(carrier = "direct")))
        assertEquals(emptyList<String>(), ProfileCompat.blockers(freeturnHost.copy(preferTeams = true)))

        for (protocol in listOf("qwdtt", "csqtt", "wdttplus")) {
            val missing = ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = protocol))
            assertTrue(missing.contains("не задан сервер"))
            assertTrue(missing.contains("не задан пароль"))
        }
        val qwdtt = Profile(
            id = profileCompatTestUuid, protocol = "qwdtt", server = Server(host = "203.0.113.1", password = "pw"),
        )
        assertEquals(
            listOf("войдите в аккаунт VK (qWDTT работает через звонки аккаунта)"),
            ProfileCompat.blockers(qwdtt),
        )
        assertEquals(emptyList<String>(), ProfileCompat.blockers(qwdtt.copy(vkAccessToken = "tok")))
        assertEquals(emptyList<String>(), ProfileCompat.blockers(qwdtt.copy(preferTeams = true)))

        val csqtt = qwdtt.copy(protocol = "csqtt")
        assertEquals(
            listOf("войдите в аккаунт VK, добавьте хэши или выберите VK Teams"),
            ProfileCompat.blockers(csqtt),
        )
        assertEquals(emptyList<String>(), ProfileCompat.blockers(csqtt.copy(invite = "https://vk.com/call/join/abcdef")))
        assertEquals(emptyList<String>(), ProfileCompat.blockers(csqtt.copy(vkAccessToken = "tok")))
        assertEquals(emptyList<String>(), ProfileCompat.blockers(csqtt.copy(preferTeams = true)))

        val wdttplus = csqtt.copy(protocol = "wdttplus")
        assertEquals(
            listOf("войдите в аккаунт VK, добавьте хэши или выберите VK Teams"),
            ProfileCompat.blockers(wdttplus),
        )
        assertEquals(emptyList<String>(), ProfileCompat.blockers(wdttplus.copy(invite = "https://vk.com/call/join/abcdef")))
    }

    @Test
    fun mrttProviderBlockers() {
        val base = Profile(id = profileCompatTestUuid, protocol = "mrtt", server = Server(host = "203.0.113.1", password = "pw"))
        assertEquals(
            listOf("не задан сервер", "не задан пароль", "VK: войдите в аккаунт"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "mrtt")),
        )
        assertEquals(listOf("VK: войдите в аккаунт"), ProfileCompat.blockers(base))
        assertEquals(emptyList<String>(), ProfileCompat.blockers(base.copy(vkAccessToken = "tok")))

        val max = base.copy(provider = "max")
        assertEquals(listOf("MAX: войдите в аккаунт"), ProfileCompat.blockers(max))
        assertEquals(emptyList<String>(), ProfileCompat.blockers(max.copy(maxToken = "tok")))
        assertEquals(
            emptyList<String>(),
            ProfileCompat.blockers(max.copy(carrierConfig = """{"binding":"bound"}""")),
        )
        assertEquals(
            emptyList<String>(),
            ProfileCompat.blockers(base.copy(carrierConfig = """{"server_access":"ok"}""")),
        )
    }

    @Test
    fun totsBlockersValidateConfig() {
        val blank = ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "tots"))
        assertEquals(
            listOf(
                "ToTS: импортируйте ссылку tots://",
                "ToTS: не задан сервер",
                "ToTS: неверные порты",
                "ToTS: пароль короче 8 символов",
                "ToTS: провайдер vk не настроен",
            ),
            blank,
        )

        val validConfig = """{"type":"tots","config":{"peer":"203.0.113.1","webrtc_port":443,"turn_port":3478,"password":"password1","device_id":"$profileCompatTestUuid","provider":"vk","provider_data":{"vk":{}}}}"""
        assertEquals(emptyList<String>(), ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "tots", carrierConfig = validConfig)))

        val badFields = """{"type":"tots","config":{"peer":"203.0.113.1","webrtc_port":443,"turn_port":3478,"password":"short","device_id":"bad","provider":"max","provider_data":{"vk":{}}}}"""
        assertEquals(
            listOf(
                "ToTS: пароль короче 8 символов",
                "ToTS: неверный ID устройства",
                "ToTS: провайдер max не настроен",
            ),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "tots", carrierConfig = badFields)),
        )

        val badPorts = """{"type":"tots","config":{"peer":"203.0.113.1","webrtc_port":0,"turn_port":70000,"password":"password1","device_id":"$profileCompatTestUuid","provider":"vk","provider_data":{"vk":{}}}}"""
        assertEquals(
            listOf("ToTS: неверные порты"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "tots", carrierConfig = badPorts)),
        )

        val nullData = """{"type":"tots","config":{"peer":"203.0.113.1","webrtc_port":443,"turn_port":3478,"password":"password1","device_id":"$profileCompatTestUuid","provider":"vk","provider_data":null}}"""
        assertEquals(
            listOf("ToTS: данные провайдеров должны быть JSON-объектом"),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "tots", carrierConfig = nullData)),
        )
    }

    @Test
    fun joreyBlockersValidateConfig() {
        assertEquals(
            listOf(
                "Jorey: импортируйте ссылку jorey://",
                "Jorey: не заданы адреса WSS и HTTPS",
                "Jorey: не заданы TLS-имя или сид",
                "Jorey: неверный сертификат CA",
                "Jorey: PSK должен быть 64 hex-символа",
            ),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "jorey")),
        )

        val valid = """{"type":"jorey","config":{"wss":"203.0.113.1:4141","https":"203.0.113.1:4142","tlsName":"example.com","seed":"seed-value","caPem":"${profileCompatTestCa.replace("\n", "\\n")}","psk":"$profileCompatTestPsk"}}"""
        assertEquals(emptyList<String>(), ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "jorey", carrierConfig = valid)))

        val partial = """{"type":"jorey","config":{"wss":"203.0.113.1:4141","https":"203.0.113.1:4142","tlsName":"","seed":"seed-value","caPem":"-----BEGIN CERTIFICATE-----","psk":"zz"}}"""
        assertEquals(
            listOf(
                "Jorey: не заданы TLS-имя или сид",
                "Jorey: PSK должен быть 64 hex-символа",
            ),
            ProfileCompat.blockers(Profile(id = profileCompatTestUuid, protocol = "jorey", carrierConfig = partial)),
        )
    }

    @Test
    fun nonNativeBlockersCheckServerAndProviders() {
        val base = profileCompatTestBase()
        assertTrue(ProfileCompat.blockers(base).isEmpty())
        assertEquals(listOf("не задан сервер"), ProfileCompat.blockers(base.copy(server = Server())))
        assertEquals(listOf("Telemost не реализован"), ProfileCompat.blockers(base.copy(carrier = "telemost")))
        assertEquals(listOf("S3: endpoint и bucket"), ProfileCompat.blockers(base.copy(carrier = "s3")))
        assertTrue(
            ProfileCompat.blockers(base.copy(carrier = "s3", s3 = S3(endpoint = "https://s3", bucket = "b"))).isEmpty(),
        )
        assertEquals(listOf("room: URL"), ProfileCompat.blockers(base.copy(carrier = "room-test")))
        assertTrue(ProfileCompat.blockers(base.copy(carrier = "room-test", room = Room(url = "https://room"))).isEmpty())
        assertEquals(listOf("OK: ссылка"), ProfileCompat.blockers(base.copy(provider = "ok")))
        assertTrue(ProfileCompat.blockers(base.copy(provider = "ok", invite = "https://ok")).isEmpty())
        assertEquals(listOf("MAX: токен и группа"), ProfileCompat.blockers(base.copy(provider = "max")))
        assertTrue(ProfileCompat.blockers(base.copy(provider = "max", maxToken = "tok", invite = "grp")).isEmpty())
        assertEquals(listOf("Jitsi: host/room"), ProfileCompat.blockers(base.copy(provider = "jitsi")))
        assertTrue(ProfileCompat.blockers(base.copy(provider = "jitsi", jitsiRoom = "room")).isEmpty())
        assertEquals(listOf("manual: TURN URL"), ProfileCompat.blockers(base.copy(turnUrls = emptyList())))
        assertEquals(
            listOf("VK: войдите в аккаунт"),
            ProfileCompat.blockers(base.copy(provider = "vk", authMode = "account")),
        )
        assertTrue(
            ProfileCompat.blockers(base.copy(provider = "vk", authMode = "account", vkAccessToken = "tok")).isEmpty(),
        )
        assertTrue(ProfileCompat.blockers(base.copy(provider = "vk", authMode = "guest")).isEmpty())
        assertTrue(ProfileCompat.blockers(base.copy(carrier = "tor", server = Server())).isEmpty())
    }
}
