package dev.framecraft.app.base

import java.util.Locale

private const val MIN_SIGNATURE_BYTES = 512
private val captchaForm = Regex("<(?:form|div)[^>]*(?:id|class)\\s*=\\s*['\" ][^>]*\\b(?:g-recaptcha|captcha-form)\\b|<form[^>]*action\\s*=\\s*['\"][^'\"]*(?:/sorry/|consent\\.google\\.)", RegexOption.DOT_MATCHES_ALL)
private val webChallenge = Regex("<title[^>]*>[^<]*(?:just a moment|attention required|access denied|security check|login checkpoint)|(?:id|class)\\s*=\\s*['\"][^'\"]*(?:cf-challenge|challenge-form|hcaptcha)")

private val checkedHosts = setOf(
    "youtube.com",
    "www.youtube.com",
    "m.youtube.com",
    "music.youtube.com",
    "discord.com",
    "www.discord.com",
)

internal fun checkResponseSignature(host: String, sample: ByteArray): String? {
    if (sample.size < MIN_SIGNATURE_BYTES) return null
    val cleanHost = host.trim().lowercase(Locale.ROOT).removeSuffix(".")
    if (cleanHost !in checkedHosts) return null
    val text = String(sample, Charsets.UTF_8).lowercase(Locale.ROOT)
    return if (captchaForm.containsMatchIn(text) || webChallenge.containsMatchIn(text)) "captcha_or_consent" else null
}
