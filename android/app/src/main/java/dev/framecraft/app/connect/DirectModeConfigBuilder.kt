package dev.framecraft.app.connect

import dev.framecraft.app.data.AppSettings
import org.json.JSONArray
import org.json.JSONObject

object DirectModeConfigBuilder {
    fun build(identity: WarpIdentity, custom: ParsedVpnConfig?, settings: AppSettings, mode: String): JSONObject {
        val awgEnabled = mode == BaseModeCatalog.AWG
        val endpoint = when {
            custom != null && mode == BaseModeCatalog.AWG -> custom.endpoint
            else -> BaseModeCatalog.directEndpointFor(settings)
        }
        if (custom != null && mode == BaseModeCatalog.AWG) {
            val awg = custom.awg
            return JSONObject()
                .put("endpoint", endpoint)
                .put("privateKey", custom.privateKey)
                .put("peerPublicKey", custom.peerPublicKey)
                .put("presharedKey", custom.presharedKey)
                .put("reserved", JSONArray(custom.reserved))
                .put("addressV4", custom.addressV4)
                .put("addressV6", if (settings.warpIpv4Only) "" else custom.addressV6)
                .put("mtu", custom.mtu)
                .put("awg", awgJson(awg))
        }
        val junk = if (awgEnabled) BaseModeCatalog.junkFor(settings.awgJunkPreset) else AwgJunk(0, 0, 0)
        val i1 = if (awgEnabled) {
            when (settings.awgI1Preset) {
                "auto" -> BaseModeCatalog.i1For("compact")
                "off" -> ""
                else -> BaseModeCatalog.i1For(settings.awgI1Preset)
            }
        } else {
            ""
        }
        val i2 = if (awgEnabled && settings.awgI1Preset != "auto" && settings.awgI1Preset != "off") {
            BaseModeCatalog.i2For(settings.awgI1Preset)
        } else if (awgEnabled && settings.awgI1Preset == "auto") {
            BaseModeCatalog.i2For("compact")
        } else {
            ""
        }
        val awg = if (awgEnabled) {
            AwgParams(
                jc = junk.jc,
                jmin = junk.jmin,
                jmax = junk.jmax,
                s1 = if (junk.jc > 0) 16 else 0,
                s2 = if (junk.jc > 0) 16 else 0,
                h1 = 1L,
                h2 = 2L,
                h3 = 3L,
                h4 = 4L,
                i1 = i1,
                i2 = i2,
            )
        } else {
            AwgParams(h1 = 1L, h2 = 2L, h3 = 3L, h4 = 4L)
        }
        return JSONObject()
            .put("endpoint", endpoint)
            .put("privateKey", identity.privateKey)
            .put("peerPublicKey", identity.peerPublicKey)
            .put("presharedKey", "")
            .put("reserved", JSONArray(identity.reserved))
            .put("addressV4", identity.addressV4)
            .put("addressV6", if (settings.warpIpv4Only) "" else identity.addressV6)
            .put("mtu", 1280)
            .put("awg", awgJson(awg))
    }

    private fun awgJson(awg: AwgParams): JSONObject = JSONObject()
        .put("jc", awg.jc)
        .put("jmin", awg.jmin)
        .put("jmax", awg.jmax)
        .put("s1", awg.s1)
        .put("s2", awg.s2)
        .put("s3", awg.s3)
        .put("s4", awg.s4)
        .put("h1", awg.h1)
        .put("h2", awg.h2)
        .put("h3", awg.h3)
        .put("h4", awg.h4)
        .put("i1", awg.i1)
        .put("i2", awg.i2)
        .put("i3", awg.i3)
        .put("i4", awg.i4)
        .put("i5", awg.i5)
}
