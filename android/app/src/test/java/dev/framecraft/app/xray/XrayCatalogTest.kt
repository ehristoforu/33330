package dev.framecraft.app.xray

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XrayCatalogTest {
    @Test
    fun yandexProxyWrapsForeignHostsAndKeepsRussian() {
        val bitbucket = "https://bitbucket.org/igareck/vpn-configs-for-russia/raw/main/Vless-Reality-White-Lists-Rus-Mobile.txt"
        assertEquals(
            "https://translated.turbopages.org/proxy_u/en-ru.ru/https/bitbucket.org/igareck/vpn-configs-for-russia/raw/main/Vless-Reality-White-Lists-Rus-Mobile.txt",
            XrayCatalog.wrapYandexProxy(bitbucket),
        )
        assertEquals(
            "https://translated.turbopages.org/proxy_u/en-ru.ru/https/raw.githack.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS_mobile.txt",
            XrayCatalog.wrapYandexProxy("https://raw.githack.com/igareck/vpn-configs-for-russia/main/BLACK_VLESS_RUS_mobile.txt"),
        )
        val ru = "https://hub.mos.ru/rkp/subs/-/raw/main/wl"
        assertEquals(ru, XrayCatalog.wrapYandexProxy(ru))
        val su = "https://example.su/list.txt"
        assertEquals(su, XrayCatalog.wrapYandexProxy(su))
        val xn = "https://example.xn--p1ai/list.txt"
        assertEquals(xn, XrayCatalog.wrapYandexProxy(xn))
    }

    @Test
    fun russianHostDetection() {
        assertTrue(XrayCatalog.isRussianHost("hub.mos.ru"))
        assertTrue(XrayCatalog.isRussianHost("HUB.MOS.RU."))
        assertTrue(XrayCatalog.isRussianHost("sub.example.рф"))
        assertFalse(XrayCatalog.isRussianHost("bitbucket.org"))
        assertFalse(XrayCatalog.isRussianHost("gitverse.ru.example.com"))
        assertFalse(XrayCatalog.isRussianHost(""))
    }

    @Test
    fun lteResolveUsesWrappedThenDirectFallback() {
        val resolved = XrayCatalog.resolveUrls(XrayCatalog.GROUP_LTE, yandexProxy = true)
        val bitbucket = XrayCatalog.lteUrls.first()
        assertEquals(2, resolved.count { it.contains("bitbucket.org") })
        val wrapped = resolved.first()
        assertTrue(wrapped.startsWith(XrayCatalog.YANDEX_PROXY_PREFIX))
        assertTrue(resolved.contains(bitbucket))
        val ru = "https://hub.mos.ru/rkp/subs/-/raw/main/wl"
        assertEquals(1, resolved.count { it == ru })
    }

    @Test
    fun wifiAndDisabledProxyAreNeverWrapped() {
        val wifi = XrayCatalog.resolveUrls(XrayCatalog.GROUP_WIFI, yandexProxy = true)
        assertEquals(XrayCatalog.wifiUrls, wifi)
        val direct = XrayCatalog.resolveUrls(XrayCatalog.GROUP_LTE, yandexProxy = false)
        assertEquals(XrayCatalog.lteUrls, direct)
    }

    @Test
    fun modesAndGroups() {
        assertEquals(XrayCatalog.MODE_AUTO, XrayCatalog.normalizeMode("unknown"))
        assertEquals(XrayCatalog.MODE_WIFI, XrayCatalog.normalizeMode(" Wi-Fi "))
        assertEquals(XrayCatalog.MODE_LTE, XrayCatalog.normalizeMode("LTE"))
        assertEquals(XrayCatalog.GROUP_WIFI, XrayCatalog.groupForMode("auto", wifiNetwork = true))
        assertEquals(XrayCatalog.GROUP_LTE, XrayCatalog.groupForMode("auto", wifiNetwork = false))
        assertEquals(XrayCatalog.GROUP_LTE, XrayCatalog.groupForMode("lte", wifiNetwork = true))
        assertEquals(XrayCatalog.GROUP_WIFI, XrayCatalog.groupForMode("wifi", wifiNetwork = false))
        assertEquals("Авто", XrayCatalog.label("auto"))
        assertEquals("Wi-Fi", XrayCatalog.label("wifi"))
        assertEquals("LTE", XrayCatalog.label("lte"))
    }
}
