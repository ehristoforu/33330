package dev.framecraft.app

import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployKinds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeployKindsTest {
    private fun host(kind: String, password: String = "ValidPassword1234567890"): ManagedHost =
        DeployKinds.defaults(kind, password).copy(
            host = "203.0.113.10",
            sshUser = "root",
            sshPassword = "ssh-secret",
        )

    @Test
    fun defaultsFillProtocolFields() {
        val q = DeployKinds.defaults(DeployKinds.QWDTT)
        assertEquals(DeployKinds.QWDTT, q.kind)
        assertEquals("qWDTT", q.name)
        assertEquals(56000, q.dtlsPort)
        assertEquals(56003, q.rawPort)
        assertEquals(56002, q.adminPort)
        assertEquals(56002, DeployKinds.port(q, "directPort"))
        assertEquals(56001, DeployKinds.port(q, "wgPort"))
        assertEquals(64, q.adminToken.length)
        assertEquals("1", DeployKinds.extraString(q, "adminId"))
        assertEquals("1.1.1.1", DeployKinds.extraString(q, "dns1"))
        assertEquals("1.0.0.1", DeployKinds.extraString(q, "dns2"))

        val c = DeployKinds.defaults(DeployKinds.CSQTT)
        assertEquals(46000, c.dtlsPort)
        assertEquals(46002, DeployKinds.port(c, "webPort"))
        assertTrue(c.password.matches(Regex("[A-Za-z0-9]{16}")))
        assertEquals("admin", DeployKinds.extraString(c, "webUser"))
        assertTrue(DeployKinds.extraString(c, "webSecret").matches(Regex("[A-Za-z0-9]{16}")))
        assertTrue(DeployKinds.extraString(c, "secretPath").matches(Regex("[0-9a-f]{32}")))
        assertFalse(DeployKinds.extraBool(c, "docker", true))
        assertFalse(DeployKinds.info(DeployKinds.CSQTT).title.isBlank())
        assertEquals("CSQTT", DeployKinds.title(DeployKinds.CSQTT))

        val wdtt = DeployKinds.defaults(DeployKinds.WDTT_PLUS)
        assertEquals(56001, DeployKinds.port(wdtt, "wgPort"))
        assertEquals(9000, DeployKinds.port(wdtt, "localPort"))
        assertEquals("1.1.1.1", DeployKinds.extraString(wdtt, "dns"))

        val mrtt = DeployKinds.defaults(DeployKinds.MRTT)
        assertEquals(46000, mrtt.dtlsPort)
        assertEquals(46003, DeployKinds.port(mrtt, "mrttRawPort"))
        assertTrue(DeployKinds.extraBool(mrtt, "docker", true).not())
        assertTrue(mrtt.adminToken.length >= 32)

        val ft = DeployKinds.defaults(DeployKinds.FREETURN)
        assertEquals(51820, DeployKinds.port(ft, "wgPort"))
        assertEquals("docker", DeployKinds.extraString(ft, "ftMethod"))
        assertEquals("new", DeployKinds.extraString(ft, "ftBackend"))

        val of = DeployKinds.defaults(DeployKinds.OPENFLUX)
        assertEquals(443, DeployKinds.port(of, "httpsPort"))
        assertEquals("ip", DeployKinds.extraString(of, "tlsMode"))
        assertTrue(DeployKinds.extraBool(of, "webPanel", false))
        assertEquals(DeployKinds.OPENFLUX, DeployKinds.extraString(of, "uninstallType"))

        val ok = DeployKinds.defaults(DeployKinds.OPENFLUX_KEY)
        assertEquals(DeployKinds.OPENFLUX_KEY, ok.kind)
        assertEquals(DeployKinds.OPENFLUX_KEY, DeployKinds.extraString(ok, "uninstallType"))

        val ol = DeployKinds.defaults(DeployKinds.OLCRTC)
        assertEquals("jitsi", DeployKinds.extraString(ol, "olService"))
        assertEquals("", DeployKinds.extraString(ol, "olRoom"))
    }

    @Test
    fun randomValuesAndExtraAccessors() {
        assertTrue(DeployKinds.randomSecretPath().matches(Regex("[0-9a-f]{32}")))
        assertTrue(DeployKinds.randomToken().matches(Regex("[0-9a-f]{64}")))
        assertTrue(DeployKinds.randomPassword(DeployKinds.CSQTT).matches(Regex("[A-Za-z0-9]{16}")))
        assertTrue(DeployKinds.randomPassword(DeployKinds.QWDTT).matches(Regex("[A-Za-z0-9]{24}")))
        assertTrue(DeployKinds.randomPassword(DeployKinds.MRTT).matches(Regex("[A-Za-z0-9]{24}")))

        val empty = ManagedHost(extra = "not-json")
        assertEquals(0, DeployKinds.extra(empty).length())
        assertEquals("fallback", DeployKinds.extraString(empty, "missing", "fallback"))
        assertEquals(42, DeployKinds.extraInt(empty, "missing", 42))
        assertTrue(DeployKinds.extraBool(empty, "missing", true))
        assertEquals("x", DeployKinds.extraString(ManagedHost(extra = """{"k":"x"}"""), "k"))
        assertEquals(7, DeployKinds.extraInt(ManagedHost(extra = """{"n":7}"""), "n", 0))
        assertFalse(DeployKinds.extraBool(ManagedHost(extra = """{"b":false}"""), "b", true))

        val with = DeployKinds.withExtra(empty, "a" to 1, "b" to null, "c" to "v")
        assertEquals(1, DeployKinds.extraInt(with, "a", 0))
        assertFalse(DeployKinds.extra(with).has("b"))
        assertEquals("v", DeployKinds.extraString(with, "c"))
    }

    @Test
    fun portsAndDeployPortsByKind() {
        assertEquals(
            listOf(46000, 46002, 22),
            DeployKinds.deployPorts(host(DeployKinds.CSQTT)),
        )
        assertEquals(
            listOf(56000, 56001, 9000),
            DeployKinds.deployPorts(host(DeployKinds.WDTT_PLUS)),
        )
        assertEquals(
            listOf(46000, 56002, 22, 46003),
            DeployKinds.deployPorts(host(DeployKinds.MRTT)),
        )
        assertEquals(
            listOf(56000, 51820),
            DeployKinds.deployPorts(host(DeployKinds.FREETURN)),
        )
        assertEquals(
            listOf(22),
            DeployKinds.deployPorts(host(DeployKinds.OLCRTC)),
        )
        assertEquals(
            listOf(56000, 56003, 56002),
            DeployKinds.deployPorts(host(DeployKinds.OPENFLUX)),
        )
        assertTrue(DeployKinds.deployPorts(host(DeployKinds.QWDTT)).contains(56001))

        val base = host(DeployKinds.MRTT, "password")
        val updated = DeployKinds.withPort(DeployKinds.withPort(base, "dtlsPort", 47000), "mrttRawPort", 47003)
        assertEquals(47000, updated.dtlsPort)
        assertEquals(47000, DeployKinds.port(updated, "peerPort"))
        assertEquals(47003, DeployKinds.port(updated, "mrttRawPort"))
        assertEquals(22, DeployKinds.port(updated, "sshPort"))
        assertEquals(2222, DeployKinds.withPort(updated, "sshPort", 2222).sshPort)
    }

    @Test
    fun validatesAllProtocols() {
        val q = host(DeployKinds.QWDTT)
        assertNull(DeployKinds.validate(q, true))
        assertNull(DeployKinds.validate(q, false))
        assertNotNull(DeployKinds.validate(q.copy(host = "bad host"), true))
        assertNotNull(DeployKinds.validate(q.copy(host = ""), true))
        assertNotNull(DeployKinds.validate(q.copy(sshUser = ""), true))
        assertNotNull(DeployKinds.validate(q.copy(sshPassword = "", sshKey = ""), true))
        assertNull(DeployKinds.validate(q.copy(sshPassword = "", sshKey = "key"), true))
        assertNotNull(DeployKinds.validate(q.copy(password = "bad|pass"), true))
        assertNotNull(DeployKinds.validate(DeployKinds.withExtra(q, "dns1" to "999.1.1.1"), true))
        assertNotNull(DeployKinds.validate(q.copy(dtlsPort = 70000), true))

        val c = host(DeployKinds.CSQTT, "Abcdefgh12345678")
        assertNull(DeployKinds.validate(c, true))
        assertNotNull(DeployKinds.validate(c.copy(password = "short"), true))
        assertNotNull(DeployKinds.validate(DeployKinds.withExtra(c, "webUser" to "bad user"), true))
        assertNotNull(DeployKinds.validate(DeployKinds.withExtra(c, "webSecret" to "bad!"), true))
        assertNotNull(DeployKinds.validate(DeployKinds.withExtra(c, "secretPath" to "short"), true))
        assertNotNull(DeployKinds.validate(c.copy(dtlsPort = 46002), true))
        assertNotNull(DeployKinds.validate(c.copy(dtlsPort = 80), true))

        val w = host(DeployKinds.WDTT_PLUS)
        assertNull(DeployKinds.validate(w, true))
        assertNotNull(DeployKinds.validate(w.copy(password = "short"), true))

        val m = host(DeployKinds.MRTT)
        assertNull(DeployKinds.validate(m, true))
        assertNotNull(DeployKinds.validate(m.copy(password = "bad pass"), true))
        assertNotNull(DeployKinds.validate(m.copy(password = "bad|pass"), true))
        assertNotNull(DeployKinds.validate(m.copy(adminToken = "short"), true))
        assertNotNull(DeployKinds.validate(m.copy(adminPort = 46000), true))

        val f = host(DeployKinds.FREETURN)
        assertNull(DeployKinds.validate(f, true))
        assertNotNull(DeployKinds.validate(DeployKinds.withExtra(f, "ftBackend" to "external", "ftConnect" to "bad"), true))
        assertNull(DeployKinds.validate(DeployKinds.withExtra(f, "ftBackend" to "external", "ftConnect" to "vpn.example:51820"), true))
        assertNotNull(DeployKinds.validate(DeployKinds.withExtra(f, "wgPort" to f.dtlsPort), true))

        val of = host(DeployKinds.OPENFLUX)
        assertNull(DeployKinds.validate(of, true))
        assertNotNull(DeployKinds.validate(DeployKinds.withExtra(of, "tlsMode" to "domain"), true))
        assertNull(DeployKinds.validate(DeployKinds.withExtra(of, "tlsMode" to "domain", "domain" to "vpn.example", "leEmail" to "a@example.com"), true))
        assertNotNull(DeployKinds.validate(of.copy(adminToken = "short"), true))
        val ofk = host(DeployKinds.OPENFLUX_KEY)
        assertNotNull(DeployKinds.validate(ofk, true))
        assertNull(DeployKinds.validate(DeployKinds.withExtra(ofk, "docUrl" to "https://docs.example/doc"), true))

        val ol = host(DeployKinds.OLCRTC)
        assertNotNull(DeployKinds.validate(ol, true))
        assertNull(DeployKinds.validate(DeployKinds.withExtra(ol, "olRoom" to "https://meet.example/room"), true))
        val vt = DeployKinds.withExtra(ol, "olService" to "vkteams", "olRoom" to "")
        assertNull(DeployKinds.validate(vt, true))
        assertNull(DeployKinds.validate(DeployKinds.withExtra(vt, "olRoom" to "https://calls.myteam.mail.ru/join/abc"), true))
        assertNotNull(DeployKinds.validate(DeployKinds.withExtra(vt, "olRoom" to "https://evil.example/join/abc"), true))
    }

    @Test
    fun buildsLinksAndPanelUrl() {
        val c = host(DeployKinds.CSQTT, "Abcdefgh12345678")
        val csqtt = DeployKinds.csqttLink(c, name = "My CS", password = "Abcdefgh12345678")
        assertTrue(csqtt.startsWith("csqtt://connect?v=2&host=203.0.113.10&peer=46000&password=Abcdefgh12345678&name=My+CS"))

        val q = host(DeployKinds.QWDTT, "pass123456")
        val qwdtt = DeployKinds.qwdttLink(q, name = "My Q", password = "pass123456", rawPort = 56103, directPort = 56102, diagKey = "diag")
        assertTrue(qwdtt.startsWith("qwdtt://config?"))
        assertTrue(qwdtt.contains("peer=203.0.113.10%3A56000"))
        assertTrue(qwdtt.contains("raw=56103"))
        assertTrue(qwdtt.contains("direct=56102"))
        assertTrue(qwdtt.contains("pass=pass123456"))
        assertTrue(qwdtt.contains("dk=diag"))
        assertTrue(qwdtt.contains("name=My+Q"))

        val ipv6 = q.copy(host = "2001:db8::1")
        assertTrue(DeployKinds.qwdttLink(ipv6).contains("peer=%5B2001%3Adb8%3A%3A1%5D%3A56000"))
        assertEquals("[2001:db8::1]:56000", DeployKinds.peer("2001:db8::1", 56000))
        assertEquals("203.0.113.10:56000", DeployKinds.peer("203.0.113.10", 56000))

        val wdtt = DeployKinds.wdttLink(c.copy(kind = DeployKinds.WDTT_PLUS), "WD", "password", "hash")
        assertTrue(wdtt.startsWith("wdtt://connect?v=1&host=203.0.113.10"))
        assertTrue(wdtt.contains("wg=56001"))

        val path = DeployKinds.extraString(c, "secretPath")
        assertEquals("https://203.0.113.10:46002/$path", DeployKinds.csqttPanelUrl(c))
        assertEquals(
            "https://[2001:db8::1]:46002/${DeployKinds.extraString(DeployKinds.withExtra(c, "secretPath" to "/abc/"), "secretPath").trim('/')}",
            DeployKinds.csqttPanelUrl(DeployKinds.withExtra(c, "secretPath" to "/abc/").copy(host = "2001:db8::1")),
        )
        assertEquals("a+b", DeployKinds.encode("a b"))
        assertEquals("'a'\"'\"'b'", DeployKinds.quote("a'b"))
    }
}
