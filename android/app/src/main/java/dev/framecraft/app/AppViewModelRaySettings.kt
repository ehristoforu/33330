package dev.framecraft.app

import dev.framecraft.app.xray.RayConfig
import dev.framecraft.app.xray.RaySubMeta
import dev.framecraft.app.xray.RayTuning
import dev.framecraft.app.xray.XrayCatalog
import dev.framecraft.app.xray.XrayScheduler

internal fun AppViewModel.setXrayModeImpl(mode: String) = updateSettings { it.copy(xrayMode = XrayCatalog.normalizeMode(mode)) }
internal fun AppViewModel.setXrayYandexProxyImpl(enabled: Boolean) = updateSettings { it.copy(xrayYandexProxy = enabled) }
internal fun AppViewModel.setXrayAutoUpdateImpl(enabled: Boolean) {
    val allowed = enabled && !XrayScheduler.FROZEN
    updateSettings { it.copy(xrayAutoUpdate = allowed) }
    val settings = _cfg.value.settings
    val active = settings.xrayAutoUpdate && (settings.netMode == "ray" || settings.netMode == "xray")
    XrayScheduler.applyAutoUpdate(getApplication(), active)
}
internal fun AppViewModel.setRayUserModeImpl(mode: String) = updateSettings { it.copy(rayUserMode = RayConfig.normalizeUserMode(mode)) }
internal fun AppViewModel.setRayEngineImpl(engine: String) = updateSettings { it.copy(rayEngine = RayConfig.normalizeEngine(engine)) }
internal fun AppViewModel.setRayProtectionImpl(protection: String) = updateSettings { it.copy(rayProtection = RayConfig.normalizeProtection(protection)) }
internal fun AppViewModel.setRayWarpTransportImpl(transport: String) = updateSettings { it.copy(rayWarpTransport = RayConfig.normalizeWarpTransport(transport)) }
internal fun AppViewModel.setRayBalancerImpl(balancer: String) = updateSettings { it.copy(rayBalancer = RayConfig.normalizeBalancer(balancer)) }
internal fun AppViewModel.setRaySelectedNodeImpl(fingerprint: String) = updateSettings { it.copy(raySelectedNode = fingerprint.trim()) }
internal fun AppViewModel.setRayCdnRotateImpl(enabled: Boolean) = updateSettings { it.copy(rayCdnRotate = enabled) }
internal fun AppViewModel.setRayTlsFragmentImpl(enabled: Boolean) = updateSettings { it.copy(rayTlsFragment = enabled) }
internal fun AppViewModel.setRayBlockQuicImpl(enabled: Boolean) = updateSettings { it.copy(rayBlockQuic = enabled) }
internal fun AppViewModel.setRayCdnEdgesImpl(raw: String) = updateSettings { it.copy(rayCdnEdges = raw.trim().take(1024)) }
internal fun AppViewModel.setRayAutoExpectedImpl(value: Int) = updateSettings { it.copy(rayAutoExpected = RayConfig.normalizeAutoExpected(value)) }
internal fun AppViewModel.setRayAutoToleranceImpl(value: Int) = updateSettings { it.copy(rayAutoTolerance = RayConfig.normalizeAutoTolerance(value)) }
internal fun AppViewModel.setRayAutoIntervalImpl(value: Int) = updateSettings { it.copy(rayAutoIntervalSec = RayConfig.normalizeAutoInterval(value)) }
internal fun AppViewModel.setRayUserAgentImpl(raw: String) = updateSettings { it.copy(rayUserAgent = raw.trim().take(256)) }
internal fun AppViewModel.setRayHwidImpl(enabled: Boolean) {
    val current = _cfg.value.settings
    val id = if (current.rayHwidId.isBlank()) RaySubMeta.randomHwid() else current.rayHwidId
    updateSettings { it.copy(rayHwid = enabled, rayHwidId = id) }
}
internal fun AppViewModel.setRayHwidIdImpl(raw: String) = updateSettings { it.copy(rayHwidId = raw.trim().take(256)) }
internal fun AppViewModel.regenerateRayHwidImpl() = updateSettings { it.copy(rayHwidId = RaySubMeta.randomHwid()) }
internal fun AppViewModel.setRayFilterIncludeImpl(raw: String) = updateSettings { it.copy(rayFilterInclude = raw.trim().take(2048)) }
internal fun AppViewModel.setRayFilterExcludeImpl(raw: String) = updateSettings { it.copy(rayFilterExclude = raw.trim().take(2048)) }
internal fun AppViewModel.setRayFilterProtocolsImpl(raw: String) = updateSettings { it.copy(rayFilterProtocols = raw.trim().take(512)) }
internal fun AppViewModel.setRayDropInsecureImpl(enabled: Boolean) = updateSettings { it.copy(rayDropInsecure = enabled) }
internal fun AppViewModel.setRayRemoteDnsImpl(raw: String) = updateSettings { it.copy(rayRemoteDns = raw.trim().take(256)) }
internal fun AppViewModel.setRayRouteRulesImpl(raw: String) = updateSettings { it.copy(rayRouteRules = raw.trim().take(8192)) }
internal fun AppViewModel.setRayMuxImpl(raw: String) = updateSettings { it.copy(rayMux = RayTuning.normalizeMux(raw)) }
internal fun AppViewModel.setRayMuxCountImpl(raw: Int) = updateSettings { it.copy(rayMuxCount = RayTuning.normalizeMuxCount(raw)) }
internal fun AppViewModel.setRaySniffImpl(enabled: Boolean) = updateSettings { it.copy(raySniff = enabled) }
internal fun AppViewModel.setRayFakeDnsImpl(enabled: Boolean) = updateSettings { it.copy(rayFakeDns = enabled) }
internal fun AppViewModel.setRayAutoStrategyImpl(raw: String) = updateSettings { it.copy(rayAutoStrategy = RayTuning.normalizeAutoStrategy(raw)) }
internal fun AppViewModel.setRayAutoTiersImpl(raw: String) = updateSettings { it.copy(rayAutoTiers = RayTuning.normalizeAutoTiers(raw)) }
internal fun AppViewModel.setRayAutoBalanceImpl(enabled: Boolean) = updateSettings { it.copy(rayAutoBalance = enabled) }
internal fun AppViewModel.setRayAutoBalanceModeImpl(raw: String) = updateSettings { it.copy(rayAutoBalanceMode = RayTuning.normalizeAutoBalanceMode(raw)) }
internal fun AppViewModel.setRayAutoMaxRttMsImpl(raw: Int) = updateSettings { it.copy(rayAutoMaxRttMs = RayTuning.normalizeAutoMaxRtt(raw)) }
internal fun AppViewModel.setRayAutoPinnedNodeImpl(raw: String) = updateSettings { it.copy(rayAutoPinnedNode = RayTuning.normalizePin(raw)) }
internal fun AppViewModel.setRayAutoConnectivityUrlImpl(raw: String) = updateSettings { it.copy(rayAutoConnectivityUrl = RayTuning.normalizeConnectivityUrl(raw)) }
internal fun AppViewModel.setRayAutoStallCheckImpl(enabled: Boolean) = updateSettings { it.copy(rayAutoStallCheck = enabled) }

internal fun AppViewModel.setTorTransportImpl(v: String) = updateSettings { it.copy(torTransport = v) }
internal fun AppViewModel.setTorBridgesImpl(v: String) = updateSettings { it.copy(torBridges = v) }
internal fun AppViewModel.setTorExitImpl(v: String) = updateSettings { it.copy(torExit = v.trim().lowercase()) }
internal fun AppViewModel.setHapticsImpl(enabled: Boolean) = updateSettings { it.copy(hapticsEnabled = enabled) }
internal fun AppViewModel.setTorCustomBridgeSetImpl(id: String) {
    _cfg.value = store.setCustomBridgeSet(id)
}
