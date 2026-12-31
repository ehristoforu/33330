package dev.framecraft.app.xray

import android.os.Build
import dev.framecraft.app.data.AppSettings
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.net.URI
import java.util.Base64
import java.util.concurrent.TimeUnit

data class XrayFetchRequest(
    val url: String,
    val userAgent: String = "",
    val hwid: String = "",
    val etag: String = "",
    val lastModified: String = "",
)

interface XrayFetcher {
    fun fetch(url: String): XrayFetchResult?

    fun fetch(request: XrayFetchRequest): XrayFetchResult? = fetch(request.url)
}

internal fun rayFetchRequest(sub: RaySubscription, settings: AppSettings): XrayFetchRequest {
    val base = settings.rayHwidId.trim().ifBlank { "framecraft" }
    val hwid = if (settings.rayHwid) RaySubMeta.hwidForHost(base, RayConfig.hostOf(sub.url)) else ""
    return XrayFetchRequest(
        url = sub.url,
        userAgent = settings.rayUserAgent.trim(),
        hwid = hwid,
        etag = sub.etag,
        lastModified = sub.lastModified,
    )
}

object HttpXrayFetcher : XrayFetcher {
    private const val MAX_BODY_BYTES = 16 * 1024 * 1024
    private const val MAX_ATTEMPTS = 3
    private const val DEFAULT_UA = "FrameCraft/Ray"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    override fun fetch(url: String): XrayFetchResult? = fetch(XrayFetchRequest(url))

    override fun fetch(request: XrayFetchRequest): XrayFetchResult? {
        val prepared = prepareUrl(request.url) ?: return null
        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            if (attempt > 0) {
                val pause = minOf(2_000L, 700L * attempt)
                runCatching { Thread.sleep(pause) }
                if (Thread.currentThread().isInterrupted) return null
            }
            attempt++
            val outcome = runCatching { execute(prepared, request) }
            if (outcome.isSuccess) {
                val result = outcome.getOrNull()
                if (result != null) return improveWithFallbackUa(prepared, request, result)
            } else if (outcome.exceptionOrNull() is FatalFetch) {
                return null
            }
        }
        return null
    }

    private class FatalFetch : RuntimeException()

    private val fallbackUas = listOf("Happ/3.6.0", "mihomo/1.19.12", "v2rayNG/1.10.16")

    private fun parsedCount(result: XrayFetchResult): Int =
        runCatching { XrayLinks.parseSubscription(result.body).size }.getOrDefault(0)

    private fun improveWithFallbackUa(prepared: PreparedUrl, request: XrayFetchRequest, first: XrayFetchResult): XrayFetchResult {
        if (first.notModified || request.userAgent.isNotBlank() || parsedCount(first) > 0) return first
        for (ua in fallbackUas) {
            val outcome = runCatching { execute(prepared, request.copy(userAgent = ua)) }
            val result = outcome.getOrNull() ?: continue
            if (parsedCount(result) > 0) return result
        }
        return first
    }

    private data class PreparedUrl(val url: String, val authorization: String?)

    private fun prepareUrl(raw: String): PreparedUrl? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") return null
        val userInfo = uri.rawUserInfo.orEmpty()
        if (userInfo.isEmpty()) return PreparedUrl(uri.toASCIIString(), null)
        val decoded = XrayLinks.percentDecode(userInfo)
        val user = decoded.substringBefore(':')
        val pass = if (decoded.contains(':')) decoded.substringAfter(':') else ""
        val clean = runCatching {
            URI(uri.scheme, null, uri.host, uri.port, uri.path, uri.query, uri.fragment).toASCIIString()
        }.getOrNull() ?: return null
        val token = Base64.getEncoder().encodeToString("$user:$pass".toByteArray(Charsets.UTF_8))
        return PreparedUrl(clean, "Basic $token")
    }

    private fun header(response: Response, vararg names: String): String {
        for (name in names) {
            val value = response.header(name)?.trim().orEmpty()
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    private fun execute(prepared: PreparedUrl, request: XrayFetchRequest): XrayFetchResult? {
        val builder = Request.Builder()
            .url(prepared.url)
            .header("User-Agent", request.userAgent.ifBlank { DEFAULT_UA }.take(256))
            .header("Accept", "*/*")
        prepared.authorization?.let { builder.header("Authorization", it) }
        if (request.etag.isNotBlank()) builder.header("If-None-Match", request.etag)
        if (request.lastModified.isNotBlank()) builder.header("If-Modified-Since", request.lastModified)
        if (request.hwid.isNotBlank()) {
            val os = "Android"
            val release = runCatching { Build.VERSION.RELEASE }.getOrNull() ?: "14"
            val model = runCatching { Build.MODEL }.getOrNull() ?: "Android"
            builder.header("x-hwid", request.hwid)
            builder.header("x-device-os", os)
            builder.header("x-ver-os", release.ifBlank { "14" })
            builder.header("x-device-model", model.ifBlank { "Android" })
        }
        client.newCall(builder.build()).execute().use { response ->
            val code = response.code
            if (code == 304) {
                val keepBody = ""
                return XrayFetchResult(
                    body = keepBody,
                    intervalHours = XraySubMeta.parseIntervalHours(header(response, "profile-update-interval", "x-profile-update-interval")).takeIf { it > 0 } ?: 6,
                    etag = header(response, "etag").ifBlank { request.etag },
                    lastModified = header(response, "last-modified").ifBlank { request.lastModified },
                    notModified = true,
                )
            }
            if (code == 429 || code == 408 || code >= 500) error("HTTP $code")
            if (!response.isSuccessful) throw FatalFetch()
            val bytes = response.body?.bytes() ?: return null
            if (bytes.isEmpty() || bytes.size > MAX_BODY_BYTES) return null
            val body = String(bytes, Charsets.UTF_8)
            if (body.isBlank()) return null
            return parseResponse(response, body, request)
        }
    }

    private fun parseResponse(response: Response, body: String, request: XrayFetchRequest): XrayFetchResult {
        val headlines = RaySubMeta.parseHeadlines(body)
        val titleHeader = RaySubMeta.titleFromBase64(header(response, "profile-title")).trim()
        val disposition = RaySubMeta.filenameFromDisposition(header(response, "content-disposition"))
        val title = titleHeader.ifBlank { disposition }.ifBlank { headlines.title }.take(80)
        val userInfo = RaySubMeta.parseUserInfo(header(response, "subscription-userinfo")) ?: headlines.userInfo
        val intervalRaw = header(response, "profile-update-interval", "x-profile-update-interval")
        val headerInterval = XraySubMeta.parseIntervalHours(intervalRaw)
        val interval = headerInterval.takeIf { it > 0 } ?: headlines.intervalHours
        val fragment = header(response, "fragment").ifBlank { headlines.fragment }
        val resultInterval = if (interval > 0) interval else 6
        return XrayFetchResult(
            body = body,
            intervalHours = resultInterval,
            title = title,
            supportUrl = header(response, "support-url").ifBlank { headlines.supportUrl }.take(512),
            webPageUrl = header(response, "profile-web-page-url").ifBlank { headlines.webPageUrl }.take(512),
            uploadBytes = userInfo?.upload ?: 0L,
            downloadBytes = userInfo?.download ?: 0L,
            totalBytes = userInfo?.total ?: 0L,
            expireAtMs = userInfo?.expireAtMs ?: 0L,
            etag = header(response, "etag").ifBlank { request.etag }.take(200),
            lastModified = header(response, "last-modified").ifBlank { request.lastModified }.take(120),
            fragment = fragment.take(120),
            intervalExplicit = headerInterval > 0 || headlines.intervalHours > 0,
        )
    }
}
