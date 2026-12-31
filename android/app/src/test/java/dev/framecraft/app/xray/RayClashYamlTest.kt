package dev.framecraft.app.xray

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RayClashYamlTest {
    private val sampleBlock = """
proxies:
  - name: "NL VLESS"
    type: vless
    server: nl.example.com
    port: 443
    uuid: 11111111-1111-1111-1111-111111111111
    network: ws
    tls: true
    servername: cdn.example.com
    client-fingerprint: chrome
    ws-opts:
      path: /ws
      headers:
        Host: cdn.example.com
  - name: "REALITY"
    type: vless
    server: r.example.com
    port: 443
    uuid: 22222222-2222-2222-2222-222222222222
    network: tcp
    tls: true
    servername: www.example.com
    flow: xtls-rprx-vision
    reality-opts:
      public-key: abcdefghijklmnopqrstuvwxyz0123456789ABCD
      short-id: 0123abcd
  - name: "HY2"
    type: hysteria2
    server: hy.example.com
    port: 8443
    password: pw
    sni: hy.example.com
    skip-cert-verify: true
  - name: "SS"
    type: ss
    server: ss.example.com
    port: 8388
    cipher: aes-256-gcm
    password: secret
  - {name: "TRO", type: trojan, server: tr.example.com, port: 443, password: secret, sni: tr.example.com, skip-cert-verify: true}
""".trimIndent()

    @Test
    fun detectsAndParsesClashSubscriptions() {
        assertTrue(RayClashYaml.looksLike(sampleBlock))
        assertFalse(RayClashYaml.looksLike("vless://x@a:443#n"))
        val nodes = RayClashYaml.parse(sampleBlock)
        assertEquals(5, nodes.size)
        assertEquals("NL VLESS", nodes[0].name)
        assertEquals("REALITY", nodes[1].name)
        assertEquals("TRO", nodes[4].name)
    }

    @Test
    fun mapsVlessWsTlsAndReality() {
        val nodes = RayClashYaml.parse(sampleBlock)
        val ws = JSONObject(nodes[0].configJson)
        assertEquals("vless", ws.getString("type"))
        assertEquals("nl.example.com", ws.getString("server"))
        assertEquals(443, ws.getInt("server_port"))
        assertEquals("ws", ws.getJSONObject("transport").getString("type"))
        assertEquals("/ws", ws.getJSONObject("transport").getString("path"))
        assertEquals("cdn.example.com", ws.getJSONObject("transport").getJSONObject("headers").getString("Host"))
        assertEquals("chrome", ws.getJSONObject("tls").getJSONObject("utls").getString("fingerprint"))

        val reality = JSONObject(nodes[1].configJson)
        assertEquals("xtls-rprx-vision", reality.getString("flow"))
        val tls = reality.getJSONObject("tls")
        assertEquals("www.example.com", tls.getString("server_name"))
        assertEquals("abcdefghijklmnopqrstuvwxyz0123456789ABCD", tls.getJSONObject("reality").getString("public_key"))
        assertEquals("0123abcd", tls.getJSONObject("reality").getString("short_id"))
    }

    @Test
    fun mapsHysteria2ShadowsocksAndTrojan() {
        val nodes = RayClashYaml.parse(sampleBlock)
        val hy = JSONObject(nodes[2].configJson)
        assertEquals("hysteria2", hy.getString("type"))
        assertEquals("pw", hy.getString("password"))
        assertTrue(hy.getJSONObject("tls").getBoolean("insecure"))
        val ss = JSONObject(nodes[3].configJson)
        assertEquals("shadowsocks", ss.getString("type"))
        assertEquals("aes-256-gcm", ss.getString("method"))
        val tro = JSONObject(nodes[4].configJson)
        assertEquals("trojan", tro.getString("type"))
        assertEquals("secret", tro.getString("password"))
        assertEquals("tr.example.com", tro.getJSONObject("tls").getString("server_name"))
        assertNotNull(nodes[4].configJson)
    }

    @Test
    fun subscriptionParsingPrefersClashFormat() {
        val nodes = XrayLinks.parseSubscription(sampleBlock)
        assertEquals(5, nodes.size)
        assertTrue(nodes.all { it.protocol.isNotBlank() && it.configJson.isNotBlank() })
    }

    @Test
    fun extractsClashProxyProviderUrls() {
        val body = """
proxy-providers:
  main:
    type: http
    url: "https://panel.example/sub"
    path: ./main.yaml
  second:
    type: http
    url: https://panel2.example/sub
proxy-groups:
  - name: g
    type: select
    proxies: []
""".trimIndent()
        assertEquals(
            listOf("https://panel.example/sub", "https://panel2.example/sub"),
            RayClashYaml.providerUrls(body),
        )
    }
}
