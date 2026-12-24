package dev.framecraft.app.tunnel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object ConnectionCooldown {
    const val DELAY_MS = 2000L

    private val _untilMs = MutableStateFlow(0L)
    val untilMs: StateFlow<Long> = _untilMs

    fun arm(now: Long = System.currentTimeMillis()) {
        _untilMs.value = now + DELAY_MS
    }

    fun reset() {
        _untilMs.value = 0L
    }

    fun remainingMs(now: Long = System.currentTimeMillis()): Long =
        (_untilMs.value - now).coerceAtLeast(0L)

    fun isActive(now: Long = System.currentTimeMillis()): Boolean = remainingMs(now) > 0L

    fun remainingSeconds(now: Long = System.currentTimeMillis()): Int =
        ((remainingMs(now) + 999L) / 1000L).toInt()
}
