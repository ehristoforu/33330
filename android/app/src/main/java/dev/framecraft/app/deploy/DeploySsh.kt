package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.util.Base64
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import dev.framecraft.app.data.ManagedHost
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

class DeploySshException(message: String, val hostKey: String = "") : Exception(message)

object DeploySsh {
    fun fingerprint(key: ByteArray): String =
        "SHA256:" + Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(key), Base64.NO_WRAP or Base64.NO_PADDING)

    fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

    fun connect(host: ManagedHost, timeoutMs: Int = 25_000): Session {
        val jsch = JSch()
        if (host.sshKey.isNotBlank()) {
            val pass = host.keyPassword.takeIf { it.isNotEmpty() }?.toByteArray()
            jsch.addIdentity("framecraft", host.sshKey.toByteArray(Charsets.UTF_8), null, pass)
        }
        var seenKey = ""
        jsch.setHostKeyRepository(object : HostKeyRepository {
            override fun check(hostName: String, key: ByteArray): Int {
                val fp = fingerprint(key)
                seenKey = fp
                if (host.hostPin.isBlank()) return HostKeyRepository.OK
                return if (host.hostPin == fp) HostKeyRepository.OK else HostKeyRepository.CHANGED
            }
            override fun add(hostkey: HostKey?, userinfo: UserInfo?) {}
            override fun remove(host: String?, type: String?) {}
            override fun remove(host: String?, type: String?, key: ByteArray?) {}
            override fun getKnownHostsRepositoryID() = "FrameCraft servers"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        })
        val session = jsch.getSession(host.sshUser.ifBlank { "root" }, host.host, host.sshPort.takeIf { it > 0 } ?: 22)
        session.setConfig("StrictHostKeyChecking", "yes")
        session.setConfig(
            "PreferredAuthentications",
            if (host.sshKey.isNotBlank()) "publickey,password,keyboard-interactive" else "password,keyboard-interactive",
        )
        if (host.sshKey.isBlank() && host.sshPassword.isNotBlank()) session.setPassword(host.sshPassword)
        session.setServerAliveInterval(15_000)
        session.setServerAliveCountMax(4)
        try {
            session.connect(timeoutMs)
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            if (msg.contains("HostKey", ignoreCase = true) || msg.contains("reject", ignoreCase = true)) {
                throw DeploySshException(UiText.get(R.string.ui_ssh_host_key_izmenilsya_vozmozhna_mitm_ataka), seenKey)
            }
            throw DeploySshException("SSH: ${msg.ifBlank { e.javaClass.simpleName }}", seenKey)
        }
        return session
    }

    fun currentFingerprint(session: Session): String {
        val raw = runCatching { session.hostKey?.key }.getOrNull().orEmpty()
        if (raw.isBlank()) return ""
        val bytes = runCatching { Base64.decode(raw, Base64.DEFAULT) }.getOrElse { raw.toByteArray() }
        return fingerprint(bytes)
    }

    fun root(command: String): String =
        "if [ \"\$(id -u)\" = 0 ]; then bash -c ${quote(command)}; else sudo -S -p '' bash -c ${quote(command)}; fi"

    suspend fun exec(
        session: Session,
        command: String,
        timeoutMs: Long = 30 * 60_000L,
        sudoPassword: String = "",
        root: Boolean = false,
        onLine: ((String) -> Unit)? = null,
    ): Pair<Int, String> {
        val channel = session.openChannel("exec") as ChannelExec
        val actual = if (root) DeploySsh.root(command) else command
        channel.setCommand("$actual 2>&1")
        if (root && sudoPassword.isNotBlank()) {
            channel.setInputStream(ByteArrayInputStream((sudoPassword + "\n").toByteArray(Charsets.UTF_8)))
        }
        val input = channel.inputStream
        val output = StringBuilder()
        var pending = ""
        val deadline = System.currentTimeMillis() + timeoutMs
        val buffer = ByteArray(8192)
        try {
            channel.connect(20_000)
            while (true) {
                currentCoroutineContext().ensureActive()
                if (System.currentTimeMillis() > deadline) throw DeploySshException(UiText.get(R.string.ui_prevysheno_vremya_ozhidaniya_ssh_komandy))
                var readAny = false
                while (input.available() > 0) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    readAny = true
                    val part = String(buffer, 0, count, Charsets.UTF_8)
                    output.append(part)
                    pending += part
                    while (pending.contains('\n')) {
                        val line = pending.substringBefore('\n')
                        pending = pending.substringAfter('\n')
                        onLine?.invoke(line)
                    }
                    if (output.length > 1_500_000) output.delete(0, output.length - 800_000)
                }
                if (channel.isClosed && input.available() == 0) break
                if (!readAny) delay(90)
            }
            if (pending.isNotBlank()) onLine?.invoke(pending)
            return channel.exitStatus to output.toString()
        } finally {
            runCatching { channel.disconnect() }
        }
    }

    suspend fun execStdin(
        session: Session,
        command: String,
        stdin: ByteArray,
        timeoutMs: Long = 60_000L,
        onLine: ((String) -> Unit)? = null,
    ): Pair<Int, String> {
        val channel = session.openChannel("exec") as ChannelExec
        channel.setCommand("$command 2>&1")
        channel.setInputStream(ByteArrayInputStream(stdin))
        val input = channel.inputStream
        val output = StringBuilder()
        var pending = ""
        val deadline = System.currentTimeMillis() + timeoutMs
        val buffer = ByteArray(8192)
        try {
            channel.connect(20_000)
            while (true) {
                currentCoroutineContext().ensureActive()
                if (System.currentTimeMillis() > deadline) throw DeploySshException(UiText.get(R.string.ui_prevysheno_vremya_ozhidaniya_ssh_komandy))
                var readAny = false
                while (input.available() > 0) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    readAny = true
                    val part = String(buffer, 0, count, Charsets.UTF_8)
                    output.append(part)
                    pending += part
                    while (pending.contains('\n')) {
                        val line = pending.substringBefore('\n')
                        pending = pending.substringAfter('\n')
                        onLine?.invoke(line)
                    }
                    if (output.length > 1_500_000) output.delete(0, output.length - 800_000)
                }
                if (channel.isClosed && input.available() == 0) break
                if (!readAny) delay(90)
            }
            if (pending.isNotBlank()) onLine?.invoke(pending)
            return channel.exitStatus to output.toString()
        } finally {
            runCatching { channel.disconnect() }
        }
    }

    suspend fun upload(session: Session, path: String, bytes: ByteArray, mode: Int = 384) {
        val sftp = session.openChannel("sftp") as ChannelSftp
        sftp.connect(20_000)
        try {
            ByteArrayInputStream(bytes).use { sftp.put(it, path) }
            sftp.chmod(mode, path)
        } finally {
            runCatching { sftp.disconnect() }
        }
    }

    suspend fun download(session: Session, path: String): ByteArray? {
        val sftp = session.openChannel("sftp") as ChannelSftp
        sftp.connect(20_000)
        try {
            val out = ByteArrayOutputStream()
            sftp.get(path, out)
            return out.toByteArray()
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { sftp.disconnect() }
        }
    }
}
