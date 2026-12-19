package dev.framecraft.app

import dev.framecraft.app.tor.TorBootstrapText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TorBootstrapTextTest {
    @Test
    fun parsesRawTorNoticeIntoReadableFields() {
        val raw = "NOTICE BOOTSTRAP PROGRESS=25 TAG=requesting_status " +
            "SUMMARY=\"Asking for networkstatus consensus\""
        val phase = TorBootstrapText.parse(raw)!!
        assertEquals(25, phase.progress)
        assertEquals("requesting_status", phase.tag)
        assertEquals("Asking for networkstatus consensus", phase.summary)
        assertEquals(
            "25% · requesting_status · Asking for networkstatus consensus",
            TorBootstrapText.describe(raw),
        )
    }

    @Test
    fun parseHandlesMissingFieldsAndBlankInput() {
        assertNull(TorBootstrapText.parse(""))
        val phase = TorBootstrapText.parse("NOTICE BOOTSTRAP PROGRESS=75 TAG=enough_dirinfo")!!
        assertEquals(75, phase.progress)
        assertEquals("enough_dirinfo", phase.tag)
        assertEquals("", phase.summary)
    }

    @Test
    fun keyChangesWithProgressOrTag() {
        val a = "NOTICE BOOTSTRAP PROGRESS=25 TAG=requesting_status SUMMARY=\"Waiting\""
        val b = "NOTICE BOOTSTRAP PROGRESS=50 TAG=loading_descriptors SUMMARY=\"Waiting\""
        assertNotEquals(TorBootstrapText.key(a), TorBootstrapText.key(b))
        assertEquals(TorBootstrapText.key(a), TorBootstrapText.key(a))
    }

    @Test
    fun describeFallsBackForUnknownTextAndHonoursLimit() {
        assertEquals("some raw phase", TorBootstrapText.describe("  some   raw phase "))
        assertEquals("12345", TorBootstrapText.describe("1234567890", maxLen = 5))
    }
}
