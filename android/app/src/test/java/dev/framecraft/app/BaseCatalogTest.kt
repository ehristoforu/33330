package dev.framecraft.app

import dev.framecraft.app.base.BaseCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseCatalogTest {
    @Test
    fun parsesLineListWithDedupAndComments() {
        val text = """
            # comment
            -s1+s --mss 1200

            -d3+s
            -s1+s --mss 1200
        """.trimIndent()
        val list = BaseCatalog.parseList(text)
        assertEquals(2, list.size)
        assertEquals("bbd-1", list[0].id)
        assertEquals("bbd-2", list[1].id)
        assertEquals(listOf("-s1+s", "--mss", "1200"), list[0].args)
        assertEquals("Стратегия #1", list[0].name)
        assertTrue(list[0].tags.contains("catalog"))
    }

    @Test
    fun parsesTomlCatalog() {
        val text = """
            [[strategy]]
            id = "cat-1"
            name = "Cat"
            tags = ["tls"]
            protocol = "tls"
            weight = 12
            args = ["-s1+s", "-d3+s"]
        """.trimIndent()
        val list = BaseCatalog.parseList(text)
        assertEquals(1, list.size)
        assertEquals("cat-1", list[0].id)
        assertEquals(12, list[0].weight)
        assertEquals(listOf("-s1+s", "-d3+s"), list[0].args)
        assertTrue(list[0].tags.contains("catalog"))
        assertTrue(BaseCatalog.isReserve(list[0]))
    }

    @Test
    fun emptyTextGivesEmptyList() {
        assertTrue(BaseCatalog.parseList("\n# only comment\n").isEmpty())
        assertTrue(BaseCatalog.mirrors.size >= 2)
    }
}
