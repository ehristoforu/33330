package dev.framecraft.app

import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.tunnel.BootReceiver
import dev.framecraft.app.tunnel.ProbePolicy
import dev.framecraft.app.tunnel.ProbeRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeParseTest {
    @Test
    fun parsesResultAndSpeedLines() {
        ProbeRunner.reset()
        assertTrue(ProbeRunner.onCoreLine("PROBE|result|inet=ok|ping=42|ip=1.2.3.4|country=DE"))
        var s = ProbeRunner.state.value
        assertTrue(s.internet == true)
        assertEquals(42L, s.pingMs)
        assertEquals("1.2.3.4", s.exitIp)
        assertEquals("DE", s.exitCountry)
        assertFalse(s.running)

        assertTrue(ProbeRunner.onCoreLine("PROBE|speed|down=42.5|up=8.1"))
        s = ProbeRunner.state.value
        assertEquals(42.5, s.downMbps ?: 0.0, 0.01)
        assertEquals(8.1, s.upMbps ?: 0.0, 0.01)
    }

    @Test
    fun parsesExitInfoFromJsonAndTrace() {
        assertEquals("203.0.113.7" to "DE", ProbePolicy.parseBody("""{"ip":"203.0.113.7","country":"de"}"""))
        assertEquals("198.51.100.4" to "NL", ProbePolicy.parseBody("""{"ip":"198.51.100.4","country_code":"nl","success":true}"""))
        assertEquals("" to "", ProbePolicy.parseBody("""{"ip":"1.2.3.4","success":false}"""))
        assertEquals("192.0.2.9" to "FI", ProbePolicy.parseBody("fl=1\nip=192.0.2.9\nloc=fi\n"))
        assertTrue(ProbePolicy.isIp("2001:db8::1"))
        assertFalse(ProbePolicy.isIp("not-an-ip"))
    }

    @Test
    fun unsupportedMarksError() {
        ProbeRunner.reset()
        ProbeRunner.onCoreLine("PROBE|error|unsupported")
        assertEquals("unsupported", ProbeRunner.state.value.error)
    }

    @Test
    fun bootDecisionHonoursSettings() {
        val off = AppConfig()
        assertFalse(BootReceiver.shouldConnect(off))

        val on = AppConfig(
            activeId = "p1",
            profiles = listOf(Profile(id = "p1", server = dev.framecraft.app.data.Server(host = "1.2.3.4"))),
            settings = dev.framecraft.app.data.AppSettings(autoConnect = true),
        )
        assertTrue(BootReceiver.shouldConnect(on))

        val tor = AppConfig(settings = dev.framecraft.app.data.AppSettings(autoConnect = true, netMode = "tor"))
        assertTrue(BootReceiver.shouldConnect(tor))
    }
}
