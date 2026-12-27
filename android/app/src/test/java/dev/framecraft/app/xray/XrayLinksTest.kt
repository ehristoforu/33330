package dev.framecraft.app.xray

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class XrayLinksTest {
    private val sample = "vless://9e3b70c9-7966-56dc-bbd7-4533732668ca@185.147.26.219:8443?security=reality&sni=sso.illusion-id.ru&pbk=L44ElLSfe-KeR0VgNkBIscg3PpU4a3RMWDyrufazv3M&sid=b10536b04c51294d&type=xhttp&path=%2F&mode=auto&fp=android#node"

    @Test
    fun parsesVlessRealityXhttp() {
        val node = XrayVlessParser.parse(sample)
        assertNotNull(node)
        assertEquals("vless", node!!.protocol)
        assertEquals(XrayCatalog.ENGINE_XRAY, node.engine)
        val json = JSONObject(node.configJson)
        assertEquals("vless", json.getString("protocol"))
        val settings = json.getJSONObject("settings")
        assertEquals("185.147.26.219", settings.getString("address"))
        assertEquals(8443, settings.getInt("port"))
        assertEquals("9e3b70c9-7966-56dc-bbd7-4533732668ca", settings.getString("id"))
        assertEquals("none", settings.getString("encryption"))
        val stream = json.getJSONObject("streamSettings")
        assertEquals("xhttp", stream.getString("network"))
        assertEquals("reality", stream.getString("security"))
        val reality = stream.getJSONObject("realitySettings")
        assertEquals("sso.illusion-id.ru", reality.getString("serverName"))
        assertEquals("L44ElLSfe-KeR0VgNkBIscg3PpU4a3RMWDyrufazv3M", reality.getString("password"))
        assertEquals("b10536b04c51294d", reality.getString("shortId"))
        assertEquals("android", reality.getString("fingerprint"))
        val xhttp = stream.getJSONObject("xhttpSettings")
        assertEquals("/", xhttp.getString("path"))
        assertEquals("auto", xhttp.getString("mode"))
    }

    @Test
    fun rejectsBrokenAndUnsupportedLinks() {
        assertEquals(0, XrayLinks.parseSubscription("garbage\n%%%not-base64%%%\nvless://bad\n").size)
        assertEquals(0, XrayLinks.parseSubscription("").size)
        assertEquals(0, XrayLinks.parseSubscription("# only comment\n; another\n").size)
    }

    @Test
    fun parsesPlainListAndIgnoresBrokenLines() {
        val trojan = "trojan://secret@t.example.com:443?sni=t.example.com&type=ws&path=%2Fws#n"
        val hy2 = "hy2://pass@h.example.com:8443?sni=h.example.com&obfs=salamander&obfs-password=pw#h"
        val ss = "ss://" + Base64.getEncoder().encodeToString("aes-256-gcm:pass".toByteArray()) + "@1.2.3.4:8388#s"
        val body = listOf("# comment", "not a link", sample, trojan, hy2, ss, "vless://broken").joinToString("\n")
        val nodes = XrayLinks.parseSubscription(body)
        assertEquals(4, nodes.size)
        val protocols = nodes.map { it.protocol }.toSet()
        assertEquals(setOf("vless", "trojan", "hysteria2", "shadowsocks"), protocols)
        val trojanJson = JSONObject(nodes.first { it.protocol == "trojan" }.configJson)
        assertEquals("trojan", trojanJson.getString("type"))
        assertEquals("t.example.com", trojanJson.getString("server"))
        assertEquals("secret", trojanJson.getString("password"))
        val hy2Json = JSONObject(nodes.first { it.protocol == "hysteria2" }.configJson)
        assertEquals("salamander", hy2Json.getJSONObject("obfs").getString("type"))
        assertEquals("pw", hy2Json.getJSONObject("obfs").getString("password"))
        val ssJson = JSONObject(nodes.first { it.protocol == "shadowsocks" }.configJson)
        assertEquals("aes-256-gcm", ssJson.getString("method"))
        assertEquals("pass", ssJson.getString("password"))
    }

    @Test
    fun parsesBase64AndNestedBase64() {
        val inner = listOf(sample, "trojan://p@t.example.com:443?sni=t.example.com#t").joinToString("\n")
        val b64 = Base64.getEncoder().encodeToString(inner.toByteArray())
        assertEquals(2, XrayLinks.parseSubscription(b64).size)
        val nested = Base64.getEncoder().encodeToString(b64.toByteArray())
        assertEquals(2, XrayLinks.parseSubscription(nested).size)
        val urlsafe = Base64.getUrlEncoder().withoutPadding().encodeToString(inner.toByteArray())
        assertEquals(2, XrayLinks.parseSubscription(urlsafe).size)
    }

    @Test
    fun parsesVmessUriAndJsonSubscription() {
        val vmessV2 = JSONObject()
            .put("v", "2")
            .put("ps", "n")
            .put("add", "v.example.com")
            .put("port", "443")
            .put("id", "11111111-2222-3333-4444-555555555555")
            .put("aid", "0")
            .put("net", "ws")
            .put("host", "cdn.example.com")
            .put("path", "/ws")
            .put("tls", "tls")
            .toString()
        val vmessLink = "vmess://" + Base64.getEncoder().encodeToString(vmessV2.toByteArray())
        val nodes = XrayLinks.parseSubscription(vmessLink)
        assertEquals(1, nodes.size)
        val json = JSONObject(nodes.first().configJson)
        assertEquals("vmess", json.getString("type"))
        assertEquals("v.example.com", json.getString("server"))
        assertEquals("cdn.example.com", json.getJSONObject("transport").getJSONObject("headers").getString("Host"))
        assertTrue(json.getJSONObject("tls").getBoolean("enabled"))

        val singBox = """{"outbounds":[{"type":"trojan","tag":"a","server":"s.example.com","server_port":443,"password":"pw"},{"type":"direct","tag":"direct"}]}"""
        val parsed = XrayLinks.parseSubscription(singBox)
        assertEquals(1, parsed.size)
        assertEquals(XrayCatalog.ENGINE_SINGBOX, parsed.first().engine)
        val xray = """{"outbounds":[{"protocol":"vless","settings":{"address":"x.example.com","port":443,"id":"11111111-2222-3333-4444-555555555555"},"streamSettings":{"network":"ws","security":"none"}}]}"""
        val parsedXray = XrayLinks.parseSubscription(xray)
        assertEquals(1, parsedXray.size)
        assertEquals(XrayCatalog.ENGINE_XRAY, parsedXray.first().engine)
        assertEquals("vless", parsedXray.first().protocol)
        assertFalse(JSONObject(parsedXray.first().configJson).has("tag"))
    }

    @Test
    fun validatesVlessParametersBeforeBuildingXrayConfig() {
        val badPbk = sample.replace("L44ElLSfe-KeR0VgNkBIscg3PpU4a3RMWDyrufazv3M", "short")
        assertEquals(0, XrayLinks.parseSubscription(badPbk).size)
        val badSid = sample.replace("sid=b10536b04c51294d", "sid=xyz")
        assertEquals(0, XrayLinks.parseSubscription(badSid).size)
        val badFlow = sample.replace("type=xhttp", "type=xhttp&flow=xtls-rprx-vision")
        assertEquals(0, XrayLinks.parseSubscription(badFlow).size)
        val badNetwork = sample.replace("type=xhttp", "type=http")
        assertEquals(0, XrayLinks.parseSubscription(badNetwork).size)
        val badEncryption = sample.replace("&sni=", "&encryption=bad&sni=")
        assertEquals(0, XrayLinks.parseSubscription(badEncryption).size)
        val encrypted = "vless://8fe8e9d1-0767-42ad-8a9f-829954eaffe5@107.181.155.13:8443?encryption=mlkem768x25519plus.native.0rtt.i-mCIgozdUXjdnvwa_1h7C1tM-A4lq45e1XfJTCQawk&security=none&headerType=http&path=%2F#n"
        val parsed = XrayVlessParser.parse(encrypted)
        assertNotNull(parsed)
        val json = JSONObject(parsed!!.configJson)
        assertEquals("mlkem768x25519plus.native.0rtt.i-mCIgozdUXjdnvwa_1h7C1tM-A4lq45e1XfJTCQawk", json.getJSONObject("settings").getString("encryption"))
        val stream = json.getJSONObject("streamSettings")
        assertEquals("raw", stream.getString("network"))
        assertEquals("none", stream.getString("security"))
        assertEquals("http", stream.getJSONObject("rawSettings").getJSONObject("header").getString("type"))
    }

    @Test
    fun keepsWebsocketEarlyDataInPathAndAcceptsWireguard() {
        val ws = "vless://9e3b70c9-7966-56dc-bbd7-4533732668ca@w.example.com:443?type=ws&security=tls&path=%2Fws&ed=2048&host=cdn.example.com#n"
        val wsNode = XrayVlessParser.parse(ws)
        assertNotNull(wsNode)
        val wsSettings = JSONObject(wsNode!!.configJson).getJSONObject("streamSettings").getJSONObject("wsSettings")
        assertEquals("/ws?ed=2048", wsSettings.getString("path"))
        assertEquals("cdn.example.com", wsSettings.getString("host"))
        assertFalse(wsSettings.has("maxEarlyData"))

        val privateKey = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 1 })
        val publicKey = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 2 })
        val wg = "wg://$privateKey@wg.example.com:51820?publickey=$publicKey&address=10.0.0.2%2F32#wg"
        val wgNode = XrayWireguardParser.parse(wg)
        assertNotNull(wgNode)
        assertEquals(XrayCatalog.ENGINE_XRAY, wgNode!!.engine)
        val wgJson = JSONObject(wgNode.configJson)
        assertEquals("wireguard", wgJson.getString("protocol"))
        val settings = wgJson.getJSONObject("settings")
        assertEquals(privateKey, settings.getString("secretKey"))
        assertTrue(settings.getBoolean("noKernelTun"))
        assertEquals("10.0.0.2/32", settings.getJSONArray("address").getString(0))
        val peer = settings.getJSONArray("peers").getJSONObject(0)
        assertEquals(publicKey, peer.getString("publicKey"))
        assertEquals("wg.example.com:51820", peer.getString("endpoint"))
        assertEquals(0, XrayLinks.parseSubscription("awg://$privateKey@wg.example.com:51820?publickey=$publicKey&jc=4#n").size)
        val badSs = "ss://" + Base64.getEncoder().encodeToString("rc4:pass".toByteArray()) + "@1.2.3.4:8388#s"
        assertEquals(0, XrayLinks.parseSubscription(badSs).size)
    }

    @Test
    fun sanitizesSingBoxUtlsFingerprints() {
        val unsafe = XrayLinks.parseSubscription("trojan://pw@a.example.com:443?sni=a.example.com&fp=unsafe#n").single()
        val unsafeTls = JSONObject(unsafe.configJson).getJSONObject("tls")
        assertFalse(unsafeTls.has("utls"))
        val legacy = XrayLinks.parseSubscription("trojan://pw@b.example.com:443?sni=b.example.com&fp=HelloGolang#n").single()
        assertEquals("randomized", JSONObject(legacy.configJson).getJSONObject("tls").getJSONObject("utls").getString("fingerprint"))
        val chrome = XrayLinks.parseSubscription("trojan://pw@c.example.com:443?sni=c.example.com&fp=Chrome#n").single()
        assertEquals("chrome", JSONObject(chrome.configJson).getJSONObject("tls").getJSONObject("utls").getString("fingerprint"))
    }
}
