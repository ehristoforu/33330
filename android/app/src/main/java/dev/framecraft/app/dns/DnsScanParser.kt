package dev.framecraft.app.dns
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

internal object DnsScanParser {
    private val fieldRegex = Regex("(\\w+)=([^\\s]+)")
    private val progressRegex = Regex("WD_PROGRESS\\s+(.+)")

    fun apply(current: DnsScanState, line: String): DnsScanState {
        progressRegex.find(line)?.let { match ->
            val fields = fieldRegex.findAll(match.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
            val completed = fields["completed"]?.toIntOrNull() ?: current.completed
            val total = fields["total"]?.toIntOrNull()?.takeIf { it > 0 } ?: current.total
            val valid = fields["valid"]?.toIntOrNull() ?: current.valid
            val rejected = fields["rejected"]?.toIntOrNull() ?: current.rejected
            return current.copy(
                completed = completed.coerceAtLeast(0),
                total = total.coerceAtLeast(0),
                valid = valid.coerceAtLeast(0),
                rejected = rejected.coerceAtLeast(0),
                message = UiText.get(R.string.ui_proverka_rezolverov_917987),
            )
        }
        val marker = line.indexOf("WD_SCAN")
        if (marker < 0) return current
        val fields = fieldRegex.findAll(line.substring(marker + "WD_SCAN".length)).associate { it.groupValues[1] to it.groupValues[2] }
        return when (fields["event"]) {
            "started" -> {
                val total = fields["total"]?.toIntOrNull()?.takeIf { it > 0 } ?: current.total
                current.copy(total = total, message = UiText.get(R.string.ui_proverka_rezolverov_917987))
            }
            "testing" -> {
                val resolver = fields["resolver"].orEmpty()
                val transport = fields["transport"].orEmpty()
                if (resolver.isBlank()) current
                else current.copy(testingPaths = (current.testingPaths + pathLabel(resolver, transport)).distinct().takeLast(48))
            }
            "path" -> {
                val resolver = fields["resolver"].orEmpty()
                val transport = fields["transport"].orEmpty()
                val usable = fields["usable"] == "true" || fields["transfer_verified"] == "true" || fields["authenticated"] == "true"
                if (resolver.isBlank()) current
                else {
                    val label = pathLabel(resolver, transport)
                    val testing = current.testingPaths - label
                    val working = if (usable) (current.workingPaths + label).distinct().takeLast(64) else current.workingPaths
                    current.copy(testingPaths = testing, workingPaths = working)
                }
            }
            "valid" -> {
                val resolver = fields["resolver"].orEmpty()
                if (resolver.isBlank() || resolver in current.validResolvers) current
                else {
                    val validList = (current.validResolvers + resolver).distinct()
                    val rejectedList = current.rejectedResolvers - resolver
                    current.copy(
                        validResolvers = validList,
                        rejectedResolvers = rejectedList,
                        valid = maxOf(current.valid, validList.size),
                        rejected = rejectedList.size,
                        completed = minOf(current.total.coerceAtLeast(validList.size + rejectedList.size), maxOf(current.completed, validList.size + rejectedList.size)),
                        message = UiText.get(R.string.ui_naydeno_rabochih, validList.size),
                    )
                }
            }
            "rejected" -> {
                val resolver = fields["resolver"].orEmpty()
                if (resolver.isBlank() || resolver in current.validResolvers) current
                else {
                    val rejectedList = (current.rejectedResolvers + resolver).distinct()
                    current.copy(
                        rejectedResolvers = rejectedList,
                        rejected = maxOf(current.rejected, rejectedList.size),
                        completed = minOf(current.total.coerceAtLeast(current.validResolvers.size + rejectedList.size), maxOf(current.completed, current.validResolvers.size + rejectedList.size)),
                    )
                }
            }
            "complete" -> {
                val total = fields["total"]?.toIntOrNull() ?: current.total
                val valid = fields["valid"]?.toIntOrNull() ?: current.validResolvers.size
                val rejected = fields["rejected"]?.toIntOrNull() ?: current.rejectedResolvers.size
                current.copy(
                    phase = "completed",
                    total = maxOf(total, valid + rejected),
                    completed = maxOf(total, valid + rejected),
                    valid = valid,
                    rejected = rejected,
                    testingPaths = emptyList(),
                    message = UiText.get(R.string.ui_gotovo_iz, valid, total),
                )
            }
            else -> current
        }
    }

    private fun pathLabel(resolver: String, transport: String): String =
        resolver + if (transport.isBlank()) "" else " (${transport.uppercase()})"
}
