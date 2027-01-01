package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun splitBaseStrategyArgs(command: String): List<String> {
    val out = ArrayList<String>()
    val cur = StringBuilder()
    var quote = ' '
    var escaping = false
    for (ch in command) {
        when {
            escaping -> {
                cur.append(ch)
                escaping = false
            }
            ch == '\\' && quote != ' ' -> escaping = true
            quote != ' ' && ch == quote -> quote = ' '
            quote == ' ' && (ch == '\'' || ch == '"') -> quote = ch
            quote == ' ' && ch.isWhitespace() -> {
                if (cur.isNotEmpty()) {
                    out += cur.toString()
                    cur.clear()
                }
            }
            else -> cur.append(ch)
        }
    }
    if (cur.isNotEmpty()) out += cur.toString()
    return out
}

internal fun baseStrategyArgs(
    context: Context,
    strategy: BaseStrategy,
    host: String,
    port: Int,
    sni: String = "www.google.com",
): Array<String> {
    ensureBaseStrategyBlobs(context)
    val tokens = splitBaseStrategyArgs(expandBaseStrategyCommand(context, strategy.command, sni))
    val hasHost = tokens.any { it == "--ip" || it == "--host" || it == "-i" }
    val hasPort = tokens.any { it == "--port" }
    val head = buildList {
        add("desync")
        if (!hasHost) addAll(listOf("--ip", host))
        if (!hasPort) addAll(listOf("--port", port.toString()))
    }
    val clean = BaseStrategyBuilder.supportedTokens(
        tokens.filter { it.isNotBlank() }
            .dropWhile { it == "desync" || it == "ciadpi" },
    )
    val args = head + clean
    return (args + matchFilters(strategy, args)).toTypedArray()
}

private fun matchFilters(strategy: BaseStrategy, args: List<String>): List<String> {
    val out = ArrayList<String>()
    if (strategy.domains.isNotEmpty() && args.none { it == "-H" || it == "--hosts" }) {
        out += "-H"
        out += ":" + strategy.domains.joinToString(" ")
    }
    if (strategy.ports.isNotEmpty() && args.none { it == "-V" || it == "--pf" }) {
        val ports = strategy.ports.filter { it in 1..65535 }.distinct().sorted()
        if (ports.size == 1) {
            out += "-V"
            out += ports[0].toString()
        } else if (ports.size > 1) {
            out += "-V"
            out += "${ports.first()}-${ports.last()}"
        }
    }
    return out
}

private fun expandBaseStrategyCommand(context: Context, command: String, sni: String): String {
    ensureBaseStrategyAssets(context)
    return BasePlaceholders.expand(
        command = command,
        sni = sni,
        blobPath = { baseStrategyBlobPath(context, it) },
        listPath = { baseStrategyListPath(context, it) },
    )
}

private fun ensureBaseStrategyAssets(context: Context) {
    ensureBaseStrategyBlobs(context)
    ensureBaseStrategyLists(context)
}
