package dev.framecraft.app.tunnel

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class SpeedSample(
    val atMs: Long,
    val upBps: Long,
    val downBps: Long,
)

data class PingPoint(
    val atMs: Long,
    val pingMs: Long?,
    val ok: Boolean,
)

data class TelemetryState(
    val upBps: Long = 0L,
    val downBps: Long = 0L,
    val samples: List<SpeedSample> = emptyList(),
    val workersReady: Int = 0,
    val workersPlanned: Int = 0,
    val tlsSent: Long = 0L,
    val tlsRecv: Long = 0L,
    val bootstrap: List<Int> = emptyList(),
    val pingHistory: List<PingPoint> = emptyList(),
    val base: BaseEngineStats? = null,
    val baseSamples: List<BaseSample> = emptyList(),
    val baseUpdatedAtMs: Long = 0L,
    val mode: ModeEngineStats? = null,
)

object Telemetry {
    private const val MAX_SAMPLES = 90
    private const val MAX_BOOTSTRAP = 60
    private const val MAX_PINGS = 40

    private val _state = MutableStateFlow(TelemetryState())
    val state: StateFlow<TelemetryState> = _state

    private val workerTx = HashMap<Int, Long>()
    private val workerRx = HashMap<Int, Long>()
    private var lastAtMs = 0L
    private var lastTx = 0L
    private var lastRx = 0L

    fun onWorkers(ready: Int, planned: Int) {
        _state.value = _state.value.copy(workersReady = ready, workersPlanned = planned)
    }

    fun onWorker(index: Int, tx: Long, rx: Long) {
        workerTx[index] = tx
        workerRx[index] = rx
        val txSum = workerTx.values.sum()
        val rxSum = workerRx.values.sum()
        onBytes(txSum, rxSum)
    }

    fun onDtls(sent: Long, recv: Long) {
        _state.value = _state.value.copy(tlsSent = sent, tlsRecv = recv)
    }

    fun onTorBytes(tx: Long, rx: Long) {
        onBytes(tx, rx)
    }

    fun onBaseStats(json: String) {
        val stats = parseBaseStats(json) ?: return
        onBytes(stats.txBytes, stats.rxBytes)
        val now = System.currentTimeMillis()
        val sample = BaseSample(
            atMs = now,
            activeTcp = stats.activeTcp.toInt().coerceAtLeast(0),
            dnsDoh = stats.dohQueries,
            dnsFallback = stats.dnsFallback,
            cascadeFails = stats.cascadeFails,
            quicDropped = stats.quicDropped,
        )
        val cur = _state.value
        _state.value = cur.copy(
            base = stats,
            baseSamples = (cur.baseSamples + sample).takeLast(MAX_SAMPLES),
            baseUpdatedAtMs = now,
        )
    }

    fun onModeStats(mode: String, tx: Long, rx: Long, healthy: Boolean, lines: List<String>) {
        onBytes(tx, rx)
        _state.value = _state.value.copy(
            mode = ModeEngineStats(mode = mode, txBytes = tx, rxBytes = rx, healthy = healthy, lines = lines.takeLast(8)),
        )
    }

    private fun onBytes(tx: Long, rx: Long) {
        val now = System.currentTimeMillis()
        if (now - lastAtMs < 700) return
        if (tx < lastTx || rx < lastRx) {
            lastTx = tx
            lastRx = rx
            lastAtMs = now
            return
        }
        val dt = if (lastAtMs == 0L) 0L else now - lastAtMs
        if (dt <= 0L) {
            lastTx = tx
            lastRx = rx
            lastAtMs = now
            return
        }
        val up = ((tx - lastTx) * 1000 / dt).coerceAtLeast(0)
        val down = ((rx - lastRx) * 1000 / dt).coerceAtLeast(0)
        lastTx = tx
        lastRx = rx
        lastAtMs = now
        push(SpeedSample(now, up, down), up, down)
    }

    private fun push(sample: SpeedSample, up: Long, down: Long) {
        val cur = _state.value
        val samples = (cur.samples + sample).takeLast(MAX_SAMPLES)
        _state.value = cur.copy(upBps = up, downBps = down, samples = samples)
    }

    fun onBootstrap(pct: Int) {
        if (pct < 0) return
        val cur = _state.value
        if (cur.bootstrap.lastOrNull() == pct) return
        _state.value = cur.copy(bootstrap = (cur.bootstrap + pct).takeLast(MAX_BOOTSTRAP))
    }

    fun onProbeResult(pingMs: Long?, ok: Boolean) {
        val cur = _state.value
        val point = PingPoint(System.currentTimeMillis(), pingMs, ok)
        _state.value = cur.copy(pingHistory = (cur.pingHistory + point).takeLast(MAX_PINGS))
    }

    fun reset() {
        workerTx.clear()
        workerRx.clear()
        lastAtMs = 0L
        lastTx = 0L
        lastRx = 0L
        _state.value = TelemetryState()
    }
}
