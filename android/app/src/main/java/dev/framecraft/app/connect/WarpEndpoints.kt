package dev.framecraft.app.connect

import android.content.Context
import kotlin.random.Random

object WarpEndpoints {
    private const val DEFAULT_SCAN_COUNT = 56

    private val ltePorts = listOf(2408, 500, 4500, 1701, 854, 894, 7156, 859, 908, 1180)

    private val allPorts = listOf(
        500, 854, 859, 864, 878, 880, 890, 891, 894, 903,
        908, 928, 934, 939, 942, 943, 945, 946, 955, 968,
        987, 988, 1002, 1010, 1014, 1018, 1070, 1074, 1180, 1387,
        1701, 1843, 2371, 2408, 2506, 3138, 3476, 3581, 3854, 4177,
        4198, 4233, 4500, 5279, 5956, 7103, 7152, 7156, 7281, 7559,
        8319, 8742, 8854, 8886,
    )

    private val primaryPrefixes = listOf(
        "188.114.96.",
        "188.114.97.",
        "188.114.98.",
        "188.114.99.",
        "162.159.192.",
        "162.159.193.",
        "162.159.195.",
        "162.159.204.",
    )

    private val extendedPrefixes = listOf(
        "8.39.125.",
        "8.39.204.",
        "8.39.214.",
        "8.47.69.",
        "8.6.112.",
        "8.34.70.",
        "8.34.146.",
        "8.35.211.",
    )

    private val staticIps = listOf("8.39.125.125", "8.6.112.112")

    fun load(context: Context): List<String> = ModeSecrets.loadWarpEndpoints(context)

    fun merge(context: Context, endpoints: List<String>): List<String> =
        ModeSecrets.mergeWarpEndpoints(context, endpoints.map { it.trim() }.filter(::valid))

    fun clear(context: Context) = ModeSecrets.clearWarpEndpoints(context)

    fun valid(raw: String): Boolean {
        val endpoint = raw.trim()
        if (endpoint.isEmpty() || endpoint.any { it.isWhitespace() }) return false
        val sep = endpoint.lastIndexOf(':')
        if (sep <= 0 || sep >= endpoint.length - 1) return false
        val port = endpoint.substring(sep + 1).toIntOrNull() ?: return false
        if (port !in 1..65535) return false
        val host = endpoint.substring(0, sep).removeSurrounding("[", "]")
        if (host.isEmpty()) return false
        return !host.contains(':') || endpoint.startsWith("[")
    }

    fun scanCandidates(
        context: Context,
        count: Int = DEFAULT_SCAN_COUNT,
        random: Random = Random.Default,
    ): List<String> {
        val target = count.coerceIn(8, 160)
        val result = LinkedHashSet<String>()
        load(context).take(8).filterTo(result, ::valid)
        BaseModeCatalog.verifiedEndpoints.forEach { result += it }
        val primary = primaryPrefixes + staticIps
        val extended = extendedPrefixes + staticIps
        var attempts = 0
        val maxAttempts = target * 10
        while (result.size < target && attempts < maxAttempts) {
            attempts++
            val usePrimary = attempts % 4 != 0
            val prefix = if (usePrimary) primary.random(random) else extended.random(random)
            val ip = if (prefix.endsWith(".")) "$prefix${random.nextInt(1, 255)}" else prefix
            val port = if (attempts % 3 != 0) ltePorts.random(random) else allPorts.random(random)
            result += "$ip:$port"
        }
        return result.toList()
    }
}
