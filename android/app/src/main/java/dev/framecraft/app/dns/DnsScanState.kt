package dev.framecraft.app.dns

data class DnsScanState(
    val running: Boolean = false,
    val phase: String = "idle",
    val engine: String = "",
    val total: Int = 0,
    val completed: Int = 0,
    val valid: Int = 0,
    val rejected: Int = 0,
    val validResolvers: List<String> = emptyList(),
    val rejectedResolvers: List<String> = emptyList(),
    val testingPaths: List<String> = emptyList(),
    val workingPaths: List<String> = emptyList(),
    val message: String = "",
    val error: String = "",
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long = 0L,
) {
    val fraction: Float
        get() = when {
            total > 0 -> (completed.coerceIn(0, total).toFloat() / total.toFloat())
            valid + rejected > 0 -> 0.5f
            running -> 0.1f
            else -> 0f
        }
    val finished: Boolean get() = phase == "completed" || phase == "failed" || phase == "cancelled"
}
