package dev.framecraft.app

import dev.framecraft.app.deploy.DeploySsh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeploySshTest {
    @Test
    fun quoteWrapsAndEscapesSingleQuotes() {
        assertEquals("''", DeploySsh.quote(""))
        assertEquals("'plain'", DeploySsh.quote("plain"))
        assertEquals("'a'\"'\"'b'", DeploySsh.quote("a'b"))
        assertEquals("'x'\"'\"'y'\"'\"'z'", DeploySsh.quote("x'y'z"))
    }

    @Test
    fun rootWrapsCommandForRootOrSudo() {
        val wrapped = DeploySsh.root("echo hi")
        assertTrue(wrapped.startsWith("if [ \"\$(id -u)\" = 0 ]; then bash -c 'echo hi';"))
        assertTrue(wrapped.contains("else sudo -S -p '' bash -c 'echo hi'; fi"))
        assertTrue(DeploySsh.root("a'b").contains("bash -c 'a'\"'\"'b'"))
    }
}
