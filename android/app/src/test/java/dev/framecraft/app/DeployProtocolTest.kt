package dev.framecraft.app

import dev.framecraft.app.data.LinkParser
import dev.framecraft.app.deploy.DeployKinds
import dev.framecraft.app.deploy.DeployProtocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class DeployProtocolTest {
    @Test
    fun progressParsesKnownPrefixes() {
        assertEquals(50 to "Install", DeployProtocol.progress(DeployKinds.QWDTT, "WDTT_PROGRESS|0.5|Install"))
        assertEquals(99 to "Done", DeployProtocol.progress(DeployKinds.WDTT_PLUS, "WDTT_PROGRESS|1|Done"))
        assertEquals(0 to "Start", DeployProtocol.progress(DeployKinds.CSQTT, "CSQTT_PROGRESS|0|Start"))
        assertEquals(25 to "a|b", DeployProtocol.progress(DeployKinds.MRTT, "MRTT_PROGRESS|0.25|a|b"))
        assertEquals(99, DeployProtocol.progress(DeployKinds.QWDTT, "WDTT_PROGRESS|0.999|")?.first)

        assertNull(DeployProtocol.progress(DeployKinds.OPENFLUX, "WDTT_PROGRESS|0.5|x"))
        assertNull(DeployProtocol.progress(DeployKinds.QWDTT, "CSQTT_PROGRESS|0.5|x"))
        assertNull(DeployProtocol.progress(DeployKinds.QWDTT, "WDTT_PROGRESS|0.5"))
        assertNull(DeployProtocol.progress(DeployKinds.QWDTT, "WDTT_PROGRESS|bad|x"))
        assertNull(DeployProtocol.progress(DeployKinds.QWDTT, "WDTT_PROGRESS|-0.1|x"))
        assertNull(DeployProtocol.progress(DeployKinds.QWDTT, "WDTT_PROGRESS|1.1|x"))
        assertNull(DeployProtocol.progress(DeployKinds.QWDTT, "WDTT_PROGRESS|NaN|x"))
    }

    @Test
    fun detectsSafeAndLegacyServerBinaries() {
        assertTrue(DeployProtocol.safeQwdttServer("#!/bin/sh\nwdtt0".toByteArray()))
        assertFalse(DeployProtocol.safeQwdttServer("#!/bin/sh\n/etc/wireguard".toByteArray()))
        assertFalse(DeployProtocol.safeQwdttServer("wg0".toByteArray()))
        assertTrue(DeployProtocol.safeQwdttServer("wg0 wdtt0".toByteArray()))

        assertEquals(true, DeployProtocol.qwdttForeign("QWDTT_FOREIGN=1\n"))
        assertEquals(false, DeployProtocol.qwdttForeign("QWDTT_FOREIGN=0\n"))
        assertNull(DeployProtocol.qwdttForeign("nothing"))
        assertEquals(true, DeployProtocol.qwdttForeign("log\nQWDTT_FOREIGN=1 \n"))

        assertTrue(DeployProtocol.unsafeLegacyWdttPlusServer("/etc/wireguard".toByteArray()))
        assertTrue(DeployProtocol.unsafeLegacyWdttPlusServer("wg0".toByteArray()))
        assertFalse(DeployProtocol.unsafeLegacyWdttPlusServer("/etc/wdtt wdtt0".toByteArray()))
        assertFalse(DeployProtocol.unsafeLegacyWdttPlusServer("/etc/wireguard /etc/wdtt wdtt0".toByteArray()))
    }

    @Test
    fun failureMessagesMapExitCodesAndMarkers() {
        assertTrue(DeployProtocol.qwdttFailure(5, "WDTT_BACKUP_FAILED=1").contains("сохранить"))
        assertTrue(DeployProtocol.qwdttFailure(5, "WDTT_RESTORED=1").contains("восстановлен"))
        assertTrue(DeployProtocol.qwdttFailure(5, "WDTT_RESTORED=0").contains("не запустился"))
        assertTrue(DeployProtocol.qwdttFailure(5, "plain").contains("кодом 5"))

        assertTrue(DeployProtocol.csqttFailure(31, "").contains("откат не удался"))
        assertTrue(DeployProtocol.csqttFailure(0, "CSQTT_DEPLOY_ROLLBACK_FAILED").contains("откат не удался"))
        assertTrue(DeployProtocol.csqttFailure(30, "").contains("прежняя установка восстановлена"))
        assertTrue(DeployProtocol.csqttFailure(0, "CSQTT_DEPLOY_ROLLED_BACK").contains("прежняя установка восстановлена"))
        assertTrue(DeployProtocol.csqttFailure(20, "").contains("предзапусковую"))
        assertTrue(DeployProtocol.csqttFailure(2, "").contains("отклонил параметры"))
        assertTrue(DeployProtocol.csqttFailure(7, "").contains("кодом 7"))
        val withDetail = DeployProtocol.csqttFailure(7, "line\nCSQTT_DEPLOY_ERROR|step|Причина")
        assertTrue(withDetail.endsWith(": Причина"))

        val mrtt = DeployProtocol.mrttFailure("MRTT_DEPLOY_ERROR|bad thing\nMRTT_DEPLOY_CLEANUP_FAILED")
        assertTrue(mrtt.contains("bad thing"))
        assertTrue(mrtt.contains("не удалось убрать"))
        assertTrue(DeployProtocol.mrttFailure("[✗] broken").contains("broken"))
        assertTrue(DeployProtocol.mrttFailure("").contains("не подтвердил"))
    }

    @Test
    fun successDetectionChecksCompletionMarkers() {
        assertTrue(DeployProtocol.successful(DeployKinds.QWDTT, 0, "WDTT_DEPLOY_OK\nWDTT_ADMIN_PIN|sha256/abc="))
        assertFalse(DeployProtocol.successful(DeployKinds.QWDTT, 0, "WDTT_DEPLOY_OK"))
        assertFalse(DeployProtocol.successful(DeployKinds.QWDTT, 1, "WDTT_DEPLOY_OK\nWDTT_ADMIN_PIN|sha256/abc="))
        assertTrue(DeployProtocol.successful(DeployKinds.CSQTT, 0, "log\nCSQTT_DEPLOY_OK\n"))
        assertFalse(DeployProtocol.successful(DeployKinds.CSQTT, 0, "CSQTT_DEPLOY_OK extra"))
        assertTrue(DeployProtocol.successful(DeployKinds.MRTT, 0, "MRTT_DEPLOY_OK"))
        assertTrue(DeployProtocol.successful(DeployKinds.WDTT_PLUS, 0, "WDTT_INSTALL_RESULT=success\n"))
        assertFalse(DeployProtocol.successful(DeployKinds.WDTT_PLUS, 0, "WDTT_INSTALL_RESULT=failed"))
        assertFalse(DeployProtocol.successful(DeployKinds.OPENFLUX, 0, "anything"))
        assertFalse(DeployProtocol.successful(DeployKinds.CSQTT, 1, "CSQTT_DEPLOY_OK"))
    }

    @Test
    fun preparesPasswordsDatabase() {
        val fresh = DeployProtocol.preparePasswordsDb(null, "main-pass", "1.1.1.1", "56000:56001")
        assertEquals("main-pass", fresh.getString("main_password"))
        assertEquals("1.1.1.1", fresh.getString("dns"))
        assertEquals("56000:56001", fresh.getString("default_ports"))
        assertEquals(50, fresh.getInt("max_passwords"))
        assertEquals(0, fresh.getJSONObject("passwords").length())
        assertEquals("", fresh.getString("admin_id"))

        val existing = JSONObject()
            .put("main_password", "old")
            .put("max_passwords", 100)
            .put("extra", "keep")
            .put("dns", "old-dns")
        val updated = DeployProtocol.preparePasswordsDb(existing, "", "8.8.8.8", "ports")
        assertEquals("old", updated.getString("main_password"))
        assertEquals("8.8.8.8", updated.getString("dns"))
        assertEquals("ports", updated.getString("default_ports"))
        assertEquals(100, updated.getInt("max_passwords"))
        assertEquals("keep", updated.getString("extra"))

        val zero = DeployProtocol.preparePasswordsDb(JSONObject().put("max_passwords", 0), "p", "", "p")
        assertEquals(50, zero.getInt("max_passwords"))
    }

    @Test
    fun buildsMrttLinkAndOpenFluxKeyLink() {
        val host = DeployKinds.defaults(DeployKinds.MRTT, "owner-password").copy(host = "203.0.113.10", dtlsPort = 46000)
        val link = DeployProtocol.mrttLink(host, password = "secret", name = "My MRTT")
        assertTrue(link.startsWith("mrtt://"))
        val parsed = LinkParser.parse(link)
        assertEquals("mrtt", parsed.protocol)
        assertEquals("203.0.113.10", parsed.server.host)
        assertEquals(46000, parsed.server.port)
        assertEquals("secret", parsed.server.password)
        assertEquals("My MRTT", parsed.name)

        val keyLink = DeployProtocol.openFluxKeyLink(
            "My Key", "of_key_1", "https://docs.example/doc", "https://panel.example/admin/",
        )
        assertTrue(keyLink.startsWith("openflux://import?data="))
        val raw = Base64.getUrlDecoder().decode(keyLink.substringAfter("data="))
        val obj = JSONObject(String(raw, Charsets.UTF_8))
        assertEquals("openfluxkey", obj.getString("type"))
        assertEquals("My Key", obj.getString("name"))
        assertEquals("yandex", obj.getString("transport"))
        assertEquals("https://docs.example/doc", obj.getString("doc_url"))
        assertEquals("of_key_1", obj.getString("key_token"))
        assertEquals("https://panel.example", obj.getString("control_url"))

        val unnamed = DeployProtocol.openFluxKeyLink("", "tok", "doc", "https://panel.example/")
        val obj2 = JSONObject(String(Base64.getUrlDecoder().decode(unnamed.substringAfter("data=")), Charsets.UTF_8))
        assertEquals("OpenFlux Key", obj2.getString("name"))
        assertEquals("https://panel.example", obj2.getString("control_url"))
    }

    @Test
    fun shellCommandsAndStdinPayload() {
        val framed = DeployProtocol.framedStdinCommand("echo hi")
        assertTrue(framed.startsWith("IFS= read -r wdtt_frame_first"))
        assertTrue(framed.contains("WDTT_ADMIN_STDIN_V1"))
        assertTrue(framed.contains("exec bash -c 'echo hi'"))

        val root = DeployProtocol.rootStdinCommand("id", "sudo-pass")
        assertTrue(root.contains("id -u"))
        assertTrue(root.contains("sudo -S"))
        assertTrue(root.contains("WDTT_ADMIN_STDIN_V1"))

        val payload = String(DeployProtocol.stdinPayload("sudo-pass", "echo ok"), Charsets.UTF_8)
        assertEquals("sudo-pass\n__WDTT_ADMIN_STDIN_V1__\n__WDTT_ADMIN_STDIN_END_V1__\necho ok", payload)
        assertNotNull(DeployProtocol.quote("x"))
    }
}
