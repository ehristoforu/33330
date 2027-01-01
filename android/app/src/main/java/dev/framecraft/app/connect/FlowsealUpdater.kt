package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

data class FlowsealList(
    val domains: List<String>,
    val updatedAtMs: Long = 0L,
    val source: String = SOURCE_URL,
) {
    fun toArgs(): List<String> =
        if (domains.isEmpty()) emptyList()
        else listOf("-H", ":${domains.joinToString(",")}")

    companion object {
        const val SOURCE_URL =
            "https://raw.githubusercontent.com/Flowseal/zapret-discord-youtube/main/.service/extra-domains.txt"

        fun parse(text: String): FlowsealList {
            val domains = text.lineSequence()
                .map { it.substringBefore('#').trim().lowercase() }
                .filter { isDomain(it) }
                .distinct()
                .toList()
            return FlowsealList(domains)
        }

        fun isDomain(value: String): Boolean {
            if (value.isEmpty() || value.length > 253) return false
            if (value.startsWith('.') || value.endsWith('.')) return false
            if (value.any { it.isWhitespace() || it == '/' || it == ':' || it == '|' }) return false
            val labels = value.split('.')
            if (labels.size < 2) return false
            return labels.all { l -> l.isNotEmpty() && l.length <= 63 && l.all { it.isLetterOrDigit() || it == '-' } }
        }
    }
}

object FlowsealUpdater {
    const val CACHE_MAX_AGE_MS = 24 * 60 * 60 * 1000L

    fun isStale(list: FlowsealList, nowMs: Long = System.currentTimeMillis()): Boolean =
        list.domains.isEmpty() || nowMs - list.updatedAtMs > CACHE_MAX_AGE_MS

    fun refresh(
        current: FlowsealList,
        fetch: (String) -> String,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<FlowsealList> {
        if (!isStale(current, nowMs)) return Result.success(current)
        return runCatching {
            val text = fetch(FlowsealList.SOURCE_URL)
            val parsed = FlowsealList.parse(text)
            require(parsed.domains.isNotEmpty()) { UiText.get(R.string.ui_spisok_domenov_pust) }
            parsed.copy(updatedAtMs = nowMs)
        }
    }
}
