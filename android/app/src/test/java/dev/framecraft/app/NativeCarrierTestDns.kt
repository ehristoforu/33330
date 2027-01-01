package dev.framecraft.app

import dev.framecraft.app.carrier.CarrierBridgeCredentials
import dev.framecraft.app.carrier.CarrierKind
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.carrier.SocksProbe
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.Server
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCarrierDnsTest {
    @Test
    fun buildsCottenMaxAndStormDnsConfigs() {
        val cottenCfg = JSONObject()
            .put("type", "cottendns")
            .put("domain", "t.example.com")
            .put("mkey", "0123456789abcdef0123456789abcdef")
            .put(
                "cotten",
                JSONObject()
                    .put("configPreset", "survival")
                    .put("tunnelMode", "cottenmax")
                    .put("transportMode", "doh")
                    .put("qnameMode", "aggressive")
                    .put("queryRateLimit", "5")
                    .put(
                        "cottenMaxOptions",
                        JSONObject()
                            .put("trafficProfile", "low")
                            .put("lowReductionPercent", 55)
                            .put("fecDownloadEnabled", true)
                            .put("fecDataShards", 6)
                            .put("fecParityShards", 2)
                            .put("discoveryEnabled", true)
                            .put("discoveryCountry", "IR"),
                    ),
            )
        val cotten = Profile(id = "c1", protocol = "cottendns", carrierConfig = cottenCfg.toString(), dns = listOf("8.8.8.8"))
        val c = JSONObject(NativeCarrierRegistry.buildConfig(cotten, 1080, 1081, nativeCarrierTestCreds))
        assertEquals("cottendns", c.getString("type"))
        assertFalse(c.has("cotten"))
        val opts = c.getJSONObject("options")
        assertEquals("cottenmax", opts.getString("TUNNEL_MODE"))
        assertEquals("survival", opts.getString("CONFIG_PRESET"))
        assertEquals("low", opts.getString("COTTENMAX_TRAFFIC_PROFILE"))
        assertEquals(55, opts.getInt("COTTENMAX_LOW_REDUCTION_PERCENT"))
        assertTrue(opts.getBoolean("COTTENMAX_FEC_DOWNLOAD_ENABLED"))
        assertEquals(6, opts.getInt("COTTENMAX_FEC_DATA_SHARDS"))
        assertEquals(2, opts.getInt("COTTENMAX_FEC_PARITY_SHARDS"))
        assertTrue(opts.getBoolean("RESOLVER_DISCOVERY_ENABLED"))
        assertEquals("ir", opts.getString("RESOLVER_DISCOVERY_COUNTRY"))
        assertEquals(32, opts.getInt("QNAME_LABEL_LENGTH"))
        assertEquals("doh", opts.getString("RESOLVER_TRANSPORT"))
        assertEquals(5, opts.getInt("QUERY_RATE_LIMIT_PER_SECOND"))
        assertTrue(c.getJSONArray("resolvers").toString().contains("8.8.8.8"))

        val stormCfg = JSONObject()
            .put("type", "stormdns")
            .put("domain", "s.example.com")
            .put("mkey", "0123456789abcdef0123456789abcdef")
            .put("resolvers", JSONArray().put("9.9.9.9"))
        val storm = Profile(id = "s1", protocol = "stormdns", carrierConfig = stormCfg.toString())
        val s = JSONObject(NativeCarrierRegistry.buildConfig(storm, 1080, 1081, nativeCarrierTestCreds))
        assertEquals("stormdns", s.getString("type"))
        assertEquals("s.example.com", s.getString("domain"))
        val sopts = s.getJSONObject("options")
        assertEquals("resolvers", sopts.getString("STARTUP_MODE"))
        assertTrue(sopts.getBoolean("RESOLVER_RATE_LIMIT_ENABLED"))
        assertTrue(s.getJSONArray("resolvers").toString().contains("9.9.9.9"))
    }

    @Test
    fun scanConfigUsesExactResolversAndScanMode() {
        val profile = Profile(
            id = "s1",
            protocol = "stormdns",
            carrierConfig = JSONObject()
                .put("type", "stormdns")
                .put("domain", "s.example.com")
                .put("mkey", "0123456789abcdef0123456789abcdef")
                .put("resolvers", JSONArray().put("1.1.1.1"))
                .toString(),
            dns = listOf("1.1.1.1"),
        )
        val raw = NativeCarrierRegistry.buildScanConfig(profile, listOf("8.8.8.8", "9.9.9.9"))
        val cfg = JSONObject(raw)
        assertEquals("resolvers", cfg.getJSONObject("options").getString("STARTUP_MODE"))
        assertEquals("INFO", cfg.getJSONObject("options").getString("LOG_LEVEL"))
        val resolvers = cfg.getJSONArray("resolvers")
        assertEquals(2, resolvers.length())
        assertEquals("8.8.8.8", resolvers.getString(0))
        assertEquals("9.9.9.9", resolvers.getString(1))
        assertEquals(0, cfg.getJSONArray("system_resolvers").length())
    }

    @Test
    fun importsAndBuildsWhiteDnsSoarProfile() {
        val payload = JSONObject()
            .put("schema", "whitedns.profile")
            .put("version", 1)
            .put(
                "profile",
                JSONObject()
                    .put("id", "d0daacec67d13cfd771588d557665fff")
                    .put("name", "public")
                    .put("resolvers", JSONArray().put("8.8.8.8"))
                    .put(
                        "server",
                        JSONObject()
                            .put("domain", "2dnkz3dh2e6p25yvrdkvozs774.s.rfg.asia")
                            .put("public_key", "QsB72C+faZ+ZgmZjW3diryI2aMQ3LBgMRt6DJGmXxLQ="),
                    )
                    .put(
                        "soarSettings",
                        JSONObject()
                            .put("transport", "auto")
                            .put("discovery", true)
                            .put("discoveryWant", 2)
                            .put("discoveryConcurrency", 2)
                            .put("discoveryPaceMs", 1000)
                            .put("safeQName", 101)
                            .put("maxQName", 253)
                            .put("maxAnswer", 1232)
                            .put("holdMs", 500)
                            .put("maxInflight", 128)
                            .put("maxPathWindow", 32)
                            .put("maxStreams", 128)
                            .put("streamWindowKiB", 256)
                            .put("sendBufferKiB", 64)
                            .put("sessionIdleSeconds", 90)
                            .put("dialTimeoutSeconds", 90)
                            .put("country", "IR"),
                    ),
            )
        val encoded = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.toString().toByteArray(Charsets.UTF_8))
        val profile = dev.framecraft.app.data.LinkParser.parse("soar://$encoded")
        assertEquals("soar", profile.protocol)
        assertEquals("public", profile.name)
        assertEquals("2dnkz3dh2e6p25yvrdkvozs774.s.rfg.asia", profile.server.host)
        val cfg = JSONObject(profile.carrierConfig)
        assertEquals("soar", cfg.getString("type"))
        assertEquals(1, cfg.getJSONArray("resolvers").length())
        assertEquals("8.8.8.8", cfg.getJSONArray("resolvers").getString(0))
        val soar = cfg.getJSONObject("soar")
        assertEquals("auto", soar.getString("transport"))
        assertEquals("IR", soar.getString("country"))
        assertEquals(90, soar.getInt("dialTimeoutSeconds"))

        val out = JSONObject(NativeCarrierRegistry.buildConfig(profile, 1080, 1081, nativeCarrierTestCreds))
        assertEquals("soar", out.getString("type"))
        assertEquals("2dnkz3dh2e6p25yvrdkvozs774.s.rfg.asia", out.getString("domain"))
        assertNotNull(dev.framecraft.app.carrier.SoarConfig.publicKey(out.getString("server_public_key")))
        assertEquals("user", out.getString("socks_user"))
        assertEquals(128, out.getJSONObject("soar").getInt("maxInflight"))
        assertEquals(101, out.getJSONObject("soar").getInt("safeQName"))
        assertTrue(out.getJSONArray("resolvers").toString().contains("8.8.8.8"))
    }

    @Test
    fun speedModesPatchEngineOptions() {
        val cottenCfg = JSONObject()
            .put("type", "cottendns")
            .put("domain", "t.example.com")
            .put("mkey", "0123456789abcdef0123456789abcdef")
            .put("resolvers", JSONArray().put("8.8.8.8"))
        val cotten = Profile(id = "c1", protocol = "cottendns", carrierConfig = cottenCfg.toString())
        val fast = JSONObject(NativeCarrierRegistry.buildConfig(cotten, 1080, 1081, nativeCarrierTestCreds, speedMode = "fast"))
        val fastOpts = fast.getJSONObject("options")
        assertEquals("speed", fastOpts.getString("CONFIG_PRESET"))
        assertEquals("cottenmax", fastOpts.getString("TUNNEL_MODE"))
        assertEquals(180, fastOpts.getInt("MAX_UPLOAD_MTU"))
        assertEquals(4000, fastOpts.getInt("MAX_DOWNLOAD_MTU"))

        val turbo = JSONObject(NativeCarrierRegistry.buildConfig(cotten, 1080, 1081, nativeCarrierTestCreds, speedMode = "turbo"))
        val turboOpts = turbo.getJSONObject("options")
        assertTrue(turboOpts.getBoolean("COTTENMAX_FEC_DOWNLOAD_ENABLED"))
        assertTrue(turboOpts.getInt("COTTENMAX_MAX_INFLIGHT") >= 1024)

        val stormCfg = JSONObject()
            .put("type", "stormdns")
            .put("domain", "s.example.com")
            .put("mkey", "0123456789abcdef0123456789abcdef")
            .put("resolvers", JSONArray().put("9.9.9.9"))
        val storm = Profile(id = "s1", protocol = "stormdns", carrierConfig = stormCfg.toString())
        val stormFast = JSONObject(NativeCarrierRegistry.buildConfig(storm, 1080, 1081, nativeCarrierTestCreds, speedMode = "fast"))
        val sOpts = stormFast.getJSONObject("options")
        assertEquals(8, sOpts.getInt("RX_TX_WORKERS"))
        assertEquals(16384, sOpts.getInt("TX_CHANNEL_SIZE"))
        assertEquals(512, sOpts.getInt("RESOLVER_UDP_CONNECTION_POOL_SIZE"))
    }

    @Test
    fun scanConfigKeepsPrivateAndStandardResolvers() {
        val privateAddr = dev.framecraft.app.carrier.DnsResolverPool.normalizeForScan("10.0.0.2")
        assertEquals("10.0.0.2", privateAddr)
        assertEquals("192.168.1.1:5353", dev.framecraft.app.carrier.DnsResolverPool.normalizeForScan("192.168.1.1:5353"))
        assertNull(dev.framecraft.app.carrier.DnsResolverPool.normalizeForScan("bad host"))
        val profile = Profile(
            id = "s2",
            protocol = "stormdns",
            carrierConfig = JSONObject()
                .put("type", "stormdns")
                .put("domain", "s.example.com")
                .put("mkey", "0123456789abcdef0123456789abcdef")
                .put("resolvers", JSONArray().put("10.0.0.2"))
                .toString(),
        )
        val cfg = JSONObject(NativeCarrierRegistry.buildScanConfig(profile, listOf("10.0.0.2", "8.8.8.8")))
        assertEquals(2, cfg.getJSONArray("resolvers").length())
        assertEquals("10.0.0.2", cfg.getJSONArray("resolvers").getString(0))
    }
}
