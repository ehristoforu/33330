package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject

data class PsiphonRung(
    val name: String,
    val label: String,
    val timeoutSeconds: Int,
    val preferredProtocols: List<String> = emptyList(),
    val hardProtocols: List<String> = emptyList(),
    val candidateCount: Int? = null,
    val workerPool: Int,
    val latencyMultiplier: Double = 1.0,
    val disableTactics: Boolean = true,
    val inproxy: Boolean = false,
    val cdn: Boolean = false,
)

object PsiphonConfig {
    private const val PROPAGATION_CHANNEL_ID = "FFFFFFFFFFFFFFFF"
    private const val SPONSOR_ID = "1111111111111111"
    private const val REMOTE_LIST_KEY =
        "MIICIDANBgkqhkiG9w0BAQEFAAOCAg0AMIICCAKCAgEAt7Ls+/39r+T6zNW7GiVp" +
            "Jfzq/xvL9SBH5rIFnk0RXYEYavax3WS6HOD35eTAqn8AniOwiH+DOkvgSKF2caqk/y1dfq47Pdymtwzp9ikpB1C5OfAysXzBiwVJlCdajBKvBZDerV1cMvRzCKvKwRmvDmHgphQQ7WfXIGbRbmmk6opMBh3roE42KcotLFtqp0RRwLtcBRNtCdsrVsjiI1Lqz/lH+T61sGjSjQ3CHMuZYSQJZo/KrvzgQXpkaCTdbObxHqb6/+i1qaVOfEsvjoiyzTxJADvSytVtcTjijhPEV6XskJVHE1Zgl+7rATr/pDQkw6DPCNBS1+Y6fy7GstZALQXwEDN/qhQI9kWkHijT8ns+i1vGg00Mk/6J75arLhqcodWsdeG/M/moWgqQAnlZAGVtJI1OgeF5fsPpXu4kctOfuZlGjVZXQNW34aOzm8r8S0eVZitPlbhcPiR4gT/aSMz/wd8lZlzZYsje/Jr8u/YtlwjjreZrGRmG8KMOzukV3lLmMppXFMvl4bxv6YFEmIuTsOhbLTwFgh7KYNjodLj/LsqRVfwz31PgWQFTEPICV7GCvgVlPRxnofqKSjgTWI4mxDhBpVcATvaoBl1L/6WLbFvBsoAUBItWwctO2xalKxF5szhGm8lccoc5MZr8kfE0uxMgsxz4er68iCID+rsCAQM="
    private const val SERVER_ENTRY_KEY = "sHuUVTWaRyh5pZwy4UguSgkwmBe0EHtJJkoF5WrxmvA="
    private const val EXCHANGE_KEY = "DpXzloJk1Hw6aSzmKKky0xcahsEHubch81Mi6K0XMlU="
    private const val REMOTE_SERVER_LIST_URL =
        "https://s3.amazonaws.com//psiphon/web/mjr4-p23r-puwl/server_list_compressed"

    fun rungs(settings: AppSettings): List<PsiphonRung> {
        val mode = PsiphonCatalog.normalizeMode(settings.psiphonMode)
        val pool = settings.psiphonWorkerPool.coerceIn(4, 32)
        val tacticsOff = settings.psiphonDisableTactics
        val chain = chainEnabled(settings)
        return when (mode) {
            PsiphonCatalog.CDN -> listOf(
                PsiphonRung(
                    name = "CDN",
                    label = "CDN fronting",
                    timeoutSeconds = 60,
                    preferredProtocols = PsiphonCatalog.cdnProtocols,
                    hardProtocols = PsiphonCatalog.cdnProtocols,
                    candidateCount = 30,
                    workerPool = pool,
                    latencyMultiplier = 2.0,
                    disableTactics = tacticsOff,
                    cdn = true,
                ),
            )
            PsiphonCatalog.DIRECT -> listOf(directRung(pool, tacticsOff))
            PsiphonCatalog.INPROXY -> if (chain) emptyList() else listOf(inproxyRung(pool))
            else -> buildList {
                add(
                    PsiphonRung(
                        name = "A",
                        label = "CDN fronted",
                        timeoutSeconds = 60,
                        preferredProtocols = PsiphonCatalog.frontedProtocols,
                        hardProtocols = PsiphonCatalog.frontedProtocols,
                        candidateCount = 30,
                        workerPool = pool,
                        latencyMultiplier = 2.0,
                        disableTactics = tacticsOff,
                    ),
                )
                add(directRung(pool, tacticsOff))
                if (settings.psiphonInproxy && !chain) add(inproxyRung(pool))
            }
        }
    }

    private fun directRung(pool: Int, tacticsOff: Boolean) = PsiphonRung(
        name = "D",
        label = UiText.get(R.string.ui_vse_protokoly),
        timeoutSeconds = 45,
        workerPool = maxOf(pool, 16).coerceIn(4, 32),
        disableTactics = tacticsOff,
    )

    private fun inproxyRung(pool: Int) = PsiphonRung(
        name = "C",
        label = "In-proxy",
        timeoutSeconds = 75,
        workerPool = maxOf(pool, 16).coerceIn(4, 32),
        latencyMultiplier = 3.0,
        disableTactics = false,
        inproxy = true,
    )

    fun build(
        settings: AppSettings,
        socksPort: Int,
        dataDir: String,
        rung: PsiphonRung,
        regionPin: String? = null,
    ): JSONObject {
        val config = base(settings, socksPort, dataDir)
        applyRung(config, settings, rung)
        val pin = regionPin?.takeIf { it.isNotBlank() }
        if (pin != null) {
            config.put("EgressRegion", pin)
            config.put("EstablishTunnelTimeoutSeconds", REGION_PHASE_TIMEOUT_SECONDS)
            config.remove("InitialLimitTunnelProtocols")
            config.remove("InitialLimitTunnelProtocolsCandidateCount")
            config.remove("LimitTunnelProtocols")
            if (chainEnabled(settings)) config.put("LimitTunnelProtocols", JSONArray(PsiphonCatalog.chainableProtocols))
        } else {
            val region = PsiphonCatalog.normalizeRegion(settings.psiphonRegion)
            config.put("EgressRegion", if (region == PsiphonCatalog.REGION_AUTO) "" else region)
            config.put("EstablishTunnelTimeoutSeconds", rung.timeoutSeconds)
        }
        return config
    }

    const val REGION_PHASE_TIMEOUT_SECONDS = 25

    private fun base(settings: AppSettings, socksPort: Int, dataDir: String): JSONObject {
        val config = JSONObject().apply {
            put("PropagationChannelId", PROPAGATION_CHANNEL_ID)
            put("SponsorId", SPONSOR_ID)
            put("EgressRegion", "")
            put("EstablishTunnelTimeoutSeconds", 120)
            put("DataDirectory", dataDir)
            put("ClientVersion", "1")
            put("TunnelProtocol", "")
            put("RemoteServerListURL", REMOTE_SERVER_LIST_URL)
            put("RemoteServerListDownloadFilename", "$dataDir/psiphon_remote_server_list")
            put("MigrateRemoteServerListDownloadFilename", "$dataDir/remote_server_list")
            put("LocalSocksProxyPort", socksPort)
            put("RemoteServerListSignaturePublicKey", REMOTE_LIST_KEY)
            put("ServerEntrySignaturePublicKey", SERVER_ENTRY_KEY)
            put("ExchangeObfuscationKey", EXCHANGE_KEY)
            put("EmitBytesTransferred", true)
            put("EmitDiagnosticNotices", true)
            put("ConnectionWorkerPoolSize", settings.psiphonWorkerPool.coerceIn(4, 32))
        }
        val device = PsiphonCatalog.normalizeDeviceRegion(settings.psiphonDeviceRegion)
        if (device != PsiphonCatalog.DEVICE_REGION_AUTO) config.put("DeviceRegion", device)
        val dns = PsiphonCatalog.dnsServersFor(settings)
        if (dns.isNotEmpty()) {
            config.put("DNSResolverPreferredAlternateServers", JSONArray(dns))
            config.put("DNSResolverPreferAlternateServerProbability", 1.0)
            config.put("DNSResolverAttemptsPerPreferredServer", 2)
        }
        val proxy = settings.psiphonUpstreamProxy.trim()
        if (proxy.isNotEmpty()) config.put("UpstreamProxyURL", "socks5://$proxy")
        return config
    }

    private fun chainEnabled(settings: AppSettings): Boolean =
        settings.psiphonViaWarp || settings.psiphonUpstreamProxy.trim().isNotEmpty()

    private fun applyRung(config: JSONObject, settings: AppSettings, rung: PsiphonRung) {
        val chain = chainEnabled(settings)
        config.put("ConnectionWorkerPoolSize", rung.workerPool.coerceIn(4, 32))
        if (rung.preferredProtocols.isNotEmpty()) {
            val preferred = if (chain) rung.preferredProtocols.filter { it in PsiphonCatalog.chainableProtocols } else rung.preferredProtocols
            if (preferred.isNotEmpty()) {
                config.put("InitialLimitTunnelProtocols", JSONArray(preferred))
                config.put("InitialLimitTunnelProtocolsCandidateCount", rung.candidateCount ?: 10)
            }
        }
        val hard = when {
            rung.hardProtocols.isNotEmpty() ->
                if (chain) rung.hardProtocols.filter { it in PsiphonCatalog.chainableProtocols } else rung.hardProtocols
            chain -> PsiphonCatalog.chainableProtocols
            else -> emptyList()
        }
        if (hard.isNotEmpty()) config.put("LimitTunnelProtocols", JSONArray(hard))
        if (rung.latencyMultiplier > 1.0) config.put("NetworkLatencyMultiplier", rung.latencyMultiplier)
        if (rung.disableTactics && !chain) {
            config.put("DisableTactics", true)
            config.put("InproxyEnabled", false)
            config.put("InproxyAllowClient", false)
        } else if (!rung.inproxy) {
            config.put("InproxyEnabled", false)
            config.put("InproxyAllowClient", false)
        } else {
            config.put("InproxyEnabled", true)
            config.put("InproxyAllowClient", true)
            config.put("InproxySkipAwaitFullyConnected", true)
        }
        if (rung.cdn || PsiphonCatalog.normalizeMode(settings.psiphonMode) == PsiphonCatalog.CDN) {
            PsiphonCdn.apply(config, settings)
        }
    }
}
