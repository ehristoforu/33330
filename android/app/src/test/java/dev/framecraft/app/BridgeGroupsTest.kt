package dev.framecraft.app

import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AutoBridgeCache
import dev.framecraft.app.data.BridgeSet
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.buildBridgeGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeGroupsTest {
    private fun bridge(group: String, line: String) = Profile(
        name = "$group · $line",
        carrier = "tor",
        torBridges = line,
        torBridgeGroup = group,
    )

    @Test
    fun autoGroupComesFirst() {
        val cfg = AppConfig(
            autoBridges = AutoBridgeCache(bridges = listOf("webtunnel a:443 x=y")),
            profiles = listOf(bridge("Свои", "obfs4 1.2.3.4:443 cert=x")),
        )
        val groups = buildBridgeGroups(cfg)
        assertTrue(groups.first().isAuto)
        assertEquals("Авто", groups.first().name)
        assertEquals(1, groups.first().count)
        assertEquals("Свои", groups[1].name)
        assertEquals(1, groups[1].profiles.size)
    }

    @Test
    fun vpnProfilesAreNotBridgeGroups() {
        val cfg = AppConfig(profiles = listOf(Profile(name = "vps", carrier = "turn")))
        assertTrue(buildBridgeGroups(cfg).isEmpty())
    }

    @Test
    fun legacySetWithoutProfilesIsShownOnce() {
        val cfg = AppConfig(
            profiles = listOf(bridge("Набор", "obfs4 1.2.3.4:443 cert=x")),
            bridgeSets = listOf(
                BridgeSet(name = "Набор", bridges = listOf("obfs4 1.2.3.4:443 cert=x")),
                BridgeSet(name = "Старый", bridges = listOf("webtunnel b:443 x=y")),
            ),
        )
        val groups = buildBridgeGroups(cfg)
        assertEquals(2, groups.size)
        assertEquals("Набор", groups[0].name)
        assertFalse(groups[0].profiles.isEmpty())
        assertEquals("Старый", groups[1].name)
        assertTrue(groups[1].profiles.isEmpty())
    }
}
