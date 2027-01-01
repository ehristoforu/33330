package dev.framecraft.app.update
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

enum class UpdatePhase { IDLE, RUNNING, PAUSED, VERIFYING, READY, FAILED }

data class UpdateDownloadState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val release: ReleaseInfo? = null,
    val downloaded: Long = 0L,
    val total: Long = 0L,
    val error: String = "",
    val filePath: String = "",
) {
    val progress: Int
        get() = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
    val active: Boolean
        get() = phase == UpdatePhase.RUNNING || phase == UpdatePhase.VERIFYING
}

object UpdateDownloader {
    private const val PROGRESS_STEP_MS = 120L
    private const val SAVE_STEP_MS = 1000L
    private const val READ_BUFFER = 256 * 1024

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val lock = Any()
    private val _state = MutableStateFlow(UpdateDownloadState())
    val state: StateFlow<UpdateDownloadState> = _state.asStateFlow()

    @Volatile private var worker: Thread? = null
    @Volatile private var call: Call? = null
    @Volatile private var paused = false

    private class PauseSignal : IOException("paused")

    fun restore(ctx: Context) {
        synchronized(lock) {
            if (worker?.isAlive == true || _state.value.phase != UpdatePhase.IDLE) return
            UpdateDownloadStore.restore(ctx)?.let { _state.value = it }
        }
    }

    fun start(ctx: Context, release: ReleaseInfo) {
        synchronized(lock) {
            val current = _state.value
            val alive = worker?.isAlive == true
            if (alive && current.release?.apkUrl == release.apkUrl && current.active) return
            if (alive) {
                paused = true
                runCatching { call?.cancel() }
            }
            val part = UpdateDownloadStore.partFile(ctx, release)
            val samePart = current.release?.apkUrl == release.apkUrl && part.isFile && part.length() > 0L
            if (!samePart) {
                UpdateDownloadStore.cleanup(ctx)
                part.delete()
            }
            paused = false
            val existing = if (part.isFile) part.length() else 0L
            val total = if (samePart) current.total else 0L
            _state.value = UpdateDownloadState(UpdatePhase.RUNNING, release, existing, total, "", "")
            UpdateDownloadStore.persist(ctx, release, UpdatePhase.RUNNING, total, "")
            launch(ctx, release)
            UpdateService.launch(ctx)
        }
    }

    fun resume(ctx: Context) {
        val state = _state.value
        val release = state.release ?: return
        if (state.phase != UpdatePhase.PAUSED && state.phase != UpdatePhase.FAILED) return
        start(ctx, release)
    }

    fun pause() {
        synchronized(lock) {
            val current = _state.value
            if (!current.active) return
            paused = true
            _state.value = current.copy(phase = UpdatePhase.PAUSED)
            runCatching { call?.cancel() }
        }
    }

    fun cancel(ctx: Context) {
        synchronized(lock) {
            paused = true
            runCatching { call?.cancel() }
            _state.value.release?.let { release ->
                UpdateDownloadStore.partFile(ctx, release).delete()
                UpdateDownloadStore.finalFile(ctx, release).delete()
            }
            _state.value = UpdateDownloadState()
            UpdateDownloadStore.clear(ctx)
        }
    }

    private fun launch(ctx: Context, release: ReleaseInfo) {
        val appCtx = ctx.applicationContext
        val t = thread(start = false, name = "framecraft-update-download", isDaemon = true) {
            try {
                runDownload(appCtx, release)
            } finally {
                synchronized(lock) {
                    if (worker === Thread.currentThread()) {
                        worker = null
                        call = null
                    }
                }
            }
        }
        worker = t
        t.start()
    }

    private fun updateFor(
        ctx: Context,
        release: ReleaseInfo,
        storePhase: UpdatePhase?,
        transform: (UpdateDownloadState) -> UpdateDownloadState,
    ): Boolean {
        synchronized(lock) {
            val cur = _state.value
            if (worker !== Thread.currentThread() || cur.release?.apkUrl != release.apkUrl) return false
            val next = transform(cur)
            _state.value = next
            if (storePhase != null) {
                UpdateDownloadStore.persist(ctx, release, storePhase, next.total, next.error)
            }
            return true
        }
    }

    private fun runDownload(ctx: Context, release: ReleaseInfo) {
        val part = UpdateDownloadStore.partFile(ctx, release)
        val checksum = AtomicReference<String?>(null)
        val checksumThread = thread(name = "framecraft-update-sha", isDaemon = true) {
            checksum.set(AppUpdate.fetchChecksum(release))
        }
        var stream: InputStream? = null
        try {
            var existing = if (part.isFile) part.length() else 0L
            val builder = Request.Builder()
                .url(release.apkUrl)
                .header("User-Agent", "FrameCraft-Android")
                .header("Accept-Encoding", "identity")
            if (existing > 0L) builder.header("Range", "bytes=$existing-")
            val requestCall = client.newCall(builder.build())
            synchronized(lock) {
                if (worker !== Thread.currentThread()) return
                call = requestCall
            }
            if (paused) throw PauseSignal()
            requestCall.execute().use { response ->
                val code = response.code
                var total = _state.value.total
                if (code == 416 && existing > 0L) {
                    stream = null
                } else if (code in 200..299) {
                    if (code == 200 && existing > 0L) {
                        part.delete()
                        existing = 0L
                    }
                    val body = response.body ?: throw IOException(UiText.get(R.string.ui_pustoy_otvet_12ea2d))
                    val remaining = body.contentLength()
                    total = if (code == 206 && remaining >= 0L) existing + remaining else remaining.coerceAtLeast(0L)
                    stream = body.byteStream()
                    updateFor(ctx, release, UpdatePhase.RUNNING) {
                        it.copy(phase = UpdatePhase.RUNNING, downloaded = existing, total = total, error = "")
                    }
                } else {
                    throw IOException("HTTP $code")
                }
                val input = stream
                if (input != null) {
                    FileOutputStream(part, existing > 0L).use { output ->
                        val buffer = ByteArray(READ_BUFFER)
                        var done = existing
                        var lastEmit = 0L
                        var lastSave = 0L
                        while (true) {
                            if (paused) throw PauseSignal()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastEmit >= PROGRESS_STEP_MS) {
                                lastEmit = now
                                updateFor(ctx, release, null) { it.copy(downloaded = done, total = total) }
                            }
                            if (now - lastSave >= SAVE_STEP_MS) {
                                lastSave = now
                                updateFor(ctx, release, UpdatePhase.RUNNING) { it.copy(downloaded = done, total = total) }
                            }
                        }
                        output.flush()
                        updateFor(ctx, release, null) { it.copy(downloaded = done) }
                    }
                }
            }
            if (paused) throw PauseSignal()
            verifyAndFinish(ctx, release, part, checksum, checksumThread)
        } catch (t: Throwable) {
            val size = if (part.isFile) part.length() else 0L
            val message = if (paused || t is PauseSignal) {
                ""
            } else {
                UiText.get(R.string.ui_pauza_1f74db) + (t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName)
            }
            updateFor(ctx, release, UpdatePhase.PAUSED) { cur ->
                cur.copy(
                    phase = UpdatePhase.PAUSED,
                    downloaded = size,
                    total = cur.total,
                    error = message,
                )
            }
        } finally {
            runCatching { stream?.close() }
            runCatching { checksumThread.join(1500L) }
        }
    }

    private fun verifyAndFinish(
        ctx: Context,
        release: ReleaseInfo,
        part: File,
        checksum: AtomicReference<String?>,
        checksumThread: Thread,
    ) {
        if (!updateFor(ctx, release, null) { it.copy(phase = UpdatePhase.VERIFYING, error = "") }) return
        checksumThread.join(8000L)
        val expected = checksum.get()
        if (expected != null && expected.isNotBlank()) {
            val actual = AppUpdate.sha256(part)
            if (!actual.equals(expected, ignoreCase = true)) {
                part.delete()
                updateFor(ctx, release, UpdatePhase.PAUSED) {
                    it.copy(
                        phase = UpdatePhase.PAUSED,
                        downloaded = 0L,
                        total = 0L,
                        error = UiText.get(R.string.ui_sha_256_ne_sovpal),
                    )
                }
                return
            }
        }
        val target = UpdateDownloadStore.finalFile(ctx, release)
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
        val size = target.length()
        val ready = UpdateDownloadState(UpdatePhase.READY, release, size, size, "", target.absolutePath)
        updateFor(ctx, release, UpdatePhase.READY) { ready }
    }
}
