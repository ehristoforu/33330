package dev.framecraft.app.connect

import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject

object PsiphonCdn {
    private const val FASTLY_VERIFY =
        "www.python.org,pypi.org,fastly.com,www.fastly.com,developer.fastly.com," +
            "githubassets.com,github.com,github.io,githubusercontent.com"

    private val fastlyVerify = FASTLY_VERIFY.split(",")

    fun apply(config: JSONObject, settings: AppSettings) {
        val customSni = PsiphonCatalog.parseCdnSni(settings.psiphonCdnSni)
        val edgeSni = customSni.firstOrNull().orEmpty()
        val overrides = JSONArray()
        val dialAddresses = HashSet<String>()

        overrides.put(
            override(
                id = "fastly-provider",
                matchProvider = listOf("(?i)fastly"),
                matchDial = null,
                dialAddress = "pypi.org",
                sni = "pypi.org",
                verifyNames = fastlyVerify,
                alpn = listOf("h2", "http/1.1"),
            ),
        )
        overrides.put(
            override(
                id = "fastly-address",
                matchProvider = null,
                matchDial = listOf("(?i)(fastly|pypi|python|github)"),
                dialAddress = "pypi.org",
                sni = "pypi.org",
                verifyNames = fastlyVerify,
                alpn = listOf("h2", "http/1.1"),
            ),
        )

        val userEdges = PsiphonCatalog.parseCdnIps(settings.psiphonCdnEdges)
        val allEdges = userEdges + PsiphonCatalog.cdnEdgeIps
        allEdges.forEachIndexed { index, ip ->
            if (dialAddresses.add(ip)) {
                overrides.put(
                    edgeOverride(
                        id = if (index < userEdges.size) "user-edge-$index" else "edge-$index",
                        ipAddress = ip,
                        customSni = edgeSni,
                    ),
                )
            }
        }
        config.put("FrontedMeekDialOverrides", overrides)
        config.put("FrontedMeekDialOverridesProbability", 1.0)
        config.put("FrontedMeekCDNScanUseBuiltInSpec", true)
        if (userEdges.isNotEmpty()) {
            val spec = JSONObject().put("IPCandidates", JSONArray(userEdges))
            if (customSni.isNotEmpty()) spec.put("SNIServerNames", JSONArray(customSni))
            config.put("FrontedMeekCDNScanSpec", spec)
        }
    }

    private fun override(
        id: String,
        matchProvider: List<String>?,
        matchDial: List<String>?,
        dialAddress: String,
        sni: String,
        verifyNames: List<String>,
        alpn: List<String>,
    ): JSONObject = JSONObject().apply {
        put("OverrideID", id)
        if (matchProvider != null) put("MatchFrontingProviderIDRegexes", JSONArray(matchProvider))
        if (matchDial != null) put("MatchDialAddressRegexes", JSONArray(matchDial))
        put("DialAddresses", JSONArray(listOf(dialAddress)))
        put("SNIServerName", sni)
        put("VerifyServerNames", JSONArray(verifyNames))
        put("ALPNProtocols", JSONArray(alpn))
        put("TLSProfile", "Chrome-83")
    }

    private fun edgeOverride(id: String, ipAddress: String, customSni: String): JSONObject {
        val sni = customSni.ifEmpty { ipAddress }
        val verify = LinkedHashSet<String>()
        verify.add(sni)
        verify.add(ipAddress)
        verify.addAll(PsiphonCatalog.cdnVerifyNames)
        return override(
            id = id,
            matchProvider = null,
            matchDial = listOf(".*"),
            dialAddress = ipAddress,
            sni = sni,
            verifyNames = verify.toList(),
            alpn = listOf("http/1.1"),
        )
    }
}
