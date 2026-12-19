package dev.framecraft.app.tor

data class BootstrapPhase(
    val progress: Int,
    val tag: String,
    val summary: String,
)

object TorBootstrapText {
    private val whitespace = Regex("\\s+")
    private val progressRe = Regex("PROGRESS=(\\d+)")
    private val tagRe = Regex("TAG=([^\\s]+)")
    private val summaryRe = Regex("SUMMARY=\"([^\"]*)\"")

    fun parse(raw: String): BootstrapPhase? {
        if (raw.isBlank()) return null
        val progress = progressRe.find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        val tag = tagRe.find(raw)?.groupValues?.get(1).orEmpty()
        val summary = summaryRe.find(raw)?.groupValues?.get(1)
            ?: raw.substringAfter("SUMMARY=", "").trim().trim('"')
        if (progress < 0 && tag.isBlank() && summary.isBlank()) return null
        return BootstrapPhase(
            progress = progress.coerceIn(-1, 100),
            tag = tag,
            summary = summary.replace(whitespace, " ").trim().take(120),
        )
    }

    fun key(raw: String): String {
        val phase = parse(raw) ?: return raw.replace(whitespace, " ").trim().take(160)
        return "${phase.progress}|${phase.tag}|${phase.summary}"
    }

    fun describe(raw: String, maxLen: Int = 180): String {
        val phase = parse(raw)
        val text = if (phase == null) {
            raw.replace(whitespace, " ").trim()
        } else {
            buildList {
                if (phase.progress >= 0) add("${phase.progress}%")
                if (phase.tag.isNotBlank()) add(phase.tag)
                if (phase.summary.isNotBlank()) add(phase.summary)
            }.joinToString(" · ")
        }
        return text.ifBlank { raw.replace(whitespace, " ").trim() }.take(maxLen)
    }
}
