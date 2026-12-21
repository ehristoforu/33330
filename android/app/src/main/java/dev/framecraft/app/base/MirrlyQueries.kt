package dev.framecraft.app.base

import com.sun.jna.ptr.IntByReference

object MirrlyQueries {
    fun statsJson(): String = MirrlyEngine.readString { it.GetStatsJson() }
    fun usefulRxSliJson(): String = MirrlyEngine.readString { it.GetUsefulRxSliJson() }
    fun domainBalancerJson(): String = MirrlyEngine.readString { it.GetDomainBalancerStatusJson() }
    fun dialBudgetJson(): String = MirrlyEngine.readString { it.GetDialBudgetStatsJson() }
    fun nodeIndependenceJson(): String = MirrlyEngine.readString { it.GetNodeIndependenceStatusJson() }
    fun tlsObservabilityJson(): String = MirrlyEngine.readString { it.GetTlsObservabilityStatusJson() }
    fun flowsealDcConfigJson(): String = MirrlyEngine.readString { it.GetFlowsealDcConfigJson() }
    fun networkProfileJson(): String = MirrlyEngine.readString { it.GetNetworkProfileJson() }
    fun transportPoolJson(): String = MirrlyEngine.readString { it.GetTransportPoolStatusJson() }
    fun warmPoolJson(): String = MirrlyEngine.readString { it.GetWarmPoolStatusJson() }
    fun socketBufferJson(): String = MirrlyEngine.readString { it.GetSocketBufferStatusJson() }
    fun dohMode(): String = MirrlyEngine.readString { it.GetDohMode() }.ifBlank { "auto" }
    fun fingerprint(): String = MirrlyEngine.readString { it.GetTlsFingerprintProfile() }
    fun engineSettingsJson(): String = MirrlyEngine.readString { it.GetEngineSettingsJson() }
    fun engineSettingsSchemaJson(): String = MirrlyEngine.readString { it.GetEngineSettingsSchemaJson() }
    fun autoCalibrationStatusJson(): String = MirrlyEngine.readString { it.GetAutoCalibrationStatusJson() }

    fun listenPorts(): Pair<Int, Int> {
        val library = MirrlyEngine.lib ?: return 0 to 0
        val mt = runCatching { library.GetMtprotoListenPort() }.getOrDefault(0)
        val socks = runCatching { library.GetSocks5ListenPort() }.getOrDefault(0)
        return mt.coerceAtLeast(0) to socks.coerceAtLeast(0)
    }

    fun tcpMss(): Int = runCatching { MirrlyEngine.lib?.GetTcpMss() ?: 0 }.getOrDefault(0)

    fun batteryQosLevel(): Int = runCatching { MirrlyEngine.lib?.GetBatteryQoSLevel() ?: 0 }.getOrDefault(0)

    fun autoPilotEnabled(): Boolean =
        runCatching { (MirrlyEngine.lib?.IsAutoPilotEnabled() ?: 0) != 0 }.getOrDefault(false)

    fun tlsEnabled(): Boolean =
        runCatching { (MirrlyEngine.lib?.IsTlsEnabled() ?: 0) != 0 }.getOrDefault(false)

    fun lastOsSocketBufferSizes(): Pair<Int, Int>? {
        val library = MirrlyEngine.lib ?: return null
        val recv = IntByReference(0)
        val send = IntByReference(0)
        val code = runCatching { library.GetLastOsSocketBufferSizes(recv, send) }.getOrDefault(-1)
        return if (code == 0) recv.value to send.value else null
    }

    fun probeTransportHealth(mode: Int, domain: String = "", timeoutMs: Int = 2500): String =
        MirrlyEngine.readString { it.ProbeTransportHealth(mode, domain, timeoutMs.coerceIn(500, 15_000)) }

    fun pingHost(host: String, port: Int = 443, timeoutMs: Int = 2500): String =
        MirrlyEngine.readString { it.PingHost(host, port, timeoutMs.coerceIn(300, 10_000)) }

    fun pingWorker(domain: String, timeoutMs: Int = 5000): String =
        MirrlyEngine.readString { it.PingWorker(domain, timeoutMs.coerceIn(500, 15_000)) }

    fun promoteAnycastDomain(dcId: Int, isMedia: Boolean, domain: String): Boolean =
        runCatching {
            MirrlyEngine.lib?.PromoteCfproxyDomainForDc(dcId, if (isMedia) 1 else 0, domain) == 1
        }.getOrDefault(false)

    fun setFlowsealDcDomainsJson(json: String): Boolean =
        runCatching { (MirrlyEngine.lib?.SetFlowsealDcDomainsJson(json) ?: 0) != 0 }.getOrDefault(false)

    fun clearFlowsealDcDomains() {
        runCatching { MirrlyEngine.lib?.ClearFlowsealDcDomains() }
    }

    fun applyEngineSettingsJson(json: String): Boolean =
        runCatching { MirrlyEngine.lib?.ApplyEngineSettingsJson(json) == 0 }.getOrDefault(false)

    fun startAutoCalibration(networkKey: String, localMode: String, force: Boolean, timeoutMs: Int = 45_000): Int =
        runCatching {
            MirrlyEngine.lib?.StartAutoCalibration(
                networkKey,
                localMode,
                if (force) 1 else 0,
                timeoutMs.coerceIn(5_000, 120_000),
            ) ?: -1
        }.getOrDefault(-1)

    fun cancelAutoCalibration() {
        runCatching { MirrlyEngine.lib?.CancelAutoCalibration() }
    }

    fun resetAutoCalibrationCache() {
        runCatching { MirrlyEngine.lib?.ResetAutoCalibrationCache() }
    }

    fun diagnosticSummary(): String {
        val parts = ArrayList<String>()
        val (mt, socks) = listenPorts()
        if (mt > 0) parts += "MTProto :$mt"
        if (socks > 0) parts += "SOCKS5 :$socks"
        val doh = dohMode()
        if (doh.isNotBlank()) parts += "DoH $doh"
        val qos = batteryQosLevel()
        parts += "QoS $qos"
        lastOsSocketBufferSizes()?.let { (recv, send) ->
            parts += "OS buf ${recv / 1024}K/${send / 1024}K"
        }
        return parts.joinToString(" · ")
    }
}
