package dev.framecraft.app

import dev.framecraft.app.connect.BaseModeCatalog
import dev.framecraft.app.connect.OpenVpnConfigBuilder
import dev.framecraft.app.connect.OpenVpnProfile
import dev.framecraft.app.connect.PemBlocks
import dev.framecraft.app.connect.RiseupClient
import dev.framecraft.app.connect.VpnGateClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class OpenVpnConfigTest {
    private val cert = "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----"
    private val key = "-----BEGIN PRIVATE KEY-----\nMIIE\n-----END PRIVATE KEY-----"
    private val bundle = "$cert\n$key\n$cert"

    @Test
    fun pemBlocksSplitCertificatesAndKeys() {
        assertEquals(2, PemBlocks.certs(bundle).size)
        assertEquals(1, PemBlocks.keys(bundle).size)
        assertEquals(2, PemBlocks.joinCerts(bundle).split("-----BEGIN CERTIFICATE-----").size - 1)
        assertEquals(key, PemBlocks.joinKeys(bundle))
        assertTrue(PemBlocks.certs("plain text").isEmpty())
        assertTrue(PemBlocks.keys("plain text").isEmpty())
    }

    @Test
    fun builderProducesOpenVpnEndpoint() {
        val profile = OpenVpnProfile(
            server = "203.0.113.5",
            port = 443,
            network = "tcp",
            cipher = "aes-128-cbc",
            dataCiphers = listOf("aes-128-cbc", "aes-256-gcm"),
            auth = "sha1",
            tlsVersionMin = "1.2",
            caPem = cert,
            clientCertPem = cert,
            clientKeyPem = key,
            label = "Test",
        )
        val config = OpenVpnConfigBuilder.build(profile, 1080, "u", "p").getOrThrow()
        val root = JSONObject(config.singBoxJson)
        assertEquals("vpn", root.getJSONObject("route").getString("final"))
        assertFalse(root.getJSONObject("route").getBoolean("auto_detect_interface"))
        val endpoint = root.getJSONArray("endpoints").getJSONObject(0)
        assertEquals("openvpn-client", endpoint.getString("type"))
        assertEquals("vpn", endpoint.getString("tag"))
        assertEquals("203.0.113.5", endpoint.getString("server"))
        assertEquals(443, endpoint.getInt("server_port"))
        assertEquals("tcp", endpoint.getString("network"))
        assertEquals("AES-128-CBC", endpoint.getString("cipher"))
        assertEquals("SHA1", endpoint.getString("auth"))
        assertEquals("AES-128-CBC", endpoint.getJSONArray("data_ciphers").getString(0))
        val tls = endpoint.getJSONObject("tls")
        assertEquals(cert, tls.getJSONArray("certificate").getString(0))
        assertEquals(cert, tls.getJSONArray("client_certificate").getString(0))
        assertEquals(key, tls.getJSONArray("client_key").getString(0))
        assertEquals("1.2", tls.getString("version_min"))
        val inbound = root.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("socks", inbound.getString("type"))
        assertEquals(1080, inbound.getInt("listen_port"))
        assertEquals("u", inbound.getJSONArray("users").getJSONObject(0).getString("username"))
        assertTrue(OpenVpnConfigBuilder.build(profile.copy(caPem = ""), 1080, "u", "p").isFailure)
        assertTrue(OpenVpnConfigBuilder.build(profile.copy(port = 0), 1080, "u", "p").isFailure)
        assertTrue(OpenVpnConfigBuilder.build(profile.copy(server = ""), 1080, "u", "p").isFailure)
    }

    @Test
    fun builderHandlesObfs4LocalEndpoint() {
        val profile = OpenVpnProfile(
            server = "127.0.0.1",
            port = 44444,
            network = "udp",
            caPem = cert,
        )
        val root = JSONObject(OpenVpnConfigBuilder.build(profile, 1081, "a", "b").getOrThrow().singBoxJson)
        val endpoint = root.getJSONArray("endpoints").getJSONObject(0)
        assertEquals("127.0.0.1", endpoint.getString("server"))
        assertEquals(44444, endpoint.getInt("server_port"))
        assertEquals("udp", endpoint.getString("network"))
        assertFalse(endpoint.has("client_certificate"))
        assertFalse(endpoint.getJSONObject("tls").has("client_key"))
        assertFalse(endpoint.has("cipher"))
        assertFalse(endpoint.has("auth"))
    }

    @Test
    fun modeCatalogResolvesNewModes() {
        assertEquals(BaseModeCatalog.RISEUP, BaseModeCatalog.normalize("riseup"))
        assertEquals(BaseModeCatalog.RISEUP, BaseModeCatalog.normalize(" riseupvpn "))
        assertEquals(BaseModeCatalog.RISEUP, BaseModeCatalog.normalize("LEAP"))
        assertEquals(BaseModeCatalog.VPNGATE, BaseModeCatalog.normalize("vpn-gate"))
        assertEquals(BaseModeCatalog.VPNGATE, BaseModeCatalog.normalize("VPN Gate"))
        assertEquals("Riseup", BaseModeCatalog.label(BaseModeCatalog.RISEUP))
        assertEquals("VPN Gate", BaseModeCatalog.label(BaseModeCatalog.VPNGATE))
        assertEquals("auto", BaseModeCatalog.normalizeRiseupTransport("unknown"))
        assertEquals("obfs4", BaseModeCatalog.normalizeRiseupTransport(" OBFS4 "))
        assertEquals("direct", BaseModeCatalog.normalizeRiseupTransport("direct"))
        assertEquals("score", BaseModeCatalog.normalizeVpngateSort("nope"))
        assertEquals("speed", BaseModeCatalog.normalizeVpngateSort("SPEED"))
        assertEquals("ping", BaseModeCatalog.normalizeVpngateSort("ping"))
    }

    @Test
    fun riseupParsesProviderAndBuildsAttempts() {
        val provider = RiseupClient.parseProvider(
            """
            {"api_uri":"https://api.example:443","api_version":"3",
             "ca_cert_uri":"https://example/ca.crt","ca_cert_fingerprint":"SHA256:AB:CD:EF",
             "services":["openvpn"]}
            """.trimIndent(),
        )
        assertEquals("https://api.example:443", provider.apiUri)
        assertEquals("3", provider.apiVersion)
        assertEquals("abcdef", provider.caFingerprint)
        val eip = """
            {"locations":{"us":{"name":"US - Seattle","country_code":"US"}},
             "openvpn_configuration":{"cipher":"AES-256-GCM","data-ciphers":"AES-256-GCM:AES-128-GCM","auth":"SHA512","tls-version-min":"1.2"},
             "gateways":[
               {"host":"gw1.example","ip_address":"203.0.113.10","location":"us",
                "capabilities":{"transport":[
                  {"type":"openvpn","protocols":["tcp","udp"],"ports":["80","443"]},
                  {"type":"obfs4","protocols":["tcp"],"ports":["80"],"options":{"cert":"QUJD"}}
                ]}},
               {"host":"gw2.example","ip_address":"203.0.113.11","location":"us",
                "capabilities":{"transport":[
                  {"type":"openvpn","protocols":["udp"],"ports":["1194"]}
                ]}}
             ]}
        """.trimIndent()
        val service = RiseupClient.parseEipService(eip)
        assertEquals(2, service.gateways.size)
        assertEquals("US - Seattle", service.gateways[0].locationName)
        assertEquals(2, service.gateways[0].transports.size)
        val defaults = RiseupClient.parseOpenVpnDefaults(eip)
        assertEquals("AES-256-GCM", defaults.cipher)
        assertEquals(listOf("AES-256-GCM", "AES-128-GCM"), defaults.dataCiphers)
        assertEquals("SHA512", defaults.auth)
        assertEquals("1.2", defaults.tlsVersionMin)
        val auto = RiseupClient.buildAttempts(eip, cert, bundle, "auto")
        assertTrue(auto.any { it.obfs != null && it.profile.network == "udp" })
        assertTrue(auto.any { it.obfs == null && it.profile.network == "udp" && it.profile.port == 443 })
        assertTrue(auto.any { it.obfs == null && it.profile.network == "tcp" && it.profile.port == 443 })
        val obfs = auto.first { it.obfs != null }
        assertEquals("203.0.113.10", obfs.obfs?.remoteIp)
        assertEquals(80, obfs.obfs?.remotePort)
        assertEquals("QUJD", obfs.obfs?.cert)
        assertTrue(obfs.profile.clientCertPem.contains("BEGIN CERTIFICATE"))
        val direct = RiseupClient.buildAttempts(eip, cert, bundle, "direct")
        assertTrue(direct.isNotEmpty())
        assertTrue(direct.all { it.obfs == null })
        val obfsOnly = RiseupClient.buildAttempts(eip, cert, bundle, "obfs4")
        assertTrue(obfsOnly.isNotEmpty())
        assertTrue(obfsOnly.all { it.obfs != null })
    }

    @Test
    fun vpngateParsesCsvAndBuildsAttempts() {
        val ovpnA = """
            client
            dev tun
            proto tcp
            remote 203.0.113.20 443
            cipher AES-128-CBC
            data-ciphers AES-128-CBC
            auth SHA1
            <ca>
            $cert
            </ca>
            <cert>
            $cert
            </cert>
            <key>
            $key
            </key>
        """.trimIndent()
        val ovpnB = """
            client
            proto udp
            remote 198.51.100.7 1194
            cipher AES-256-CBC
            auth SHA1
            <ca>
            $cert
            </ca>
        """.trimIndent()
        val b64A = Base64.getEncoder().encodeToString(ovpnA.toByteArray())
        val b64B = Base64.getEncoder().encodeToString(ovpnB.toByteArray())
        val csv = """
            *vpn_servers
            #HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64
            "vpn1.example","203.0.113.20",100,30,5000000,"Japan","JP",10,100,20,1000,2days,"","operator","",$b64A
            "vpn2.example","198.51.100.7",50,120,9000000,"United States","US",5,50,10,500,2days,"","operator","",$b64B
            *
        """.trimIndent()
        val parsed = VpnGateClient.parseCsv(csv)
        assertEquals(2, parsed.size)
        assertEquals("203.0.113.20", parsed[0].ip)
        assertEquals(100L, parsed[0].score)
        assertEquals("Japan", parsed[0].countryLong)
        val cfgA = VpnGateClient.parseOvpn(ovpnA)
        assertNotNull(cfgA)
        assertEquals("203.0.113.20", cfgA!!.server)
        assertEquals(443, cfgA.port)
        assertEquals("tcp", cfgA.network)
        assertEquals("AES-128-CBC", cfgA.cipher)
        assertEquals("SHA1", cfgA.auth)
        assertTrue(cfgA.caPem.contains("BEGIN CERTIFICATE"))
        assertTrue(cfgA.clientKeyPem.contains("BEGIN PRIVATE KEY"))
        val cfgB = VpnGateClient.parseOvpn(ovpnB)
        assertNotNull(cfgB)
        assertEquals("udp", cfgB!!.network)
        assertEquals(1194, cfgB.port)
        assertEquals("AES-256-CBC", cfgB.cipher)
        assertTrue(cfgB.clientCertPem.isEmpty())
        assertNull(VpnGateClient.parseOvpn("client\ndev tun\n"))
        val byScore = VpnGateClient.buildAttempts(csv, "score")
        assertEquals(2, byScore.size)
        assertEquals("203.0.113.20", byScore[0].profile.server)
        val bySpeed = VpnGateClient.buildAttempts(csv, "speed")
        assertEquals("198.51.100.7", bySpeed[0].profile.server)
        val byPing = VpnGateClient.buildAttempts(csv, "ping")
        assertEquals("203.0.113.20", byPing[0].profile.server)
        assertTrue(byPing[0].label.contains("Japan"))
    }
}
