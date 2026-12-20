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

class NativeCarrierTest {
    private val creds = CarrierBridgeCredentials("user", "pass")

    @Test
    fun registryMapsProtocols() {
        assertEquals(CarrierKind.OPENFLUX, NativeCarrierRegistry.kindFor("openflux"))
        assertEquals(CarrierKind.MRTT, NativeCarrierRegistry.kindFor("MRTT"))
        assertEquals(CarrierKind.CSQTT, NativeCarrierRegistry.kindFor("csqtt"))
        assertEquals(CarrierKind.OLCRTC, NativeCarrierRegistry.kindFor("olcrtc"))
        assertNotNull(NativeCarrierRegistry.kindFor("fctt", "socks"))
        assertNull(NativeCarrierRegistry.kindFor("unknown"))
        assertTrue(NativeCarrierRegistry.isNativeProtocol("openflux"))
        assertFalse(NativeCarrierRegistry.isNativeProtocol("fctt"))
        assertEquals(CarrierKind.DNSTT, NativeCarrierRegistry.kindFor("dnstt"))
        assertEquals(CarrierKind.STORMNDS, NativeCarrierRegistry.kindFor("stormdns"))
        assertEquals(CarrierKind.COTTENDNS, NativeCarrierRegistry.kindFor("cottendns"))
        assertEquals(CarrierKind.MASTERDNS, NativeCarrierRegistry.kindFor("masterdns"))
        assertEquals(CarrierKind.SOAR, NativeCarrierRegistry.kindFor("soar"))
        assertEquals(CarrierKind.AIVPN, NativeCarrierRegistry.kindFor("aivpn"))
        assertEquals(CarrierKind.SSTP, NativeCarrierRegistry.kindFor("sstp"))
    }

    @Test
    fun redactsSecrets() {
        val out = NativeCarrierRegistry.redact("GET ?access_token=abc123&password=secret Bearer xyz.123")
        assertFalse(out.contains("abc123"))
        assertFalse(out.contains("secret"))
        assertFalse(out.contains("xyz.123"))
    }

    @Test
    fun probeFailsWhenProcessDead() {
        assertFalse(SocksProbe.waitReady(1, "u", "p", 500) { false })
    }

    @Test
    fun processConfigSizeLimit() {
        val res = dev.framecraft.app.carrier.CarrierProcess.start(
            java.io.File("/nonexistent"),
            CarrierKind.OPENFLUX,
            "x".repeat(70_000),
            java.io.File("/tmp/framecraft-carrier-test"),
        )
        assertTrue(res.isFailure)
    }

    @Test
    fun buildsOpenFluxConfig() {
        val cfg = JSONObject().put("secret", "0123456789abcdef").put("negotiate", true)
            .put("transports", org.json.JSONArray().put(JSONObject().put("type", "direct").put("dial", "1.2.3.4:56003")))
        val p = Profile(id = "p1", protocol = "openflux", carrierConfig = cfg.toString())
        val out = JSONObject(NativeCarrierRegistry.buildConfig(p, 1080, 1081, creds))
        assertEquals("127.0.0.1:1080", out.getString("socks"))
        assertEquals("user", out.getString("socks_user"))
        assertFalse(out.has("type"))
    }

    @Test
    fun buildsQwdttAndCsqttAndMrtt() {
        val base = Profile(
            id = "dev1",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            invite = "https://vk.com/call/join/abcdefghijklmnop",
            workers = 9,
        )
        val q = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(vkAccessToken = "tok-account"), 1080, 1081, creds))
        assertEquals("qwdtt", q.getString("type"))
        assertEquals("wg", q.getString("mode"))
        assertEquals("srv.example:56000", q.getString("peer"))
        assertEquals(0, q.getJSONArray("hashes").length())
        assertEquals("manual", q.getString("hash_source"))
        assertEquals("tok-account", q.getJSONObject("turn_account").getString("token"))
        assertFalse(q.has("vk_auth"))

        val cs = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(protocol = "csqtt", vkAccessToken = "tok"), 1080, 1081, creds))
        assertEquals("csqtt", cs.getString("type"))
        assertEquals("auto_js", cs.getString("hash_source"))
        assertEquals("csqtt", cs.getString("backend"))

        val mr = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(protocol = "mrtt"), 1080, 1081, creds))
        assertEquals("mrtt", mr.getString("type"))
        assertEquals("srv.example:56000", mr.getString("peer"))
    }

    @Test
    fun qwdttDefaultModeIsWgAndNoiseFiltered() {
        val base = Profile(
            id = "dev-wg",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            invite = "https://vk.com/call/join/abcdefghijklmnop",
            vkAccessToken = "tok-wg",
        )
        val wg = JSONObject(NativeCarrierRegistry.buildConfig(base, 1080, 1081, creds))
        assertEquals("wg", wg.getString("mode"))
        assertEquals("srv.example:56000", wg.getString("peer"))
        assertTrue(NativeCarrierRegistry.isNoisyLog("[DEBUG] worker tick"))
        assertTrue(NativeCarrierRegistry.isNoisyLog("[RAW-DIAG] stats"))
        assertTrue(NativeCarrierRegistry.isNoisyLog("[ДЕБАГ] ping"))
        assertFalse(NativeCarrierRegistry.isNoisyLog("ERROR: connection failed"))
        assertFalse(NativeCarrierRegistry.isNoisyLog("Воркер #3: Сервер не отвечает 15 с"))
    }

    @Test
    fun buildsDnsAndSstpConfigs() {
        val cfg = JSONObject().put("type", "dnstt").put("domain", "t.example.com")
            .put("pubkey", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
            .put("backend", JSONObject().put("type", "socks"))
        val dns = Profile(id = "d1", protocol = "dnstt", carrierConfig = cfg.toString(), dns = listOf("77.88.8.8", "1.1.1.1"))
        val out = JSONObject(NativeCarrierRegistry.buildConfig(dns, 1080, 1081, creds))
        assertEquals("dnstt", out.getString("type"))
        assertEquals("127.0.0.1:1080", out.getString("socks"))
        assertEquals(4, out.getJSONArray("system_resolvers").length())
        assertEquals("txt", out.getString("record_type"))
        assertEquals(2, out.getInt("clientid_size"))

        val sstpCfg = JSONObject().put("type", "sstp").put("server", "vpn.example.com")
            .put("server_port", 443).put("username", "u").put("password", "p")
        val sstp = Profile(id = "s1", protocol = "sstp", carrierConfig = sstpCfg.toString())
        val sout = JSONObject(NativeCarrierRegistry.buildConfig(sstp, 1080, 1081, creds))
        assertEquals("sstp", sout.getString("type"))
        assertEquals("vpn.example.com", sout.getString("server"))
        assertEquals("u", sout.getString("username"))
    }

    @Test
    fun qwdttTeamsAndAccountProfiles() {
        val teams = Profile(
            id = "dev-teams",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            preferTeams = true,
            workers = 27,
        )
        val t = JSONObject(NativeCarrierRegistry.buildConfig(teams, 1080, 1081, creds))
        assertEquals("teams", t.getString("vk_auth"))
        assertEquals(0, t.getJSONArray("hashes").length())
        assertFalse(t.has("turn_account"))
        assertEquals(27, t.getInt("workers"))

        val account = teams.copy(preferTeams = false, vkAccessToken = "tok-account", workers = 18)
        val a = JSONObject(NativeCarrierRegistry.buildConfig(account, 1080, 1081, creds))
        val turn = a.getJSONObject("turn_account")
        assertEquals("vk", turn.getString("provider"))
        assertEquals("tok-account", turn.getString("token"))
        assertEquals("dev-teams", turn.getString("device_id"))
        assertEquals(0, a.getJSONArray("hashes").length())
        assertFalse(a.has("vk_auth"))

        val cfg = JSONObject()
            .put("mode", "raw").put("raw_port", 56009).put("direct_port", 56002)
            .put("obfs", "video").put("turn_transport", "udp").put("go_dns", "cloudflare")
            .put("vk_anon_path", "legacy").put("captcha_mode", "wv")
            .put("hash_source", "manual").put("workers", 18)
            .put("device_id", "custom-dev").put("custom_turn_ips", "1.2.3.4")
            .put("diag_key", "diag")
        val full = Profile(
            id = "dev-full",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            invite = "https://vk.com/call/join/abcdefghijklmnop",
            carrierConfig = cfg.toString(),
            vkAccessToken = "tok-full",
            workers = 18,
        )
        val f = JSONObject(NativeCarrierRegistry.buildConfig(full, 1080, 1081, creds))
        assertEquals("tok-full", f.getJSONObject("turn_account").getString("token"))
        assertEquals(0, f.getJSONArray("hashes").length())
        assertEquals("manual", f.getString("hash_source"))
        assertFalse(f.has("vk_auth"))
        assertEquals("srv.example:56009", f.getString("peer"))
        assertEquals("raw", f.getString("mode"))
        assertEquals(56009, f.getInt("raw_port"))
        assertEquals("video", f.getString("obfs"))
        assertEquals("udp", f.getString("turn_transport"))
        assertFalse(f.getBoolean("turn_tcp"))
        assertEquals("cloudflare", f.getString("go_dns"))
        assertEquals("legacy", f.getString("vk_anon_path"))
        assertEquals("wv", f.getString("captcha_mode"))
        assertEquals("custom-dev", f.getString("device_id"))
        assertEquals("1.2.3.4", f.getString("custom_turn_ips"))
        assertEquals("diag", f.getString("diag_key"))
        assertEquals(18, f.getInt("workers"))
    }

    @Test
    fun qwdttPingUsesDtlsPortAndProbeConfig() {
        val profile = Profile(
            id = "dev-ping",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            vkAccessToken = "tok-ping",
            carrierConfig = JSONObject().put("mode", "raw").put("raw_port", 56009).toString(),
        )
        val base = JSONObject(NativeCarrierRegistry.buildConfig(profile, 1080, 1081, creds))
        assertEquals("srv.example:56009", base.getString("peer"))
        val probe = dev.framecraft.app.carrier.QwdttPing.prepareProbeConfig(base, "srv.example", 56000)
        assertTrue(probe.getBoolean("probe_only"))
        assertTrue(probe.getBoolean("interactive_captcha"))
        assertEquals(9, probe.getInt("workers"))
        assertEquals("srv.example:56000", probe.getString("peer"))
        assertEquals("tok-ping", probe.getJSONObject("turn_account").getString("token"))
        assertEquals(0, probe.getJSONArray("hashes").length())
        assertEquals(42L, dev.framecraft.app.carrier.QwdttPing.parseResult("PING_RESULT|42"))
        assertNull(dev.framecraft.app.carrier.QwdttPing.parseResult("PING_RESULT|bad"))
        assertTrue(dev.framecraft.app.carrier.QwdttPing.authorized("[VK Auth] Success"))
        assertTrue(dev.framecraft.app.carrier.QwdttPing.authorized("[VK Auth] Using cached credentials"))
        assertFalse(dev.framecraft.app.carrier.QwdttPing.authorized("ping"))
    }

    @Test
    fun qwdttAccountModeAlwaysUsesAccountAndRejectsAnonymousOnly() {
        val profile = Profile(
            id = "dev-hashes",
            protocol = "qwdtt",
            server = Server("srv.example", 56000, 56003, "pw"),
            invite = "abcdefghijklmnopqrst",
            vkAccessToken = "tok-account",
            workers = 18,
        )
        val manualCfg = JSONObject().put("hash_source", "manual").put("hashes", JSONArray().put("abcdefghijklmnopqrst"))
        val manual = JSONObject(NativeCarrierRegistry.buildConfig(profile.copy(carrierConfig = manualCfg.toString()), 1080, 1081, creds))
        assertEquals("tok-account", manual.getJSONObject("turn_account").getString("token"))
        assertEquals(0, manual.getJSONArray("hashes").length())
        assertEquals("manual", manual.getString("hash_source"))
        assertFalse(manual.has("vk_auth"))
        assertEquals(18, manual.getInt("workers"))

        val accountCfg = JSONObject().put("hash_source", "auto")
        val account = JSONObject(NativeCarrierRegistry.buildConfig(profile.copy(carrierConfig = accountCfg.toString()), 1080, 1081, creds))
        assertTrue(account.has("turn_account"))
        assertEquals(0, account.getJSONArray("hashes").length())
        assertEquals("tok-account", account.getJSONObject("turn_account").getString("token"))

        val anonymousOnly = profile.copy(vkAccessToken = "", carrierConfig = manualCfg.toString())
        val failed = runCatching { NativeCarrierRegistry.buildConfig(anonymousOnly, 1080, 1081, creds) }
        assertTrue(failed.isFailure)
        assertTrue(failed.exceptionOrNull()?.message.orEmpty().contains("аккаунт VK"))
    }

    @Test
    fun csqttVariantsTeamsAndFields() {
        val base = Profile(
            id = "cs1",
            protocol = "csqtt",
            server = Server("srv.example", 46000, 56003, "pw"),
            invite = "https://vk.com/call/join/abcdefghijklmnop",
            workers = 40,
        )
        val legacy = JSONObject(NativeCarrierRegistry.buildConfig(base, 1080, 1081, creds))
        assertEquals("legacy", legacy.getString("protocol_variant"))
        assertEquals(40, legacy.getInt("workers"))

        val config = JSONObject()
            .put("csqtt_version", "2.5.3")
            .put("turn_transport", "tcp_tls")
            .put("srtp_mode", "wrap")
            .put("obfs", "audio")
            .put("fingerprint", "chrome")
            .put("hash_source", "manual")
            .put("workers", 60)
            .put("hashes", JSONArray().put("abcdefghijklmnop"))
        val csqttr = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(carrierConfig = config.toString()), 1080, 1081, creds))
        assertEquals("csqttr", csqttr.getString("protocol_variant"))
        assertEquals("tcp_tls", csqttr.getString("turn_transport"))
        assertEquals("wrap", csqttr.getString("srtp_mode"))
        assertEquals("audio", csqttr.getString("obfs"))
        assertEquals("chrome", csqttr.getString("fingerprint"))
        assertEquals(60, csqttr.getInt("workers"))

        val compatCfg = JSONObject().put("csqtt_version", "2.1.9")
        val compat = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(carrierConfig = compatCfg.toString()), 1080, 1081, creds))
        assertEquals("compat", compat.getString("protocol_variant"))

        val teams = JSONObject(NativeCarrierRegistry.buildConfig(
            base.copy(preferTeams = true, vkAccessToken = ""),
            1080, 1081, creds,
        ))
        assertEquals("teams", teams.getJSONObject("turn_account").getString("provider"))
        assertEquals("framecraftvkteamsguest", teams.getJSONArray("hashes").getString(0))
        assertEquals("manual", teams.getString("hash_source"))
        assertFalse(teams.has("vk_access_token"))
        assertEquals(40, teams.getInt("workers"))
    }

    @Test
    fun wdttPlusTeamsAccountAndLegacyEngine() {
        val base = Profile(
            id = "wdp1",
            protocol = "wdttplus",
            server = Server("srv.example", 56000, 56003, "pw"),
            workers = 18,
        )
        val teams = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(preferTeams = true), 1080, 1081, creds))
        assertTrue(teams.getJSONArray("args").toString().contains("-vk-teams=true"))
        assertFalse(teams.has("turn_account"))

        val account = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(vkAccessToken = "tok"), 1080, 1081, creds))
        assertEquals("tok", account.getJSONObject("turn_account").getString("token"))
        assertTrue(account.getJSONObject("start").getString("vk_hashes").startsWith("account-group-1"))

        val storeDir = java.nio.file.Files.createTempDirectory("wdtt-teams").toFile()
        try {
            val stored = JSONObject(NativeCarrierRegistry.buildConfig(base.copy(preferTeams = true), 1080, 1081, creds, privateDir = storeDir.absolutePath))
            val start = stored.getJSONObject("start")
            assertTrue(start.getString("teams_store").startsWith(storeDir.absolutePath))
            assertTrue(start.getString("teams_key").isNotBlank())
        } finally {
            storeDir.deleteRecursively()
        }

        val legacyCfg = JSONObject().put("legacy", true).put("engine", "qwdtt").put("mode", "wg")
            .put("hashes", JSONArray().put("abcdefghijklmnop"))
        val legacy = base.copy(protocol = "wdttplus", carrierConfig = legacyCfg.toString(), vkAccessToken = "tok-legacy")
        assertEquals(CarrierKind.QWDTT, NativeCarrierRegistry.kindForProfile(legacy))
        val qcfg = JSONObject(NativeCarrierRegistry.buildConfig(legacy, 1080, 1081, creds))
        assertEquals("qwdtt", qcfg.getString("type"))
        assertEquals("tok-legacy", qcfg.getJSONObject("turn_account").getString("token"))
        assertEquals(0, qcfg.getJSONArray("hashes").length())
    }

    @Test
    fun mrttAndFreeturnTeamModes() {
        val mrtt = Profile(
            id = "m1",
            protocol = "mrtt",
            server = Server("srv.example", 46000, 56003, "pw"),
            carrierConfig = JSONObject().put("provider", "teams").toString(),
            workers = 25,
        )
        val m = JSONObject(NativeCarrierRegistry.buildConfig(mrtt, 1080, 1081, creds))
        assertTrue(m.getBoolean("teams"))
        assertFalse(m.has("turn_account"))
        assertEquals(25, m.getInt("workers"))

        val maxCfg = JSONObject().put("provider", "max").put("turn_transport", "tcp").put("srtp_mode", "dtls")
        val max = JSONObject(NativeCarrierRegistry.buildConfig(
            mrtt.copy(carrierConfig = maxCfg.toString(), maxToken = "maxtok"), 1080, 1081, creds,
        ))
        assertEquals("max", max.getJSONObject("turn_account").getString("provider"))
        assertEquals("maxtok", max.getString("max_token"))
        assertEquals("tcp", max.getString("turn_transport"))
        assertEquals("dtls", max.getString("native_srtp"))

        val ftBase = Profile(
            id = "f1",
            protocol = "freeturn",
            server = Server("srv.example", 56000, 56003, "pw"),
            workers = 9,
        )
        val ftTeams = JSONObject(NativeCarrierRegistry.buildConfig(
            ftBase.copy(preferTeams = true), 1080, 1081, creds, stateDir = "/tmp/fc-freeturn",
        ))
        assertTrue(ftTeams.getBoolean("teams"))
        assertEquals("/tmp/fc-freeturn", ftTeams.getString("state_dir"))
        val core = ftTeams.getJSONObject("core")
        assertEquals("https://vk.com/call/join/vkteams", core.getJSONObject("vk").getJSONArray("links").getString(0))

        val ftDirectCfg = JSONObject().put("provider", "direct").put("tunnel_mode", "tcp")
            .put("bond", true).put("relay_transport", "udp").put("threads", 20).put("streams_per_cred", 20)
        val ftDirect = JSONObject(NativeCarrierRegistry.buildConfig(
            ftBase.copy(carrierConfig = ftDirectCfg.toString()), 1080, 1081, creds,
        ))
        assertEquals("direct", ftDirect.getJSONObject("core").getString("provider"))
        assertFalse(ftDirect.has("teams"))
        assertTrue(ftDirect.getJSONObject("core").getJSONObject("proxy").getBoolean("bond"))
        assertEquals(20, ftDirect.getJSONObject("core").getJSONObject("vk").getInt("streamsPerCred"))
    }

    @Test
    fun turnAccountHelperParsesAnnouncement() {
        assertEquals(
            "http://127.0.0.1:43210/turn" to "abcdefghijklmnop",
            dev.framecraft.app.carrier.TurnAccountHelper.parse("TURN_ACCOUNT|http://127.0.0.1:43210/turn|abcdefghijklmnop"),
        )
        assertNull(dev.framecraft.app.carrier.TurnAccountHelper.parse("TURN_ACCOUNT|bad|key"))
    }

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
        val c = JSONObject(NativeCarrierRegistry.buildConfig(cotten, 1080, 1081, creds))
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
        val s = JSONObject(NativeCarrierRegistry.buildConfig(storm, 1080, 1081, creds))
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

        val out = JSONObject(NativeCarrierRegistry.buildConfig(profile, 1080, 1081, creds))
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
        val fast = JSONObject(NativeCarrierRegistry.buildConfig(cotten, 1080, 1081, creds, speedMode = "fast"))
        val fastOpts = fast.getJSONObject("options")
        assertEquals("speed", fastOpts.getString("CONFIG_PRESET"))
        assertEquals("cottenmax", fastOpts.getString("TUNNEL_MODE"))
        assertEquals(180, fastOpts.getInt("MAX_UPLOAD_MTU"))
        assertEquals(4000, fastOpts.getInt("MAX_DOWNLOAD_MTU"))

        val turbo = JSONObject(NativeCarrierRegistry.buildConfig(cotten, 1080, 1081, creds, speedMode = "turbo"))
        val turboOpts = turbo.getJSONObject("options")
        assertTrue(turboOpts.getBoolean("COTTENMAX_FEC_DOWNLOAD_ENABLED"))
        assertTrue(turboOpts.getInt("COTTENMAX_MAX_INFLIGHT") >= 1024)

        val stormCfg = JSONObject()
            .put("type", "stormdns")
            .put("domain", "s.example.com")
            .put("mkey", "0123456789abcdef0123456789abcdef")
            .put("resolvers", JSONArray().put("9.9.9.9"))
        val storm = Profile(id = "s1", protocol = "stormdns", carrierConfig = stormCfg.toString())
        val stormFast = JSONObject(NativeCarrierRegistry.buildConfig(storm, 1080, 1081, creds, speedMode = "fast"))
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
