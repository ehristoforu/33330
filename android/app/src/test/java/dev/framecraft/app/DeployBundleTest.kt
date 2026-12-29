package dev.framecraft.app

import dev.framecraft.app.data.ManagedHost
import dev.framecraft.app.deploy.DeployBundle
import dev.framecraft.app.deploy.DeployKinds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeployBundleTest {
    private fun defaults(kind: String, password: String = "ValidPassword1234567890"): ManagedHost =
        DeployKinds.defaults(kind, password).copy(id = kind, host = "203.0.113.10")

    @Test
    fun kindsConflictDetectsDuplicatesAndSharedInstallers() {
        assertNotNull(DeployBundle.kindsConflict(DeployKinds.QWDTT, listOf(DeployKinds.QWDTT)))
        assertNotNull(DeployBundle.kindsConflict(DeployKinds.QWDTT, listOf(DeployKinds.WDTT_PLUS)))
        assertNotNull(DeployBundle.kindsConflict(DeployKinds.WDTT_PLUS, listOf(DeployKinds.QWDTT)))
        assertNotNull(DeployBundle.kindsConflict(DeployKinds.OPENFLUX, listOf(DeployKinds.OPENFLUX_KEY)))
        assertNotNull(DeployBundle.kindsConflict(DeployKinds.OPENFLUX_KEY, listOf(DeployKinds.OPENFLUX)))
        assertNull(DeployBundle.kindsConflict(DeployKinds.CSQTT, listOf(DeployKinds.MRTT, DeployKinds.FREETURN)))
        assertNull(DeployBundle.kindsConflict(DeployKinds.OLCRTC, emptyList()))

        val existing = listOf(defaults(DeployKinds.QWDTT), defaults(DeployKinds.OPENFLUX))
        val available = DeployBundle.available(existing).map { it.id }
        assertTrue(DeployKinds.QWDTT !in available)
        assertTrue(DeployKinds.WDTT_PLUS !in available)
        assertTrue(DeployKinds.OPENFLUX !in available)
        assertTrue(DeployKinds.OPENFLUX_KEY !in available)
        assertTrue(DeployKinds.CSQTT in available)
        assertTrue(DeployKinds.OLCRTC in available)
        assertNotNull(DeployBundle.conflicts(DeployKinds.QWDTT, listOf(defaults(DeployKinds.QWDTT))))
    }

    @Test
    fun portsOfAndPortConflict() {
        assertEquals(
            listOf("DTLS" to 56000, "WG" to 56001, "Direct" to 56002, "RAW" to 56003, "Admin" to 56002),
            DeployBundle.portsOf(defaults(DeployKinds.QWDTT)),
        )
        assertEquals(
            listOf("Peer" to 46000, "Web" to 46002),
            DeployBundle.portsOf(defaults(DeployKinds.CSQTT, "Abcdefgh12345678")),
        )
        assertEquals(
            listOf("DTLS" to 56000, "WG" to 56001, "Local" to 9000),
            DeployBundle.portsOf(defaults(DeployKinds.WDTT_PLUS)),
        )
        assertEquals(
            listOf("Peer" to 46000, "Admin" to 56002, "RAW" to 46003),
            DeployBundle.portsOf(defaults(DeployKinds.MRTT)),
        )
        assertEquals(
            listOf("Relay" to 56000, "WG" to 51820),
            DeployBundle.portsOf(defaults(DeployKinds.FREETURN)),
        )
        assertEquals(listOf("HTTPS" to 443), DeployBundle.portsOf(defaults(DeployKinds.OPENFLUX)))
        assertEquals(listOf("HTTPS" to 443), DeployBundle.portsOf(defaults(DeployKinds.OPENFLUX_KEY)))
        assertTrue(DeployBundle.portsOf(defaults(DeployKinds.OLCRTC)).isEmpty())

        val q = defaults(DeployKinds.QWDTT).copy(groupId = "group-1")
        val w = defaults(DeployKinds.WDTT_PLUS).copy(id = "other", groupId = "group-1")
        val conflict = DeployBundle.portConflict(w, listOf(q))
        assertNotNull(conflict)
        assertTrue(conflict!!.contains("56000"))
        assertNull(DeployBundle.portConflict(w.copy(groupId = "group-2"), listOf(q)))
        assertNull(DeployBundle.portConflict(w.copy(id = q.id), listOf(q)))
        assertNull(DeployBundle.portConflict(w.copy(groupId = ""), listOf(q)))
    }

    @Test
    fun allocateShiftsAllProtocolPorts() {
        val sibling = defaults(DeployKinds.WDTT_PLUS).copy(id = "sibling", groupId = "g")
        val candidate = defaults(DeployKinds.QWDTT).copy(id = "candidate", groupId = "g")
        val allocated = DeployBundle.allocate(candidate, listOf(sibling))
        assertEquals(56010, allocated.dtlsPort)
        assertEquals(56011, DeployKinds.port(allocated, "wgPort"))
        assertEquals(56012, DeployKinds.port(allocated, "directPort"))
        assertEquals(56013, allocated.rawPort)
        assertEquals(56012, allocated.adminPort)
        assertNull(DeployBundle.portConflict(allocated, listOf(sibling)))

        val free = defaults(DeployKinds.CSQTT, "Abcdefgh12345678").copy(id = "free", groupId = "g")
        val unshifted = DeployBundle.allocate(free, listOf(sibling))
        assertEquals(free.dtlsPort, unshifted.dtlsPort)
        assertEquals(free.adminPort, unshifted.adminPort)
    }

    @Test
    fun createModuleCopiesGroupAndSshIdentity() {
        val template = ManagedHost(
            id = "template",
            name = "Base server",
            host = "203.0.113.5",
            groupId = "group-1",
            groupName = "My VPS",
            sshPort = 2222,
            sshUser = "ubuntu",
            sshPassword = "ssh-pass",
            hostPin = "SHA256:pin",
        )
        val module = DeployBundle.createModule(template, DeployKinds.CSQTT, emptyList())
        assertEquals(DeployKinds.CSQTT, module.kind)
        assertEquals("group-1", module.groupId)
        assertEquals("My VPS", module.groupName)
        assertEquals("My VPS · CSQTT", module.name)
        assertEquals("203.0.113.5", module.host)
        assertEquals(2222, module.sshPort)
        assertEquals("ubuntu", module.sshUser)
        assertEquals("ssh-pass", module.sshPassword)
        assertEquals("SHA256:pin", module.hostPin)
        assertTrue(module.password.matches(Regex("[A-Za-z0-9]{16}")))

        val unnamed = template.copy(groupId = "", groupName = "", name = "")
        val fallback = DeployBundle.createModule(unnamed, DeployKinds.MRTT, emptyList())
        assertEquals("203.0.113.5", fallback.groupName)
        assertEquals("MRTT", fallback.name)
    }
}
