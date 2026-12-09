package dev.framecraft.app

import dev.framecraft.app.update.AppUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {
    @Test
    fun versionOrder() {
        assertTrue(AppUpdate.isNewerVersion("0.2.0", "0.1.97"))
        assertFalse(AppUpdate.isNewerVersion("0.1.97", "0.2.0"))
        assertFalse(AppUpdate.isNewerVersion("0.2.0", "0.2.0"))
        assertTrue(AppUpdate.isNewerVersion("v0.3.1", "0.2.9"))
        assertFalse(AppUpdate.isNewerVersion("garbage", "0.2.0"))
        assertNull(AppUpdate.parseVersion("1.2"))
    }

    @Test
    fun releaseParsing() {
        val json = """
            {"tag_name":"v0.2.0","body":"note","prerelease":false,
             "assets":[{"name":"framecraft.apk","browser_download_url":"https://x/a.apk"},
                       {"name":"SHA256SUMS","browser_download_url":"https://x/s"}]}
        """.trimIndent()
        val info = AppUpdate.parseRelease(json)
        assertEquals("0.2.0", info?.version)
        assertEquals("https://x/a.apk", info?.apkUrl)
        assertEquals("https://x/s", info?.shaUrl)
    }

    @Test
    fun checksumLookup() {
        val sums = "abc  framecraft.apk\ndef  other.apk\n"
        assertEquals("abc", AppUpdate.parseChecksums(sums))
        assertNull(AppUpdate.parseChecksums(sums, "missing.apk"))
    }
}
