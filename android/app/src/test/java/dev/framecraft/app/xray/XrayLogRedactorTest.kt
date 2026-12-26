package dev.framecraft.app.xray

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XrayLogRedactorTest {
    @Test
    fun redactsLinksUuidsKeysAndPasswords() {
        val line = "dial vless://9e3b70c9-7966-56dc-bbd7-4533732668ca@1.2.3.4:443?pbk=secretkey password=hunter2 token:abc"
        val redacted = XrayLogRedactor.redact(line)
        assertFalse(redacted.contains("9e3b70c9"))
        assertFalse(redacted.contains("secretkey"))
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("abc"))
        assertTrue(redacted.contains("vless=***"))
        assertTrue(redacted.contains("password=***"))
    }

    @Test
    fun rejectsConfigDumpsAndInternalMarkers() {
        assertNull(XrayLogRedactor.safeEngineLine("XRAY_BALANCER|alive=3|total=10"))
        assertNull(XrayLogRedactor.safeEngineLine("XRAY_CORE|sing-box=1.12|xray=25.1"))
        assertNull(XrayLogRedactor.safeEngineLine("XRAY|info|hello"))
        assertNull(XrayLogRedactor.safeEngineLine("""{"outbounds":[{"type":"socks"}]}"""))
        assertNull(XrayLogRedactor.safeEngineLine("   "))
        assertEquals("[xray] TUN готов", XrayLogRedactor.safeEngineLine("[xray] TUN готов"))
    }
}
