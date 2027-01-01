package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import com.jcraft.jsch.Session
import dev.framecraft.app.data.ManagedHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DeployState(
    val serverId: String = "",
    val running: Boolean = false,
    val percent: Int = 0,
    val step: String = "",
    val logs: String = "",
    val config: String = "",
    val error: String = "",
)

data class DeployOutcome(
    val host: ManagedHost,
    val ok: Boolean,
    val message: String = "",
    val config: String = "",
    val log: String = "",
)

class DeployEnv(
    val ctx: Context,
    val state: MutableStateFlow<DeployState>,
) {
    fun log(line: String) {
        state.update { it.copy(logs = (it.logs + line + "\n").takeLast(240_000)) }
    }

    fun step(percent: Int, text: String) {
        state.update { it.copy(percent = percent.coerceIn(0, 100), step = text) }
    }

    fun redact(host: ManagedHost, text: String): String {
        var result = text
        for (secret in listOf(host.sshPassword, host.password, host.adminToken, host.sudoPassword, host.keyPassword)) {
            if (secret.length >= 3) result = result.replace(secret, UiText.get(R.string.ui_skryto))
        }
        return result.replace(Regex("\\u001B\\[[0-9;]*[A-Za-z]"), "")
    }

    suspend fun exec(
        host: ManagedHost,
        ssh: Session,
        command: String,
        timeoutMs: Long = 30 * 60_000L,
        root: Boolean = true,
        quiet: Boolean = false,
    ): Pair<Int, String> {
        val kind = host.kind
        var logBuf = StringBuilder()
        val result = DeploySsh.exec(
            session = ssh,
            command = command,
            timeoutMs = timeoutMs,
            sudoPassword = host.sudoPassword.ifBlank { host.sshPassword },
            root = root,
        ) { line ->
            val clean = redact(host, line)
            val stage = DeployProtocol.progress(kind, clean)
            if (stage != null) {
                step(stage.first, stage.second)
            } else if (!quiet) {
                if (!clean.startsWith("WDTT_DEPLOY_") && !clean.startsWith("MRTT_DEPLOY_") &&
                    !clean.startsWith("CSQTT_DEPLOY_") && !clean.startsWith("MRTT_DNS_KEY|")
                ) log(clean)
            }
            logBuf.append(line).append('\n')
        }
        return result
    }

    fun download(url: String, sha: String): ByteArray {
        step(5, UiText.get(R.string.ui_zagruzka_ustanovschika))
        return DeployArtifacts.download(ctx, url, sha) { p, s -> step(p, s) }.bytes
    }

    suspend fun withSession(host: ManagedHost, block: suspend (ManagedHost, Session) -> DeployOutcome): DeployOutcome {
        currentCoroutineContext().ensureActive()
        step(2, UiText.get(R.string.ui_podklyuchenie_po_ssh))
        val ssh = DeploySsh.connect(host)
        try {
            val pin = host.hostPin.ifBlank { DeploySsh.currentFingerprint(ssh) }
            val pinned = host.copy(hostPin = pin)
            val machine = exec(pinned, ssh, "uname -m", 30_000, root = false, quiet = true).second.trim()
            log("VPS ${pinned.host}: $machine")
            return block(pinned, ssh)
        } finally {
            runCatching { ssh.disconnect() }
        }
    }
}

object DeployEngine {
    val state = MutableStateFlow(DeployState())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var active: Session? = null

    fun cancel() {
        val current = state.value
        if (!current.running) return
        state.update { it.copy(step = UiText.get(R.string.ui_ostanovka)) }
        job?.cancel()
        scope.launch { runCatching { active?.disconnect() } }
    }

    fun start(
        ctx: Context,
        server: ManagedHost,
        uninstall: Boolean = false,
        removeData: Boolean = false,
        siblings: List<ManagedHost> = emptyList(),
        onDone: (DeployOutcome) -> Unit,
    ) {
        if (state.value.running) return
        state.value = DeployState(serverId = server.id, running = true, step = if (uninstall) UiText.get(R.string.ui_udalenie) else UiText.get(R.string.ui_podklyuchenie_ffa9d5))
        val env = DeployEnv(ctx.applicationContext, state)
        job = scope.launch {
            var outcome: DeployOutcome? = null
            try {
                val invalid = DeployKinds.validate(server, !uninstall)
                    ?: if (uninstall) null else DeployBundle.portConflict(server, siblings)
                if (invalid != null) {
                    outcome = DeployOutcome(server, false, invalid)
                    env.log(UiText.get(R.string.ui_oshibka_523167, invalid))
                    env.step(0, UiText.get(R.string.ui_oshibka_proverki_2ab0af))
                } else {
                    outcome = when (server.kind) {
                        DeployKinds.QWDTT, DeployKinds.CSQTT -> DeployQwdtt.run(env, server, uninstall)
                        DeployKinds.MRTT, DeployKinds.FREETURN -> DeployTurn.run(env, server, uninstall)
                        DeployKinds.WDTT_PLUS -> DeployWdttPlus.run(env, server, uninstall, removeData)
                        DeployKinds.OPENFLUX, DeployKinds.OPENFLUX_KEY -> DeployOpenFlux.run(env, server, uninstall)
                        DeployKinds.OLCRTC -> DeployOlcrtc.run(env, server, uninstall)
                        else -> DeployOutcome(server, false, UiText.get(R.string.ui_neizvestnyy_tip_servera))
                    }
                }
            } catch (e: CancellationException) {
                val text = UiText.get(R.string.ui_operatsiya_ostanovlena_uzhe_vypolnennye_shagi_na)
                env.log(text)
                env.step(state.value.percent, UiText.get(R.string.ui_ostanovleno))
                outcome = DeployOutcome(server, false, text, log = state.value.logs)
            } catch (e: Exception) {
                val text = env.redact(server, e.message ?: e.javaClass.simpleName)
                env.log(UiText.get(R.string.ui_oshibka_523167, text))
                env.step(state.value.percent, UiText.get(R.string.ui_oshibka))
                outcome = DeployOutcome(server, false, text, log = state.value.logs)
            } finally {
                active = null
                val finalOutcome = outcome ?: DeployOutcome(server, false, UiText.get(R.string.ui_net_rezultata_51a21c))
                if (finalOutcome.ok) {
                    env.step(100, if (uninstall) UiText.get(R.string.ui_udalenie_zaversheno) else UiText.get(R.string.ui_ustanovka_zavershena))
                    state.update { it.copy(config = finalOutcome.config) }
                }
                state.update { it.copy(running = false, error = if (finalOutcome.ok) "" else finalOutcome.message) }
                val withLog = finalOutcome.copy(log = state.value.logs)
                runCatching { onDone(withLog) }
            }
        }
    }
}
