package dev.framecraft.app.base

data class TgProxyStatus(
    val running: Boolean = false,
    val starting: Boolean = false,
    val port: Int = 0,
    val host: String = "127.0.0.1",
    val lan: Boolean = false,
    val http80: Boolean = true,
    val message: String = "",
    val error: String = "",
    val link: String = "",
    val restarts: Int = 0,
    val updatedAtMs: Long = 0L,
)
