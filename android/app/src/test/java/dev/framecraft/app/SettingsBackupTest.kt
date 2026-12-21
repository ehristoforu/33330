package dev.framecraft.app

import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.SettingsBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    @Test
    fun exportImportRoundTripsSettingsAndProfiles() {
        val cfg = AppConfig(
            activeId = "p1",
            settings = AppSettings(theme = "dark", palette = "forest", netMode = "base", baseStrategy = "s1"),
            profiles = listOf(Profile(id = "p1", name = "Test")),
        )
        val raw = SettingsBackup.export(cfg, nowMs = 1234L)
        assertTrue(raw.contains(SettingsBackup.FORMAT))
        val result = SettingsBackup.import(AppConfig(), raw)
        val (restored, summary) = result.getOrThrow()
        assertEquals("dark", restored.settings.theme)
        assertEquals("forest", restored.settings.palette)
        assertEquals("s1", restored.settings.baseStrategy)
        assertEquals("p1", restored.activeId)
        assertEquals(1, restored.profiles.size)
        assertEquals(1, summary.profiles)
    }

    @Test
    fun rejectsUnknownFormatAndOversizedInput() {
        assertTrue(SettingsBackup.import(AppConfig(), "{\"format\":\"other\"}").isFailure)
        assertTrue(SettingsBackup.import(AppConfig(), "x".repeat(SettingsBackup.MAX_BYTES + 1)).isFailure)
        assertTrue(SettingsBackup.import(AppConfig(), "").isFailure)
    }
}
