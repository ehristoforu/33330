package dev.framecraft.app

import dev.framecraft.app.base.BaseProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.ConnectException
import java.net.SocketTimeoutException

class BaseProbeTest {
    @Test
    fun buildsPqClientHelloOfRequestedSize() {
        val hello = BaseProbe.buildClientHello("www.youtube.com", BaseProbe.PQ_TLS_TARGET_SIZE)
        val info = BaseProbe.inspectClientHello(hello)
        assertEquals(1820, info.totalSize)
        assertEquals(1815, info.recordLength)
        assertEquals(1811, info.handshakeLength)
        assertEquals("www.youtube.com", info.sni)
        assertTrue(info.extensionTypes.contains(0x0000))
        assertTrue(info.extensionTypes.contains(0x0010))
        assertTrue(info.extensionTypes.contains(0x002b))
        assertEquals(0x0015, info.extensionTypes.last())
    }

    @Test
    fun randomMakesHellosDistinct() {
        val a = BaseProbe.buildClientHello("www.google.com")
        val b = BaseProbe.buildClientHello("www.google.com")
        assertFalse(a.contentEquals(b))
        assertEquals(a.size, b.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTooSmallClientHello() {
        BaseProbe.buildClientHello("www.google.com", targetSize = 64)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyHost() {
        BaseProbe.buildClientHello("")
    }

    @Test
    fun downloadRejectsEmptyHostWithoutNetwork() {
        val result = BaseProbe.download("   ")
        assertFalse(result.ok)
        assertEquals("empty_host", result.errorKind)
        assertEquals(0L, result.bytes)
    }

    @Test
    fun pqTlsRejectsEmptyHostWithoutNetwork() {
        val result = BaseProbe.pqTls("")
        assertFalse(result.ok)
        assertEquals("empty_host", result.errorKind)
    }

    @Test
    fun errorKindClassifiesCommonFailures() {
        assertEquals("timeout", BaseProbe.errorKind(SocketTimeoutException("read timed out")))
        assertEquals("connect", BaseProbe.errorKind(ConnectException("refused")))
        assertEquals("timeout", BaseProbe.errorKind(RuntimeException("connect timeout")))
        assertEquals("reset", BaseProbe.errorKind(RuntimeException("connection reset by peer")))
    }

    @Test
    fun readAtMostStopsAtLimit() {
        val data = ByteArray(100) { it.toByte() }
        val read = BaseProbe.readAtMost(ByteArrayInputStream(data), 24)
        assertEquals(24L, read)
    }

    @Test
    fun signatureRejectsStubPages() {
        val stub = padded("<!doctype html><html><head><title>Example</title></head><body>hi</body></html>")
        assertEquals("not_youtube_html", BaseProbe.responseSignatureError("www.youtube.com", stub))
        assertEquals("not_discord_html", BaseProbe.responseSignatureError("discord.com", stub))
    }

    @Test
    fun signatureAcceptsYoutubeAndDiscordPages() {
        val youtube = padded("<html><head><title>YouTube</title></head><body><script>ytcfg.set({});</script>innertube_</body></html>")
        assertNull(BaseProbe.responseSignatureError("www.youtube.com", youtube))
        val discord = padded("<html><head><title>Discord</title></head><body><script>discord.com/app</script>discord.com/assets/app.js</body></html>")
        assertNull(BaseProbe.responseSignatureError("discord.com", discord))
    }

    @Test
    fun signatureDetectsCaptchaOrConsent() {
        val captcha = padded("<html><body><div class='g-recaptcha'></div></body></html>")
        assertEquals("captcha_or_consent", BaseProbe.responseSignatureError("www.youtube.com", captcha))
    }

    @Test
    fun signatureSkipsUnknownHosts() {
        assertNull(BaseProbe.responseSignatureError("example.com", padded("<html>anything</html>")))
    }

    private fun padded(html: String): ByteArray {
        val size = maxOf(600, html.length)
        return html.padEnd(size, ' ').toByteArray()
    }
}
