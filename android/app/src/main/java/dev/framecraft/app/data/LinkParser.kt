package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object LinkParser {

    fun parseMany(rawIn: String, passphrase: String = ""): List<Profile> {
        val text = rawIn.trim()
        if (text.isEmpty()) throw IllegalArgumentException("empty input")
        if (text.startsWith("{")) {
            val obj = JSONObject(text)
            if (obj.has("profiles")) {
                val arr = obj.getJSONArray("profiles")
                return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { Profile.fromJson(it) } }
            }
            return listOf(fromJson(obj))
        }
        if (text.startsWith("[")) {
            val arr = JSONArray(text)
            return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { Profile.fromJson(it) } }
        }
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.size > 1) {
            val parsed = lines.mapNotNull { line -> runCatching { parse(line, passphrase) }.getOrNull() }
            if (parsed.isNotEmpty()) return parsed
        }
        return listOf(parse(text, passphrase))
    }

    fun parse(rawIn: String, passphrase: String = ""): Profile =
        parseInternal(rawIn, passphrase, SlipnetCrypto.configuredKey())

    internal fun parse(rawIn: String, slipnetKey: ByteArray?): Profile =
        parseInternal(rawIn, "", slipnetKey)

    private fun parseInternal(rawIn: String, passphrase: String, slipnetKey: ByteArray?): Profile {
        val raw = rawIn.trim().removePrefix("﻿").trim()
        val low = raw.lowercase()
        return when {
            low.startsWith("openflux://import") -> fromOpenFluxKey(raw)
            low.startsWith("openflux://") -> fromOpenFlux(raw)
            low.startsWith("olcrtc://") -> fromOlcrtc(raw)
            low.startsWith("mrtt://") -> fromMrtt(raw)
            low.startsWith("csqtt://") -> fromCsqtt(raw)
            low.startsWith("wdtt://") || low.startsWith("qwdtt:") || low.startsWith("qwdtt://") -> fromQwdtt(raw)
            low.startsWith("freeturn://") -> fromFreeturn(raw)
            low.startsWith("dnst://") || low.startsWith("dnstt://") || low.startsWith("vaydns://") || low.startsWith("slipstream://") -> fromDnst(raw)
            low.startsWith("slipnet://") -> fromSlipnet(raw)
            low.startsWith("slipnet-enc://") -> fromSlipnetEnc(raw, slipnetKey)
            low.startsWith("whitedns://") -> fromWhiteDns(raw, "")
            low.startsWith("masterdns://") -> fromWhiteDns(raw, "masterdns")
            low.startsWith("dns://") -> fromWhiteDns(raw, "masterdns")
            low.startsWith("stormdns://") -> fromWhiteDns(raw, "stormdns")
            low.startsWith("cottendns://") -> fromWhiteDns(raw, "cottendns")
            low.startsWith("soar://") -> fromWhiteDns(raw, "soar")
            low.startsWith("sstp://") -> fromSstp(raw)
            low.startsWith("aivpn://") -> fromAivpn(raw)
            low.startsWith("tots://") -> fromTots(raw)
            low.startsWith("jorey://") -> fromJorey(raw)
            low.startsWith("telemost://") -> Profile(
                name = "Telemost",
                carrier = "telemost",
                room = Room(url = raw.substringAfter("://").let { if (it.startsWith("http")) it else "https://telemost.yandex.ru/j/$it" }),
                protocol = "turn",
                method = "turn",
            )
            low.startsWith("max://") || low.startsWith("oneme://") -> Profile(
                name = "MAX",
                provider = "max",
                authMode = "account",
                invite = raw.substringAfter("://"),
                protocol = "turn",
                method = "turn",
            )
            low.contains("vk.com/call/join/") || low.contains("vk.ru/call/join/") ->
                Profile(name = "VK", provider = "vk", invite = raw, protocol = "turn", method = "turn")
            low.contains("ok.ru/joincall/") ->
                Profile(name = "OK", provider = "ok", authMode = "guest", invite = raw, protocol = "turn", method = "turn")
            low.contains("max.ru/") || low.contains("oneme.ru/") -> Profile(
                name = "MAX",
                provider = "max",
                authMode = "account",
                invite = raw,
                protocol = "turn",
                method = "turn",
            )
            low.contains("meet.jit.si/") || low.contains("8x8.vc/") -> Profile(
                name = "Jitsi",
                provider = "jitsi",
                authMode = "room",
                invite = raw,
                jitsiRoom = raw.substringAfter("://").substringAfter("/"),
                protocol = "turn",
                method = "turn",
            )
            low.contains("telemost.yandex") -> Profile(
                name = "Telemost",
                carrier = "telemost",
                room = Room(url = raw),
                protocol = "turn",
                method = "turn",
            )
            else -> throw IllegalArgumentException("unsupported link")
        }
    }

    private fun fromJson(o: JSONObject): Profile = Profile.fromJson(o)
}
