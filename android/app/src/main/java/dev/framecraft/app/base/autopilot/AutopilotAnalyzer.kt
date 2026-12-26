package dev.framecraft.app.base.autopilot

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.TelephonyManager
import dev.framecraft.app.base.StrategyOperatorCatalog
import dev.framecraft.app.base.StrategyOperatorProfile
import java.util.Locale

object AutopilotAnalyzer {
    fun classifyBlockKind(observations: List<ProbeObservation>): Pair<TspuBlockKind, Boolean> {
        var saw16kb = false
        var sawBlackhole = false
        var sawZeroEof = false
        var sawReset = false
        var sawAlert = false
        var sawRedirect = false
        var sawConnectFailure = false
        for (obs in observations) {
            if (obs.ok) continue
            val err = obs.errorKind.lowercase(Locale.ROOT)
            when {
                err == "timeout_body_16kb" || (obs.bytes >= 8 * 1024 && obs.bytes < 24 * 1024 && err.startsWith("timeout")) -> saw16kb = true
                err.startsWith("http_") && (err == "http_301" || err == "http_302" || err == "http_307" || err == "http_403" || err == "http_451") -> sawRedirect = true
                err == "reset" || err == "socks_5" -> sawReset = true
                err == "tls" -> sawAlert = true
                err == "eof" || err == "empty_body" || err == "short_body" || err == "timeout_body_16kb" -> sawZeroEof = true
                err.startsWith("timeout") || err == "probe_error" -> sawBlackhole = true
                err == "dns" || err == "connect" -> sawConnectFailure = true
            }
        }
        if (observations.isEmpty() || observations.none { !it.ok }) return TspuBlockKind.NONE to false
        val kind = when {
            saw16kb -> TspuBlockKind.THROTTLE_16KB
            sawBlackhole -> TspuBlockKind.SNI_BLACKHOLE
            sawReset -> TspuBlockKind.SNI_RESET
            sawAlert -> TspuBlockKind.TLS_ALERT
            sawRedirect -> TspuBlockKind.HTTP_REDIRECT
            sawZeroEof -> TspuBlockKind.SNI_ZERO_EOF
            sawConnectFailure && observations.isNotEmpty() && observations.all { !it.ok } -> TspuBlockKind.OFFLINE
            else -> TspuBlockKind.HARD_BLOCK
        }
        return kind to saw16kb
    }

    fun safeTtlCap(measuredInTtl: Int?, isMobile: Boolean): Int = when {
        measuredInTtl != null && measuredInTtl in 118..128 -> 4
        measuredInTtl != null && measuredInTtl in 65..117 -> 5
        measuredInTtl != null && measuredInTtl <= 64 -> {
            val hops = 64 - measuredInTtl
            if (hops <= 8) 4 else 5
        }
        isMobile -> 4
        else -> 5
    }

    fun isOobArgs(args: String): Boolean {
        val tokens = args.split(Regex("\\s+"))
        return tokens.any { token ->
            token == "--oob" || token == "--disoob" || token.startsWith("-o") || token.startsWith("-q")
        }
    }

    fun isCleanSplitArgs(args: String): Boolean {
        val hasSplit = Regex("(^|\\s)(-r\\S*|-s\\S*|--tlsrec|--split|--multisplit)(\\s|$)").containsMatchIn(args)
        return hasSplit && !hasDisorder(args) && !hasFake(args) && !isOobArgs(args)
    }

    fun hasDisorder(args: String): Boolean {
        return Regex("(^|\\s)(-d\\S*|--disorder|--multidisorder|--hostfakesplit)(\\s|$)").containsMatchIn(args)
    }

    fun hasYoutubeFilter(args: String): Boolean =
        Regex("(^|\\s)-H\\s+\\S*youtube\\.com").containsMatchIn(args)

    fun hasFake(args: String): Boolean {
        return Regex("(^|\\s)(-f\\S*|--fake|--chameleon)(\\s|$)").containsMatchIn(args)
    }

    fun buildProfile(
        observations: List<ProbeObservation>,
        measuredInTtl: Int?,
        isMobile: Boolean,
        operatorKey: String = "",
    ): TspuProfile {
        val (blockKind, shaper) = classifyBlockKind(observations)
        val winners = observations.filter { it.ok }
        var cleanSplit = false
        var disorder = false
        var fake = false
        var oob = false
        for (obs in winners) {
            when {
                isCleanSplitArgs(obs.args) -> cleanSplit = true
                hasFake(obs.args) -> fake = true
                isOobArgs(obs.args) -> oob = true
                else -> disorder = true
            }
        }
        val pq = winners.any { it.pqOk }
        return TspuProfile(
            blockKind = blockKind,
            measuredInTtl = measuredInTtl,
            safeFakeTtlMax = safeTtlCap(measuredInTtl, isMobile),
            pqTlsVerified = pq,
            shaper16kbDetected = shaper,
            cleanSplitOk = cleanSplit,
            disorderOk = disorder,
            fakeOk = fake,
            oobOk = oob,
            operatorKey = operatorKey,
            networkKind = if (isMobile) "mobile" else "wifi",
        )
    }

    fun isMobile(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    fun operatorProfile(context: Context): StrategyOperatorProfile? {
        val tm = runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull() ?: return null
        val names = runCatching {
            listOfNotNull(tm.networkOperatorName, tm.simOperatorName).joinToString(" ")
        }.getOrDefault("")
        val codes = runCatching {
            listOfNotNull(tm.networkOperator, tm.simOperator).joinToString(",")
        }.getOrDefault("")
        return StrategyOperatorCatalog.detect(names, codes) ?: StrategyOperatorCatalog.detect(codes, codes)
    }

    fun operatorKey(context: Context): String = operatorProfile(context)?.key.orEmpty()

    fun ispTag(context: Context, isMobile: Boolean): String {
        if (!isMobile) return "wifi"
        val tm = context.getSystemService(TelephonyManager::class.java)
        val op = runCatching { tm?.networkOperator?.trim().orEmpty() }.getOrDefault("")
        if (op.isNotEmpty()) return "mccmnc_$op"
        val carrier = runCatching { tm?.networkOperatorName?.trim().orEmpty() }.getOrDefault("")
        if (carrier.isNotEmpty()) return carrier.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9а-яё]+"), "_")
        return "mobile"
    }

    fun networkKey(context: Context, isMobile: Boolean): String {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val net = cm?.activeNetwork
        val handle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) net?.networkHandle ?: 0L else 0L
        return "${if (isMobile) "cell" else "wifi"}_${handle}_${ispTag(context, isMobile)}"
    }

    fun blockLabel(tag: String): String = when (tag) {
        "clean" -> "чистая сеть"
        "sni_rst" -> "сброс соединения"
        "zero_eof" -> "пустой ответ"
        "sni_blackhole" -> "чёрная дыра"
        "tls_alert" -> "TLS-ошибка"
        "http_redirect" -> "переадресация"
        "16kb_shaper" -> "срез 16 КБ"
        "hard_block" -> "жёсткое ограничение"
        "offline" -> "нет сети"
        else -> tag
    }

    fun profileLabel(raw: String): String = raw.split("|").mapNotNull { token ->
        when {
            token.isBlank() || token == "clean" -> null
            token == "pq_ok" -> "видео OK"
            token.startsWith("ttl") -> "TTL ${token.removePrefix("ttl")}"
            token == "wifi" -> "Wi-Fi"
            token == "mobile" -> "мобильная"
            token == "ethernet" -> "Ethernet"
            token == "clean_split" -> "чистый разрез"
            token == "disorder" -> "disorder"
            token == "chameleon" -> "клон ClientHello"
            token == "disoob" -> "срочный байт"
            token == "fallback" -> "резерв"
            token.startsWith("op_") -> StrategyOperatorCatalog.profile(token.removePrefix("op_"))?.label
                ?: token.removePrefix("op_")
            else -> blockLabel(token)
        }
    }.joinToString(" · ")

    fun profileName(profile: TspuProfile): String = buildList {
        val operator = StrategyOperatorCatalog.profile(profile.operatorKey)?.label
        if (!operator.isNullOrBlank()) {
            add(operator)
        } else {
            add(
                when (profile.networkKind) {
                    "mobile" -> "мобильная"
                    "wifi" -> "Wi-Fi"
                    "ethernet" -> "Ethernet"
                    else -> "сеть"
                },
            )
        }
        if (profile.shaper16kbDetected) add("16 КБ")
        if (profile.blockKind != TspuBlockKind.NONE) add(blockLabel(profile.blockKind.tag))
    }.joinToString(" · ")

    fun errorLabel(kind: String): String = when {
        kind == "timeout" -> "таймаут"
        kind == "reset" -> "сброс соединения"
        kind == "tls" -> "TLS-ошибка"
        kind == "eof" || kind == "empty_body" -> "пустой ответ"
        kind == "short_body" -> "ответ меньше 24 КБ"
        kind == "timeout_body_16kb" -> "срез после 16 КБ"
        kind == "connect" -> "нет соединения"
        kind == "dns" -> "DNS не ответил"
        kind.startsWith("http_") -> "HTTP ${kind.removePrefix("http_")}"
        kind.isBlank() -> "OK"
        else -> kind
    }
}
