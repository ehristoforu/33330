package dev.framecraft.app

import dev.framecraft.app.base.TgRemoteParser
import dev.framecraft.app.data.AppConfig
import dev.framecraft.app.data.AppSettings
import dev.framecraft.app.data.TG_REMOTE_EXTRA_URL_1
import dev.framecraft.app.data.TG_REMOTE_EXTRA_URL_2
import dev.framecraft.app.data.TG_REMOTE_SOURCE_URL
import dev.framecraft.app.data.TgRemoteCache
import dev.framecraft.app.data.TgRemoteProxy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TgRemoteTest {
    private fun secret(index: Int): String = "%02x".format(index + 1).repeat(16)

    @Test
    fun parsesMessageFixtureIgnoresWebProxyAndFiltersJunk() {
        val lines = mutableListOf("Обновлено: 19.12.2026 • 22:11")
        for (i in 0 until 25) {
            val scheme = if (i == 7) "https://t.me/proxy?" else "tg://proxy?"
            lines += "${scheme}server=node$i.example.com&amp;port=${443 + i}&amp;secret=${secret(i)}"
        }
        val webLines = listOf(
            "tg://webproxy?server=web1.example.com&amp;port=443&amp;secret=${secret(90)}",
            "tg://webproxy?server=web2.example.com&amp;port=443&amp;secret=${secret(91)}",
            "tg://webproxy?server=web3.example.com&amp;port=443&amp;secret=${secret(92)}",
            "tg://webproxy?server=web4.example.com&amp;port=443&amp;secret=${secret(93)}",
            "tg://webproxy?server=web5.example.com&amp;port=443&amp;secret=${secret(94)}",
        )
        val extra = listOf(
            "tg://proxy?server=node0.example.com&amp;port=443&amp;secret=${secret(0)}",
            "tg://proxy?server=bad.example.com&amp;port=70000&amp;secret=${secret(20)}",
            "tg://proxy?server=spam.example.com&amp;port=443&amp;secret=${"A".repeat(24)}",
            "tg://proxy?server=long.example.com&amp;port=443&amp;secret=${"b".repeat(171)}",
            "tg://proxy?server=shortport.example.com&amp;secret=${secret(21)}",
        )
        val content = (lines + webLines + extra).joinToString("&#10;")
        val html = """<html><head><meta property="og:description" content="$content"></head></html>"""

        val parsed = TgRemoteParser.parseHtml(html)
        assertEquals("19.12.2026 • 22:11", parsed.updatedText)
        assertEquals(25, parsed.proxies.size)
        val first = parsed.proxies.first()
        assertEquals("node0.example.com", first.server)
        assertEquals(443, first.port)
        assertEquals(secret(0), first.secret)
        assertFalse(parsed.proxies.any { it.server.contains("web") })
        assertTrue(parsed.proxies.any { it.server == "node7.example.com" })
    }

    @Test
    fun buildsEmbedUrlForThreadAndChannelPosts() {
        assertEquals(
            "https://t.me/urlsources/53463?embed=1&mode=tme",
            TgRemoteParser.embedUrl("https://t.me/urlsources/33189/53463"),
        )
        assertEquals(
            "https://t.me/somechannel/42?embed=1&mode=tme",
            TgRemoteParser.embedUrl("https://t.me/somechannel/42"),
        )
        assertEquals(
            "https://t.me/somechannel/42?embed=1&mode=tme",
            TgRemoteParser.embedUrl("https://t.me/s/somechannel/42"),
        )
        assertEquals(
            listOf(
                "https://t.me/urlsources/53463?embed=1&mode=tme",
                "https://t.me/s/urlsources/53463",
                "https://t.me/urlsources/33189/53463",
            ),
            TgRemoteParser.fallbackUrls("https://t.me/urlsources/33189/53463"),
        )
    }

    @Test
    fun parsesEmbedHtmlWithLinksAndBrTags() {
        val html = """<div class="tgme_widget_message_text">Автообновляемое сообщение<br/>Обновлено: 19.12.2026 • 22:11<br/><b>MTProto:</b><br/>""" +
            """<a href="tg://proxy?server=embed.example.com&amp;port=443&amp;secret=${secret(5)}">tg://proxy?server=embed.example.com&amp;port=443&amp;secret=${secret(5)}</a><br/>""" +
            """<a href="tg://webproxy?server=web.example.com&amp;secret=dd00">tg://webproxy?server=web.example.com&amp;secret=dd00</a></div>"""
        val parsed = TgRemoteParser.parseHtml(html)
        assertEquals("19.12.2026 • 22:11", parsed.updatedText)
        assertEquals(1, parsed.proxies.size)
        assertEquals("embed.example.com", parsed.proxies[0].server)
        assertEquals(443, parsed.proxies[0].port)
        assertEquals(secret(5), parsed.proxies[0].secret)
    }

    @Test
    fun parsesPlainHtmlFallbackAndEntities() {
        val html = """
            <html><body>
            Обновлено: 01.01.2026 • 10:00
            tg://proxy?server=Example.COM&port=8443&secret=${secret(3)}
            </body></html>
        """.trimIndent()
        val parsed = TgRemoteParser.parseHtml(html)
        assertEquals(1, parsed.proxies.size)
        assertEquals("example.com", parsed.proxies[0].server)
        assertEquals(8443, parsed.proxies[0].port)
        assertEquals("01.01.2026 • 10:00", parsed.updatedText)
    }

    @Test
    fun decodesHtmlEntities() {
        assertEquals("a&b<c>", TgRemoteParser.decodeEntities("a&amp;b&lt;c&gt;"))
        assertEquals("AБ", TgRemoteParser.decodeEntities("&#65;&#x411;"))
        assertEquals("&unknown;", TgRemoteParser.decodeEntities("&unknown;"))
    }

    @Test
    fun sortsAliveByPingWithUncheckedAndDeadAfter() {
        val list = listOf(
            TgRemoteProxy("dead.example", 443, "s1", alive = false, error = "timeout", checkedAtMs = 10L),
            TgRemoteProxy("slow.example", 443, "s2", alive = true, pingMs = 450, checkedAtMs = 10L),
            TgRemoteProxy("new.example", 443, "s3", checkedAtMs = 0L),
            TgRemoteProxy("fast.example", 443, "s4", alive = true, pingMs = 90, checkedAtMs = 10L),
            TgRemoteProxy("dead2.example", 443, "s5", alive = false, error = "refused", checkedAtMs = 10L),
        )
        val sorted = TgRemoteParser.sort(list, hideDead = false)
        assertEquals(
            listOf("fast.example", "slow.example", "new.example", "dead.example", "dead2.example"),
            sorted.map { it.server },
        )
        val visible = TgRemoteParser.sort(list, hideDead = true)
        assertEquals(listOf("fast.example", "slow.example", "new.example"), visible.map { it.server })
    }

    @Test
    fun buildsAndParsesProxyLinkRoundTrip() {
        val proxy = TgRemoteProxy(server = "proxy.example.com", port = 443, secret = "ee+abc/def=")
        val link = TgRemoteParser.buildLink(proxy)
        assertTrue(link.startsWith("tg://proxy?server=proxy.example.com&port=443&secret="))
        assertTrue(link.contains("%2B"))
        assertTrue(link.contains("%2F"))
        assertTrue(link.contains("%3D"))
        val back = TgRemoteParser.parseProxyLink(link)
        assertEquals(proxy, back)
        assertEquals("ee+abc…", TgRemoteParser.maskSecret(proxy.secret))
    }

    @Test
    fun parsesCheckerResultLines() {
        val ok = TgRemoteParser.parseResultLine("""{"index":3,"ok":true,"ping":123}""")
        assertTrue(ok != null)
        val okResult = ok!!
        assertEquals(3, okResult.index)
        assertTrue(okResult.ok)
        assertEquals(123L, okResult.pingMs)
        val fail = TgRemoteParser.parseResultLine("""{"index":4,"ok":false,"ping":0,"error":"decode secret"}""")
        assertTrue(fail != null)
        val failResult = fail!!
        assertFalse(failResult.ok)
        assertEquals("decode secret", failResult.error)
        assertNull(TgRemoteParser.parseResultLine("not json"))
        assertNull(TgRemoteParser.parseResultLine("""{"ok":true}"""))
    }

    @Test
    fun modelRoundTripsTgRemoteSettingsAndCache() {
        val settings = AppSettings(
            tgProxyMode = "remote",
            tgRemoteSourceUrl = "https://t.me/example/123",
            tgRemoteAutoRefresh = false,
            tgRemoteIntervalMin = 60,
            tgRemoteTimeoutSec = 8,
            tgRemoteConcurrency = 50,
            tgRemoteAutoCheck = false,
            tgRemoteHideDead = true,
        )
        val cache = TgRemoteCache(
            sourceUrl = "https://t.me/example/123",
            proxies = listOf(
                TgRemoteProxy("a.example", 443, secret(1), alive = true, pingMs = 55, checkedAtMs = 1234L),
                TgRemoteProxy("b.example", 8443, secret(2), alive = false, error = "timeout", checkedAtMs = 2234L),
            ),
            fetchedAtMs = 1111L,
            checkedAtMs = 3333L,
            updatedText = "19.12.2026 • 22:11",
        )
        val cfg = AppConfig(settings = settings, tgRemote = cache)
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals("remote", back.settings.tgProxyMode)
        assertEquals("https://t.me/example/123", back.settings.tgRemoteSourceUrl)
        assertEquals(false, back.settings.tgRemoteAutoRefresh)
        assertEquals(60, back.settings.tgRemoteIntervalMin)
        assertEquals(8, back.settings.tgRemoteTimeoutSec)
        assertEquals(50, back.settings.tgRemoteConcurrency)
        assertEquals(false, back.settings.tgRemoteAutoCheck)
        assertEquals(true, back.settings.tgRemoteHideDead)
        assertEquals(cache, back.tgRemote)
    }

    @Test
    fun tgRemoteConcurrencyClampsAtFifty() {
        val raw = JSONObject().apply {
            put("version", 8)
            put("settings", JSONObject().apply { put("tgRemoteConcurrency", 99) })
        }
        val cfg = AppConfig.fromJson(raw)
        assertEquals(50, cfg.settings.tgRemoteConcurrency)
    }

    @Test
    fun oldConfigUsesSafeTgRemoteDefaults() {
        val cfg = AppConfig.fromJson(JSONObject())
        assertEquals("local", cfg.settings.tgProxyMode)
        assertEquals(TG_REMOTE_SOURCE_URL, cfg.settings.tgRemoteSourceUrl)
        assertFalse(cfg.settings.tgRemoteAutoRefresh)
        assertTrue(cfg.settings.tgRemoteHideDead)
        assertEquals(TgRemoteCache(), cfg.tgRemote)
    }
    @Test
    fun collectsDefaultAndCustomExtraSources() {
        val defaults = TgRemoteParser.defaultExtraUrls()
        assertEquals(2, defaults.size)
        assertTrue(defaults.any { it.contains("Argh94/Proxy-List") })
        assertTrue(defaults.any { it.contains("Therealwh/MTPproxyLIST") })
        val custom = TgRemoteParser.customSourceUrls(
            "https://raw.example/a.txt\nhttp://plain.example/b.txt, not-a-url\nhttps://raw.example/a.txt",
        )
        assertEquals(listOf("https://raw.example/a.txt", "http://plain.example/b.txt"), custom)
        val raw = """
            # comment
            tg://proxy?server=a.example.com&port=443&secret=${secret(1)}
            tg://proxy?server=b.example.com&port=8443&secret=${secret(2)}
        """.trimIndent()
        val parsed = TgRemoteParser.parseHtml(raw)
        assertEquals(2, parsed.proxies.size)
    }

    @Test
    fun expandsGithubRawMirrors() {
        val refs = TgRemoteParser.mirrorUrls(TG_REMOTE_EXTRA_URL_2)
        assertEquals(TG_REMOTE_EXTRA_URL_2, refs.first())
        assertTrue(refs.any { it == "https://cdn.jsdelivr.net/gh/Therealwh/MTPproxyLIST@main/verified/proxy_all_verified.txt" })
        assertTrue(refs.any { it == "https://raw.gitmirror.com/Therealwh/MTPproxyLIST/refs/heads/main/verified/proxy_all_verified.txt" })
        val simple = TgRemoteParser.mirrorUrls(TG_REMOTE_EXTRA_URL_1)
        assertTrue(simple.any { it == "https://cdn.jsdelivr.net/gh/Argh94/Proxy-List@main/MTProto.txt" })
        assertEquals(listOf("https://example.com/a.txt"), TgRemoteParser.mirrorUrls("https://example.com/a.txt"))
    }

    @Test
    fun modelRoundTripStoresExtraSources() {
        val cfg = AppConfig(settings = AppSettings(tgRemoteExtraSources = "https://raw.example/a.txt"))
        val back = AppConfig.fromJson(JSONObject(cfg.toJson().toString()))
        assertEquals("https://raw.example/a.txt", back.settings.tgRemoteExtraSources)
        assertEquals(10, back.version)
    }

    @Test
    fun buildsDisplayNameWithCountryFlagAndHashTag() {
        val proxy = TgRemoteProxy("node.example.com", 443, secret(4), country = "de")
        val tag = TgRemoteParser.tagFor(proxy)
        assertEquals(4, tag.length)
        assertTrue(tag.all { it in '0'..'9' || it in 'A'..'F' })
        assertEquals(tag, TgRemoteParser.tagFor(proxy.key))
        assertEquals("\uD83C\uDDE9\uD83C\uDDEA FrameCraft #$tag", TgRemoteParser.displayName(proxy))
        assertEquals("\uD83C\uDF10 FrameCraft #$tag", TgRemoteParser.displayName(proxy.copy(country = "")))
    }

    @Test
    fun remoteConcurrencyDefaultsToSixteen() {
        assertEquals(16, AppSettings().tgRemoteConcurrency)
        val fresh = AppConfig.fromJson(JSONObject("{}"))
        assertEquals(16, fresh.settings.tgRemoteConcurrency)
    }

}
