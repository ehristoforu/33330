package dev.framecraft.app

import dev.framecraft.app.ui.screens.formatReleaseNotes
import dev.framecraft.app.update.AppUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {
    @Test
    fun releaseNotesHideVerificationBlock() {
        val raw = """
            - Обновлено ядро
            <!-- framecraft:verify:start -->
            [![badge](https://example.invalid/badge.svg)](https://example.invalid/run)
            - SHA-256: `abc`
            <!-- framecraft:verify:end -->
        """.trimIndent()
        assertEquals("• Обновлено ядро", formatReleaseNotes(raw))
    }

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
    fun singleApkSelection() {
        val json = """
            {"tag_name":"v2.0.0","body":"note","prerelease":false,
             "assets":[
               {"name":"framecraft-2.0.0.apk","browser_download_url":"https://x/app.apk"},
               {"name":"SHA256SUMS","browser_download_url":"https://x/s"}
             ]}
        """.trimIndent()
        assertEquals("framecraft-2.0.0.apk", AppUpdate.parseRelease(json)?.apkName)
        assertEquals("https://x/app.apk", AppUpdate.parseRelease(json)?.apkUrl)
        val legacy = """
            {"tag_name":"v1.11.21","body":"note","prerelease":false,
             "assets":[
               {"name":"framecraft-1.11.21-armeabi-v7a.apk","browser_download_url":"https://x/v7.apk"},
               {"name":"framecraft-1.11.21-arm64-v8a.apk","browser_download_url":"https://x/arm64.apk"},
               {"name":"framecraft-1.11.21-x86_64.apk","browser_download_url":"https://x/x86.apk"},
               {"name":"SHA256SUMS","browser_download_url":"https://x/s"}
             ]}
        """.trimIndent()
        assertEquals("framecraft-1.11.21-arm64-v8a.apk", AppUpdate.parseRelease(legacy)?.apkName)
        assertEquals("https://x/arm64.apk", AppUpdate.parseRelease(legacy)?.apkUrl)
        val both = """
            {"tag_name":"v1.11.21","body":"note","prerelease":false,
             "assets":[
               {"name":"framecraft-1.11.21-arm64-v8a.apk","browser_download_url":"https://x/arm64.apk"},
               {"name":"framecraft-1.11.21.apk","browser_download_url":"https://x/universal.apk"}
             ]}
        """.trimIndent()
        assertEquals("framecraft-1.11.21.apk", AppUpdate.parseRelease(both)?.apkName)
    }

    @Test
    fun releasesListParsing() {
        val json = """
            [
              {"tag_name":"v1.9.11","body":"- fix","prerelease":false,"published_at":"2026-12-24T20:00:00Z",
               "assets":[{"name":"framecraft-1.9.11.apk","browser_download_url":"https://x/a.apk"},
                         {"name":"SHA256SUMS","browser_download_url":"https://x/s"}]},
              {"tag_name":"v1.9.10","body":"old","prerelease":true,"draft":false,
               "assets":[{"name":"framecraft-1.9.10.apk","browser_download_url":"https://x/b.apk"}]},
              {"tag_name":"v1.9.9","draft":true,
               "assets":[{"name":"framecraft-1.9.9.apk","browser_download_url":"https://x/c.apk"}]},
              {"tag_name":"v1.9.8","body":"no apk","assets":[]}
            ]
        """.trimIndent()
        val list = AppUpdate.parseReleases(json)
        assertEquals(listOf("1.9.11", "1.9.10"), list.map { it.version })
        assertEquals("2026-12-24T20:00:00Z", list[0].publishedAt)
        assertTrue(list[1].prerelease)
    }

    @Test
    fun checksumLookup() {
        val sums = "abc  framecraft.apk\ndef  other.apk\n"
        assertEquals("abc", AppUpdate.parseChecksums(sums))
        assertNull(AppUpdate.parseChecksums(sums, "missing.apk"))
    }
}
