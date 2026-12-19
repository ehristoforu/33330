package dev.framecraft.app

import dev.framecraft.app.base.BasePlaceholders
import dev.framecraft.app.base.BaseStrategies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BasePlaceholdersTest {
    @Test
    fun expandsBlobAndListFileOptions() {
        val out = BasePlaceholders.expand(
            command = "-Kt -V443 -H {listfile:flowseal_google} -l {blob:tls_google} --tls-pad 1500",
            sni = "www.youtube.com",
            blobPath = { name -> if (name == "tls_google") "/data/files/tls_google.bin" else null },
            listPath = { name -> if (name == "flowseal_google") "/data/files/flowseal_google.txt" else null },
        )
        assertEquals(
            listOf(
                "-Kt", "-V443", "-H", "/data/files/flowseal_google.txt",
                "-l", "/data/files/tls_google.bin", "--tls-pad", "1500",
            ),
            BaseStrategies.splitArgs(out),
        )
    }

    @Test
    fun expandsFakeData2AliasAndDropsUnresolvedPlaceholder() {
        val out = BasePlaceholders.expand(
            command = "--fake-data2 {blob:quic_google2} --fake-data2 {blob:missing} -s1+s",
            sni = "www.google.com",
            blobPath = { name -> if (name == "quic_google2") "/data/files/quic.bin" else null },
            listPath = { null },
        )
        assertEquals(
            listOf("--fake-data2", "/data/files/quic.bin", "-s1+s"),
            BaseStrategies.splitArgs(out),
        )
    }

    @Test
    fun replacesSniAndStandalonePlaceholder() {
        val out = BasePlaceholders.expand(
            command = "{blob:known} -n {sni}",
            sni = "discord.com",
            blobPath = { "/data/files/blob.bin" },
            listPath = { null },
        )
        assertEquals(
            listOf("/data/files/blob.bin", "-n", "discord.com"),
            BaseStrategies.splitArgs(out),
        )
    }

    @Test
    fun quotesPathWithSpaces() {
        val out = BasePlaceholders.expand(
            command = "-l {blob:known}",
            sni = "",
            blobPath = { "/data/files/my blob.bin" },
            listPath = { null },
        )
        assertEquals(listOf("-l", "/data/files/my blob.bin"), BaseStrategies.splitArgs(out))
    }

    @Test
    fun malformedPlaceholdersNeverThrow() {
        val out = BasePlaceholders.expand(
            command = "-l {blob:unknown} -H {listfile:nope} -s1+s {blob:unclosed",
            sni = "",
            blobPath = { null },
            listPath = { null },
        )
        assertEquals(listOf("-s1+s"), BaseStrategies.splitArgs(out))
        assertTrue(out.isNotEmpty())
    }
}
