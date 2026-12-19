package dev.framecraft.app

import dev.framecraft.app.base.BaseStrategies
import dev.framecraft.app.base.BaseStrategyBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseStrategyBuilderTest {
    @Test
    fun validatesSupportedArgs() {
        assertTrue(BaseStrategyBuilder.validate("-s1+s -d3+s --rcvbuf 16384:262144 --mss 1200").ok)
        assertTrue(BaseStrategyBuilder.validate("-Kt -V443 -f-1 -t8 -Q hostfake --autottl 3:3-12").ok)
    }

    @Test
    fun rejectsUnknownFlags() {
        val result = BaseStrategyBuilder.validate("-s1+s --bogus")
        assertFalse(result.ok)
        assertTrue(result.errors.any { it.contains("Неизвестный") })
    }

    @Test
    fun validatesNumericOptionRanges() {
        assertFalse(BaseStrategyBuilder.validate("--mss 10").ok)
        assertFalse(BaseStrategyBuilder.validate("--mss abc").ok)
        assertFalse(BaseStrategyBuilder.validate("--rcvbuf 10:20").ok)
        assertFalse(BaseStrategyBuilder.validate("--rcvbuf 16384:nope").ok)
        assertFalse(BaseStrategyBuilder.validate("--tls-pad 0").ok)
        assertFalse(BaseStrategyBuilder.validate("--autottl bad").ok)
        assertTrue(BaseStrategyBuilder.validate("--tls-pad 1400 --autottl 3:3-12").ok)
    }

    @Test
    fun rejectsEmptyArgs() {
        assertFalse(BaseStrategyBuilder.validate("   ").ok)
    }

    @Test
    fun allBuilderChipsValidate() {
        BaseStrategyBuilder.groups.forEach { group ->
            assertTrue(group.title.isNotBlank())
            group.chips.forEach { chip ->
                assertTrue("${group.title}/${chip.label}", BaseStrategyBuilder.validate(chip.value).ok)
            }
        }
        assertEquals(5, BaseStrategyBuilder.groups.size)
    }

    @Test
    fun allTemplatesValidate() {
        assertEquals(10, BaseStrategyBuilder.templates.size)
        BaseStrategyBuilder.templates.forEach { template ->
            assertTrue(template.id, BaseStrategyBuilder.validate(template.args).ok)
        }
    }

    @Test
    fun appendChipReplacesSameOption() {
        val once = BaseStrategyBuilder.appendChip("-s1+h -d3+s", "-s1+s")
        val tokens = BaseStrategies.splitArgs(once)
        assertTrue(tokens.contains("-s1+s"))
        assertFalse(tokens.contains("-s1+h"))
        assertEquals(1, tokens.count { it.startsWith("-s") })
        val second = BaseStrategyBuilder.appendChip(once, "--mss 1200")
        val third = BaseStrategyBuilder.appendChip(second, "--mss 1360")
        assertEquals(1, BaseStrategies.splitArgs(third).count { it == "--mss" })
        assertTrue(BaseStrategies.splitArgs(third).contains("1360"))
    }

    @Test
    fun appendChipReplacesInlineValue() {
        val merged = BaseStrategyBuilder.appendChip("--mss=1200 -d3+s", "--mss 1360")
        val tokens = BaseStrategies.splitArgs(merged)
        assertFalse(tokens.any { it.startsWith("--mss=") })
        assertEquals(1, tokens.count { it == "--mss" })
    }

    @Test
    fun templateTomlAvoidsDuplicateIds() {
        val first = BaseStrategyBuilder.templateToml(BaseStrategyBuilder.templates.first())
        val second = BaseStrategyBuilder.templateToml(
            BaseStrategyBuilder.templates.first(),
            existingIds = setOf(BaseStrategyBuilder.templates.first().id),
        )
        assertTrue(first.contains("id = \"split-disorder\""))
        assertTrue(second.contains("id = \"split-disorder-2\""))
        val parsed = BaseStrategies.parseToml(first)
        assertEquals(1, parsed.size)
        assertEquals(BaseStrategyBuilder.templates.first().args, parsed.first().command)
    }

    @Test
    fun supportedTokensDropsUnknownAndKeepsValues() {
        val filtered = BaseStrategyBuilder.supportedTokens(
            listOf("desync", "-s1+h", "-Q", "hostfake", "--bogus", "1", "--mss=1200", "-l", "/tmp/fake.bin", "-Y"),
        )
        assertEquals(
            listOf("-s1+h", "-Q", "hostfake", "--mss=1200", "-l", "/tmp/fake.bin", "-Y"),
            filtered,
        )
    }

    @Test
    fun tomlForRejectsInvalidArgs() {
        assertNull(BaseStrategyBuilder.tomlFor("custom", "Custom", "--bogus 1"))
        val valid = BaseStrategyBuilder.tomlFor("custom", "Custom", "-s1+s --mss 1200")
        assertNotNull(valid)
        assertTrue(valid!!.contains("id = \"custom\""))
    }
}
