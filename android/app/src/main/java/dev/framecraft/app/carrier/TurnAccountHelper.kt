package dev.framecraft.app.carrier
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class TurnAccountHelper private constructor(
    private val process: Process,
    val url: String,
    val key: String,
) : AutoCloseable {
    fun isAlive(): Boolean = process.isAlive

    fun lostReason(): String? = if (process.isAlive) null else UiText.get(R.string.ui_pomoschnik_turn_zavershilsya)

    fun applyEnvironment(env: MutableMap<String, String>) {
        env["RAWLINE_TURN_ACCOUNT_URL"] = url
        env["RAWLINE_TURN_ACCOUNT_KEY"] = key
    }

    override fun close() {
        runCatching {
            process.outputStream.write("STOP\n".toByteArray(Charsets.UTF_8))
            process.outputStream.flush()
            process.outputStream.close()
        }
        if (!runCatching { process.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)) {
            runCatching { process.destroyForcibly() }
        }
    }

    companion object {
        private val LINE = Regex("^TURN_ACCOUNT\\|(http://127\\.0\\.0\\.1:\\d{1,5}/turn)\\|([A-Za-z0-9_-]{16,128})$")

        fun parse(line: String): Pair<String, String>? =
            LINE.find(line.trim())?.let { it.groupValues[1] to it.groupValues[2] }

        fun start(
            binary: File,
            configFile: File,
            timeoutMs: Long = 30_000L,
            onLog: (String) -> Unit = {},
        ): Result<TurnAccountHelper> = runCatching {
            require(binary.isFile && binary.canExecute()) { UiText.get(R.string.ui_pomoschnik_turn_libqwdtt_so_ne_nayden) }
            require(configFile.isFile) { UiText.get(R.string.ui_ne_nayden_konfig_dlya_pomoschnika_turn) }
            val builder = ProcessBuilder(binary.absolutePath, "-turn-account-config", configFile.absolutePath)
                .directory(binary.parentFile)
                .redirectErrorStream(true)
            builder.environment()["LD_LIBRARY_PATH"] = binary.parentFile?.absolutePath.orEmpty()
            val process = builder.start()
            val outcome = LinkedBlockingQueue<Result<Pair<String, String>>>()
            Thread({
                var lastLine = ""
                runCatching {
                    process.inputStream.bufferedReader().forEachLine { raw ->
                        val line = raw.trim()
                        val found = parse(line)
                        if (found != null) {
                            outcome.offer(Result.success(found))
                            return@forEachLine
                        }
                        if (line.isNotEmpty()) {
                            lastLine = line
                            onLog(line)
                        }
                    }
                }
                if (outcome.isEmpty()) {
                    val reason = lastLine.ifBlank { UiText.get(R.string.ui_pomoschnik_turn_zavershilsya) }
                    outcome.offer(Result.failure<Pair<String, String>>(IllegalStateException(UiText.get(R.string.ui_akkaunt_vk_ne_vydal_turn, reason))))
                }
            }, "framecraft-turn-account").apply {
                isDaemon = true
                start()
            }
            val found = try {
                outcome.poll(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
                    ?.getOrThrow()
                    ?: error(UiText.get(R.string.ui_akkaunt_vk_ne_vydal_turn_vovremya))
            } catch (error: Throwable) {
                runCatching { process.destroyForcibly() }
                throw error
            }
            TurnAccountHelper(process, found.first, found.second)
        }
    }
}
