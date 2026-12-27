package dev.framecraft.app.deploy

import android.content.Context
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import dev.framecraft.app.data.ManagedHost
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64

data class DeployResult(
    val ok: Boolean,
    val pin: String = "",
    val adminPin: String = "",
    val adminToken: String = "",
    val version: String = "",
    val log: String = "",
    val error: String = "",
)

object SshDeployer {
    fun deploy(
        ctx: Context,
        host: ManagedHost,
        sshPassword: String,
        connectionPassword: String,
        rawPort: Int,
        dtlsPort: Int,
        dns: String,
    ): DeployResult {
        val out = StringBuilder()
        var session: Session? = null
        try {
            val effectiveSshPass = host.sshPassword.ifBlank { sshPassword }
            val effectiveConnPass = connectionPassword.ifBlank { host.password }
            session = openSession(host, effectiveSshPass)

            val rawHostKey = runCatching {
                val k = session.hostKey?.key.orEmpty()
                Base64.getDecoder().decode(k)
            }.getOrElse { (session.hostKey?.key.orEmpty()).toByteArray() }
            val sshPin = "sha256/" + Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(rawHostKey),
            )
            if (host.hostPin.isNotBlank() && host.hostPin != sshPin) {
                return DeployResult(false, error = "SSH host key изменился (возможна MITM-атака)")
            }

            val arch = exec(session, "uname -m").trim()
            val asset = when {
                arch.contains("x86_64") || arch.contains("amd64") -> "framecraft-server-linux-amd64"
                arch.contains("aarch64") || arch.contains("arm64") -> "framecraft-server-linux-arm64"
                else -> return DeployResult(false, error = "Неподдерживаемая архитектура: $arch")
            }
            val staged = "/tmp/framecraft-" + System.currentTimeMillis()
            exec(session, "mkdir -p $staged && chmod 700 $staged")

            val sftp = session.openChannel("sftp") as? ChannelSftp
                ?: return DeployResult(false, log = out.toString(), error = "SSH: канал sftp не открылся")
            sftp.connect(15000)
            ctx.assets.open("install.sh").use { sftp.put(it, "$staged/install.sh") }
            val binBytes = ctx.assets.open(asset).use { it.readBytes() }
            val sha = MessageDigest.getInstance("SHA-256").digest(binBytes)
                .joinToString("") { "%02x".format(it) }
            binBytes.inputStream().use { sftp.put(it, "$staged/framecraft-server") }
            if (effectiveConnPass.isNotBlank()) {
                effectiveConnPass.toByteArray(Charsets.UTF_8).inputStream()
                    .use { sftp.put(it, "$staged/password") }
            }
            sftp.disconnect()

            val cmd = buildString {
                append("cd $staged && chmod 700 install.sh framecraft-server && ")
                append("[ -f password ] && chmod 600 password; ")
                append("FRAMECRAFT_BIN=$staged/framecraft-server ")
                append("FRAMECRAFT_PUBLIC_HOST=${shell(host.host)} ")
                append("FRAMECRAFT_RAW_PORT=$rawPort FRAMECRAFT_DTLS_PORT=$dtlsPort ")
                append("FRAMECRAFT_ADMIN_PORT=${host.adminPort.takeIf { it > 0 } ?: 56002} ")
                append("FRAMECRAFT_DNS=${shell(dns)} FRAMECRAFT_SHA256=$sha FRAMECRAFT_EMIT_ADMIN_TOKEN=1 ")
                if (effectiveConnPass.isNotBlank()) {
                    append("FRAMECRAFT_PASSWORD_FILE=$staged/password ")
                }
                append("bash install.sh install")
            }
            val log = exec(session, cmd)
            out.append(log)
            val adminPinOut = Regex("FRAMECRAFT_PIN\\|(sha256/[A-Za-z0-9+/=]+)").find(log)?.groupValues?.get(1).orEmpty()
            val adminTokenOut = Regex("FRAMECRAFT_ADMIN_TOKEN\\|([^\\s]+)").find(log)?.groupValues?.get(1).orEmpty()
            val ver = Regex("FRAMECRAFT_VERSION\\|([^\\s]+)").find(log)?.groupValues?.get(1).orEmpty()
            runCatching { exec(session, "rm -rf $staged") }
            val errLine = Regex("FRAMECRAFT_ERROR\\|([^\\n]+)").find(log)?.groupValues?.get(1).orEmpty()
            return DeployResult(
                ok = log.contains("FRAMECRAFT_OK"),
                pin = sshPin,
                adminPin = adminPinOut,
                adminToken = adminTokenOut,
                version = ver,
                log = log,
                error = if (log.contains("FRAMECRAFT_OK")) "" else errLine.ifBlank { "Установщик не завершился успешно" },
            )
        } catch (e: Exception) {
            return DeployResult(false, log = out.toString(), error = e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { session?.disconnect() }
        }
    }

    fun uninstall(ctx: Context, host: ManagedHost): DeployResult {
        val out = StringBuilder()
        var session: Session? = null
        try {
            session = openSession(host)
            val staged = "/tmp/framecraft-uninstall-" + System.currentTimeMillis()
            exec(session, "mkdir -p $staged && chmod 700 $staged")
            val sftp = session.openChannel("sftp") as? ChannelSftp
                ?: return DeployResult(false, error = "SSH: канал sftp не открылся")
            sftp.connect(15000)
            ctx.assets.open("install.sh").use { sftp.put(it, "$staged/install.sh") }
            sftp.disconnect()
            val log = exec(session, "cd $staged && chmod 700 install.sh && bash install.sh uninstall")
            out.append(log)
            runCatching { exec(session, "rm -rf $staged") }
            val ok = log.contains("FRAMECRAFT_UNINSTALL_OK")
            val errLine = Regex("FRAMECRAFT_ERROR\\|([^\\n]+)").find(log)?.groupValues?.get(1).orEmpty()
            return DeployResult(ok = ok, log = log, error = if (ok) "" else errLine.ifBlank { "Удаление не завершилось успешно" })
        } catch (e: Exception) {
            return DeployResult(false, log = out.toString(), error = e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { session?.disconnect() }
        }
    }


    internal fun openSession(host: ManagedHost, sshPasswordOverride: String = ""): Session {
        val jsch = JSch()
        if (host.sshKey.isNotBlank()) {
            jsch.addIdentity("framecraft", host.sshKey.toByteArray(Charsets.UTF_8), null, null)
        }
        val session = jsch.getSession(host.sshUser.ifBlank { "root" }, host.host, host.sshPort.takeIf { it > 0 } ?: 22)
        val pass = host.sshPassword.ifBlank { sshPasswordOverride }
        if (host.sshKey.isBlank() && pass.isNotBlank()) {
            session.setPassword(pass)
        }
        session.setConfig("StrictHostKeyChecking", "no")
        session.setConfig(
            "PreferredAuthentications",
            if (host.sshKey.isNotBlank()) "publickey,password,keyboard-interactive" else "password,keyboard-interactive",
        )
        session.connect(15000)
        return session
    }

    internal fun exec(session: Session, cmd: String): String {
        val ch = session.openChannel("exec") as? ChannelExec
            ?: throw IllegalStateException("SSH: канал exec не открылся")
        ch.setCommand(cmd)
        val out = ByteArrayOutputStream()
        ch.setOutputStream(out)
        ch.setErrStream(out)
        ch.connect(15000)
        val deadline = System.currentTimeMillis() + 10 * 60_000L
        try {
            while (!ch.isClosed) {
                if (System.currentTimeMillis() > deadline) break
                try {
                    Thread.sleep(100)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        } finally {
            runCatching { ch.disconnect() }
        }
        return out.toString("UTF-8")
    }

    internal fun shell(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
