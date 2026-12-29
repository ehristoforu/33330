package dev.framecraft.app.base

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference

interface ProtectSocketCallback : Callback {
    fun invoke(fd: Int): Int
}

interface EngineLogCallback : Callback {
    fun invoke(level: Int, message: Pointer?, userData: Pointer?)
}

interface MirrlyLibrary : Library {
    fun StartProxy(host: String, port: Int, dcIps: String, secret: String, verbose: Int): Int
    fun StartSocks5Proxy(host: String, port: Int, verbose: Int): Int
    fun StopProxy(): Int
    fun StopMtprotoProxy(): Int
    fun StopSocks5Proxy(): Int
    fun GetMtprotoListenPort(): Int
    fun GetSocks5ListenPort(): Int
    fun ResetNetworkSockets()
    fun SoftHandoverReconnect()
    fun SuspendNetworkSockets()
    fun EmergencyKillAllSockets()
    fun WarmupWsPool()
    fun OnScreenWakeup()
    fun SetPoolSize(size: Int): Int
    fun SetMtprotoStandbyPerActiveSlot(size: Int): Int
    fun SetRuntimeWorkerThreads(threads: Int)
    fun SetMaxSocketBufferCeiling(bytes: Int)
    fun SetTcpNoDelay(enabled: Int)
    fun SetCfProxyCacheDir(dir: String)
    fun SetCfProxyConfig(enabled: Int, userDomain: String)
    fun SetTlsEnabled(enabled: Int)
    fun IsTlsEnabled(): Int
    fun SetTlsClientHelloSplitEnabled(enabled: Int)
    fun IsTlsClientHelloSplitEnabled(): Int
    fun SetTlsRecordPaddingEnabled(enabled: Int)
    fun IsTlsRecordPaddingEnabled(): Int
    fun SetTlsSplitAllDomainsEnabled(enabled: Int)
    fun IsTlsSplitAllDomainsEnabled(): Int
    fun SetTlsSplitOptions(mode: String, delayMs: Int, recordFragment: Int)
    fun SetTlsFingerprintProfile(profile: String): Int
    fun GetTlsFingerprintProfile(): Pointer?
    fun SetWsHttpFallbackEnabled(enabled: Int)
    fun IsWsHttpFallbackEnabled(): Int
    fun SetSecret(secret: String): Int
    fun GetSecretWithPrefix(): Pointer?
    fun SetSocks5Auth(username: String, password: String)
    fun SetSocks5SafeMediaHandshakeEnabled(enabled: Int)
    fun IsSocks5SafeMediaHandshakeEnabled(): Int
    fun SetSocks5Optimistic(enabled: Int)
    fun IsSocks5Optimistic(): Int
    fun SetSocks5UplinkMode(mode: Int)
    fun GetSocks5UplinkMode(): Int
    fun PromoteCfproxyDomainForDc(dcId: Int, isMedia: Int, domain: String): Int
    fun SetFlowsealPerDcEnabled(enabled: Int)
    fun IsFlowsealPerDcEnabled(): Int
    fun SetFlowsealDcDomain(dcId: Int, isMedia: Int, domain: String): Int
    fun SetFlowsealDcDomainsJson(json: String): Int
    fun ClearFlowsealDcDomains()
    fun GetFlowsealDcConfigJson(): Pointer?
    fun SetMediaGatewayMode(mode: Int)
    fun GetMediaGatewayMode(): Int
    fun SetMediaCdnStripeEnabled(enabled: Int)
    fun IsMediaCdnStripeEnabled(): Int
    fun SetDialThrottlingEnabled(enabled: Int)
    fun IsDialThrottlingEnabled(): Int
    fun SetIpv6OnlyNetwork(isIpv6Only: Int)
    fun SetNetworkProfile(isMobile: Int)
    fun SetNetworkProfileJson(json: String): Int
    fun GetNetworkProfileJson(): Pointer?
    fun SetNetworkGeneration(gen: Long)
    fun SetSocketBufferSizes(recvSize: Int, sendSize: Int): Int
    fun GetSocketBufferStatusJson(): Pointer?
    fun GetLastOsSocketBufferSizes(recvOut: IntByReference, sendOut: IntByReference): Int
    fun GetTransportPoolStatusJson(): Pointer?
    fun GetWarmPoolStatusJson(): Pointer?
    fun SetScreenState(screenOn: Int, powerSaveMode: Int)
    fun SetBatteryQoSLevel(level: Int)
    fun GetBatteryQoSLevel(): Int
    fun SetDevicePowerTelemetry(
        thermalStatus: Int,
        tempTenthsC: Int,
        currentMa: Int,
        heatRateTenthsPerMin: Int,
        isCharging: Int,
    )
    fun SetDohMode(mode: String)
    fun GetDohMode(): Pointer?
    fun SetTcpMss(mssBytes: Int)
    fun GetTcpMss(): Int
    fun SetZombiePoolMaxAgeSecs(maxAgeSecs: Int)
    fun SetAutoPilotEnabled(enabled: Int)
    fun IsAutoPilotEnabled(): Int
    fun SetAutoPilotMode(mode: Int)
    fun GetAutoPilotMode(): Int
    fun ApplyEngineSettingsJson(json: String): Int
    fun GetEngineSettingsJson(): Pointer?
    fun GetEngineSettingsSchemaJson(): Pointer?
    fun StartAutoCalibration(networkKey: String, localMode: String, forceRecalibrate: Int, timeoutMs: Int): Int
    fun CancelAutoCalibration()
    fun GetAutoCalibrationStatusJson(): Pointer?
    fun ResetAutoCalibrationCache()
    fun SetProtectSocketCallback(cb: ProtectSocketCallback?)
    fun SetLogCallback(cb: EngineLogCallback?, userData: Pointer?)
    fun PingHost(host: String, port: Int, timeoutMs: Int): Pointer?
    fun PingWorker(domain: String, timeoutMs: Int): Pointer?
    fun ProbeTransportHealth(mode: Int, domain: String, timeoutMs: Int): Pointer?
    fun GetStats(): Pointer?
    fun GetStatsJson(): Pointer?
    fun GetUsefulRxSliJson(): Pointer?
    fun GetDomainBalancerStatusJson(): Pointer?
    fun GetDialBudgetStatsJson(): Pointer?
    fun GetNodeIndependenceStatusJson(): Pointer?
    fun GetTlsObservabilityStatusJson(): Pointer?
    fun GetLastStartError(): Pointer?
    fun FreeString(pointer: Pointer)
}
