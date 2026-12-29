package dev.framecraft.app

import dev.framecraft.app.deploy.DeployArtifacts
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DeployArtifactsTest {
    @Test
    fun sha256MatchesKnownVectors() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", DeployArtifacts.sha256("abc".toByteArray()))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", DeployArtifacts.sha256(ByteArray(0)))
    }

    @Test
    fun gunzipRestoresBytesAndRejectsInvalidInput() {
        val payload = "deploy payload\n".repeat(200).toByteArray()
        val packed = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(payload) }
        }.toByteArray()
        assertArrayEquals(payload, DeployArtifacts.gunzip(packed))
        assertThrows(IOException::class.java) { DeployArtifacts.gunzip(byteArrayOf(1, 2, 3, 4)) }
    }

    @Test
    fun unzipEntryExtractsAndValidatesEntries() {
        val payload = "binary-data".toByteArray()
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { stream ->
                stream.putNextEntry(ZipEntry("release/tool"))
                stream.write(payload)
                stream.closeEntry()
                stream.putNextEntry(ZipEntry("release/empty"))
                stream.closeEntry()
            }
        }.toByteArray()
        assertArrayEquals(payload, DeployArtifacts.unzipEntry(zip, "release/tool"))
        assertThrows(IllegalStateException::class.java) { DeployArtifacts.unzipEntry(zip, "release/empty") }
        assertThrows(IllegalStateException::class.java) { DeployArtifacts.unzipEntry(zip, "release/missing") }
    }

    @Test
    fun untarReadsOctalSizesAndFiltersWantedFiles() {
        val deploy = "echo deploy\n".toByteArray()
        val binary = ByteArray(10) { (65 + it).toByte() }
        val ignored = "ignored".toByteArray()
        val archive = tar(
            listOf(
                TarEntry("mrtt-server-v2.6/sub/", ByteArray(0), '5'),
                TarEntry("mrtt-server-v2.6/deploy.sh", deploy, '0'),
                TarEntry("./mrtt-server-v2.6/mrtt-server-linux-amd64", binary, '0'),
                TarEntry("other/ignored", ignored, '0'),
            ),
        )

        val wanted = DeployArtifacts.untar(archive, "mrtt-server-v2.6/", setOf("deploy.sh", "mrtt-server-linux-amd64"))
        assertEquals(setOf("deploy.sh", "mrtt-server-linux-amd64"), wanted.keys)
        assertArrayEquals(deploy, wanted["deploy.sh"])
        assertArrayEquals(binary, wanted["mrtt-server-linux-amd64"])

        val all = DeployArtifacts.untar(archive, "mrtt-server-v2.6/")
        assertEquals(setOf("deploy.sh", "mrtt-server-linux-amd64", "other/ignored"), all.keys)
        assertArrayEquals(ignored, all["other/ignored"])

        assertTrue(DeployArtifacts.untar(archive, "mrtt-server-v2.6/", setOf("missing")).isEmpty())
    }

    @Test
    fun untarAcceptsLegacyRegularFileKindAndEmptyWanted() {
        val payload = ByteArray(520) { (it % 251).toByte() }
        val archive = tar(listOf(TarEntry("single.bin", payload, '\u0000')))
        val files = DeployArtifacts.untar(archive)
        assertEquals(setOf("single.bin"), files.keys)
        assertArrayEquals(payload, files["single.bin"])
        assertFalse(files.containsKey("missing"))
    }

    @Test
    fun parseOpenFluxResultUsesLastMarkerAndSplitsAssignments() {
        val output = """
            OPENFLUX_DEPLOY_RESULT host=old port=1
            some log
              OPENFLUX_DEPLOY_RESULT host=203.0.113.5 port=56000 note=a=b name=MyHost  
            trailing
        """.trimIndent()
        val obj = DeployArtifacts.parseOpenFluxResult(output)
        assertEquals("203.0.113.5", obj.getString("host"))
        assertEquals("56000", obj.getString("port"))
        assertEquals("a=b", obj.getString("note"))
        assertEquals("MyHost", obj.getString("name"))
        assertThrows(IllegalStateException::class.java) { DeployArtifacts.parseOpenFluxResult("OPENFLUX_DEPLOY_RESULT host=x") }
    }

    private data class TarEntry(val name: String, val data: ByteArray, val kind: Char)

    private fun tar(entries: List<TarEntry>): ByteArray {
        val out = ByteArrayOutputStream()
        for (entry in entries) {
            val header = ByteArray(512)
            val name = entry.name.toByteArray(Charsets.US_ASCII)
            System.arraycopy(name, 0, header, 0, name.size)
            val size = entry.data.size.toString(8).padStart(11, '0').toByteArray(Charsets.US_ASCII)
            System.arraycopy(size, 0, header, 124, size.size)
            header[156] = entry.kind.code.toByte()
            for (i in 148 until 156) header[i] = ' '.code.toByte()
            var sum = 0
            for (b in header) sum += b.toInt() and 0xff
            val checksum = (sum.toString(8).padStart(6, '0') + "\u0000 ").toByteArray(Charsets.US_ASCII)
            System.arraycopy(checksum, 0, header, 148, checksum.size)
            out.write(header)
            out.write(entry.data)
            val padding = (512 - entry.data.size % 512) % 512
            if (padding > 0) out.write(ByteArray(padding))
        }
        out.write(ByteArray(1024))
        return out.toByteArray()
    }
}
