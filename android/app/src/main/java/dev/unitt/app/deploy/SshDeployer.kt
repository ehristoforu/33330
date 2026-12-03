package dev.unitt.app.deploy

import android.content.Context
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import dev.unitt.app.data.ManagedHost
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64

data class DeployResult(
    val ok: Boolean,
    val pin: String = "",
    val version: String = "",
    val log: String = "",
    val error: String = "",
)

object SshDeployer {
    fun deploy(
        ctx: Context,
        host: ManagedHost,
        password: String,
        rawPort: Int,
        dtlsPort: Int,
        dns: String,
    ): DeployResult {
        val out = StringBuilder()
        var session: Session? = null
        try {
            val jsch = JSch()
            if (host.sshKey.isNotBlank()) {
                jsch.addIdentity("unitt", host.sshKey.toByteArray(), null, null)
            }
            session = jsch.getSession(host.sshUser, host.host, host.sshPort)
            if (host.sshKey.isBlank()) session.setPassword(host.sshPassword.ifBlank { password })
            session.setConfig("StrictHostKeyChecking", "no")
            session.setConfig("PreferredAuthentications", if (host.sshKey.isNotBlank()) "publickey" else "password,keyboard-interactive")
            session.connect(15000)

            val key = session.hostKey ?: ByteArray(0)
            val pin = "sha256/" + Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(key),
            )
            if (host.hostPin.isNotBlank() && host.hostPin != pin) {
                return DeployResult(false, error = "SSH host key changed (possible MITM)")
            }

            val arch = exec(session, "uname -m").trim()
            val asset = when {
                arch.contains("x86_64") || arch.contains("amd64") -> "unitt-server-linux-amd64"
                arch.contains("aarch64") || arch.contains("arm64") -> "unitt-server-linux-arm64"
                else -> return DeployResult(false, error = "unsupported arch: $arch")
            }
            val staged = "/tmp/unitt-" + System.currentTimeMillis()
            exec(session, "mkdir -p $staged && chmod 700 $staged")

            val sftp = session.openChannel("sftp") as ChannelSftp
            sftp.connect()
            ctx.assets.open("install.sh").use { sftp.put(it, "$staged/install.sh") }
            ctx.assets.open(asset).use { sftp.put(it, "$staged/unitt-server") }
            sftp.disconnect()

            val cmd = buildString {
                append("cd $staged && chmod 700 install.sh unitt-server && ")
                append("UNITT_BIN=$staged/unitt-server ")
                append("UNITT_PUBLIC_HOST=${shell(host.host)} ")
                append("UNITT_RAW_PORT=$rawPort UNITT_DTLS_PORT=$dtlsPort ")
                append("UNITT_DNS=${shell(dns)} ")
                append("UNITT_PASSWORD=${shell(password)} ")
                append("bash install.sh install")
            }
            val log = exec(session, cmd)
            out.append(log)
            val pinOut = Regex("UNITT_PIN\\|(sha256/[A-Za-z0-9+/=]+)").find(log)?.groupValues?.get(1).orEmpty()
            val ver = Regex("UNITT_VERSION\\|([^\\s]+)").find(log)?.groupValues?.get(1).orEmpty()
            exec(session, "rm -rf $staged")
            return DeployResult(
                ok = log.contains("UNITT_OK"),
                pin = pinOut.ifBlank { pin },
                version = ver,
                log = log,
                error = if (log.contains("UNITT_OK")) "" else "installer did not finish",
            )
        } catch (e: Exception) {
            return DeployResult(false, log = out.toString(), error = e.message ?: e.javaClass.simpleName)
        } finally {
            runCatching { session?.disconnect() }
        }
    }

    private fun exec(session: Session, cmd: String): String {
        val ch = session.openChannel("exec") as ChannelExec
        ch.setCommand(cmd)
        val out = ByteArrayOutputStream()
        ch.setInputStream(out)
        ch.setOutputStream(out)
        ch.setErrStream(out)
        ch.connect()
        while (!ch.isClosed) Thread.sleep(100)
        ch.disconnect()
        return out.toString("UTF-8")
    }

    private fun shell(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
