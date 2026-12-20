package dev.framecraft.app

import dev.framecraft.app.dns.DnsScanState
import dev.framecraft.app.dns.DnsTelemetry
import dev.framecraft.app.dns.formatBytes
import dev.framecraft.app.dns.formatSpeed
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsTelemetryTest {
    @After
    fun cleanup() {
        DnsTelemetry.reset()
    }

    @Test
    fun parsesProgressStatsAndResolvers() {
        DnsTelemetry.onLine("\u001B[32mWD_PROGRESS phase=mtu completed=5 total=10 valid=3 rejected=2 percent=45\u001B[0m")
        val progress = DnsTelemetry.state.value
        assertEquals("mtu", progress.phase)
        assertEquals(5, progress.completed)
        assertEquals(10, progress.total)
        assertEquals(3, progress.valid)
        assertEquals(2, progress.rejected)
        assertEquals(45, progress.percent)
        assertEquals("Сканирование 5/10", progress.phaseLabel)
        assertTrue(progress.hasProgress)

        DnsTelemetry.onLine("WD_STATS up_bps=1024 up_total=2048 down_bps=2048 down_total=4096 loss_pm=25 resolvers=7 transport=\"doh\"")
        val stats = DnsTelemetry.state.value
        assertEquals(1024L, stats.uploadSpeedBps)
        assertEquals(2048L, stats.uploadBytes)
        assertEquals(2048L, stats.downloadSpeedBps)
        assertEquals(4096L, stats.downloadBytes)
        assertEquals(2.5, stats.lossPercent, 0.001)
        assertEquals(7, stats.activeResolverCount)
        assertEquals("doh", stats.transportSummary)
        assertTrue(stats.hasTraffic)

        DnsTelemetry.onLine("WD_RESOLVERS active=1.1.1.1,8.8.8.8 standby=9.9.9.9 valid=1.1.1.1,8.8.8.8")
        val resolvers = DnsTelemetry.state.value
        assertEquals(listOf("1.1.1.1", "8.8.8.8"), resolvers.activeResolvers)
        assertEquals(listOf("9.9.9.9"), resolvers.standbyResolvers)
        assertEquals(listOf("1.1.1.1", "8.8.8.8"), resolvers.validResolvers)
    }

    @Test
    fun infersProgressPercentAndResets() {
        DnsTelemetry.onLine("WD_PROGRESS phase=mtu completed=2 total=4")
        assertEquals(45, DnsTelemetry.state.value.percent)
        DnsTelemetry.onLine("WD_PROGRESS phase=connected")
        assertEquals(100, DnsTelemetry.state.value.percent)
        DnsTelemetry.reset()
        assertFalse(DnsTelemetry.state.value.hasProgress)
        assertFalse(DnsTelemetry.state.value.hasTraffic)
    }

    @Test
    fun formatsUnitsAndScanStateFlags() {
        assertEquals("512 B/s", formatSpeed(512))
        assertEquals("2.0 КБ/с", formatSpeed(2048))
        assertEquals("1.5 МБ", formatBytes(1536L * 1024L))
        val state = DnsScanState(running = true, total = 4, completed = 2, valid = 1)
        assertEquals(0.5f, state.fraction, 0.001f)
        assertFalse(state.finished)
        assertTrue(state.copy(phase = "completed").finished)
        assertTrue(state.copy(phase = "failed").finished)
        assertTrue(state.copy(phase = "cancelled").finished)
    }
}
