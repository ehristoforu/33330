package dev.framecraft.app

import dev.framecraft.app.connect.FlowsealList
import dev.framecraft.app.connect.FlowsealUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FlowsealUpdaterTest {
    @Test
    fun parsesCleanDomainList() {
        val text = """
            # comment
            youtube.com
            WWW.Example.RU  # inline
            invalid/path
            .leading.dot
            router

            discord.com
            youtube.com
        """.trimIndent()
        val list = FlowsealList.parse(text)
        assertEquals(listOf("youtube.com", "www.example.ru", "discord.com"), list.domains)
    }

    @Test
    fun buildsMatchFilterArgs() {
        val list = FlowsealList(listOf("a.ru", "b.com"))
        assertEquals(listOf("-H", ":a.ru,b.com"), list.toArgs())
        assertTrue(FlowsealList(emptyList()).toArgs().isEmpty())
    }

    @Test
    fun staleWhenEmptyOrOld() {
        val now = 10_000_000L
        assertTrue(FlowsealUpdater.isStale(FlowsealList(emptyList(), now), now))
        assertTrue(FlowsealUpdater.isStale(FlowsealList(listOf("a.ru"), now - 90_000_000L), now))
        assertFalse(FlowsealUpdater.isStale(FlowsealList(listOf("a.ru"), now - 1000), now))
    }

    @Test
    fun refreshSkipsWhenFresh() {
        var called = false
        val fresh = FlowsealList(listOf("a.ru"), System.currentTimeMillis())
        val out = FlowsealUpdater.refresh(fresh, { called = true; "b.ru" }).getOrThrow()
        assertEquals(fresh, out)
        assertFalse(called)
    }

    @Test
    fun refreshUpdatesTimestamp() {
        val out = FlowsealUpdater.refresh(FlowsealList(emptyList()), { "a.ru\nb.com" }, nowMs = 42L).getOrThrow()
        assertEquals(listOf("a.ru", "b.com"), out.domains)
        assertEquals(42L, out.updatedAtMs)
    }

    @Test
    fun refreshFailsOnEmptyOrNetworkError() {
        assertTrue(FlowsealUpdater.refresh(FlowsealList(emptyList()), { "# nothing" }, nowMs = 1L).isFailure)
        assertTrue(FlowsealUpdater.refresh(FlowsealList(emptyList()), { throw IOException("down") }, nowMs = 1L).isFailure)
    }
}
