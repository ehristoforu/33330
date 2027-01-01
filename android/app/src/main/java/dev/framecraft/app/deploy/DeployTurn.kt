package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import com.jcraft.jsch.Session
import dev.framecraft.app.data.ManagedHost
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

object DeployTurn {
    private const val MRTT_URL = "https://github.com/ttrroyy/MRTT/releases/download/v2.6/mrtt_server-v2.6.tar.gz"
    private const val MRTT_SHA = "2dce5185a56729802e9f3c5051f8b8ed253921e79655ee97f28245e6a0d23599"
    private const val MRTT_PREFIX = "mrtt-server-v2.6/"
    private const val FREETURN_VERSION = "v5.1.0"
    private const val FREETURN_URL = "https://github.com/hackdiaz-dev/free-turn-proxy/releases/download/v5.1.0/install.sh"
    private const val FREETURN_SHA = "970c2a6dda802bc2ba58be8ad94e66e2d602fb0248c4c00003eba7b77eefe14b"
    private const val FREETURN_SCRIPT = "/opt/free-turn-proxy/install-framecraft.sh"

    suspend fun run(env: DeployEnv, host: ManagedHost, uninstall: Boolean): DeployOutcome =
        env.withSession(host) { h, ssh ->
            if (h.kind == DeployKinds.MRTT) runMrtt(env, h, ssh, uninstall)
            else runFreeturn(env, h, ssh, uninstall)
        }

    private fun arch(machine: String): String = when (machine.trim().lowercase()) {
        "x86_64", "amd64" -> "amd64"
        "aarch64", "arm64" -> "arm64"
        "armv7l", "armv7", "armhf" -> "armv7"
        else -> throw IllegalStateException(UiText.get(R.string.ui_arhitektura_vps_ne_podderzhivaetsya_mrtt, machine))
    }

    private fun pick(files: Map<String, ByteArray>, fileName: String): ByteArray =
        files[fileName] ?: files.entries.firstOrNull { it.key.endsWith("/$fileName") || it.key == "./$fileName" }?.value
            ?: throw IllegalStateException(UiText.get(R.string.ui_v_relize_mrtt_net_fayla, fileName))

    private fun mrttEnv(h: ManagedHost, dir: String): String {
        val dns = listOf(DeployKinds.extraString(h, "dns1", "1.1.1.1"), DeployKinds.extraString(h, "dns2", "1.0.0.1"))
            .filter { it.isNotBlank() }.joinToString(",").ifEmpty { "1.1.1.1,1.0.0.1" }
        return "env MRTT_UPLOAD_DIR=${DeployKinds.quote(dir)} MRTT_DNS_SERVERS=${DeployKinds.quote(dns)} " +
            "MRTT_DTLS_PORT=${h.dtlsPort} MRTT_RAW_PORT=${DeployKinds.port(h, "mrttRawPort")} " +
            "MRTT_ADMIN_PORT=${h.adminPort} MRTT_DOCKER=${if (DeployKinds.extraBool(h, "docker", false)) "1" else "0"} " +
            "MRTT_SSH_PORT=${h.sshPort} MRTT_DNS_TUNNEL_DOMAIN=${DeployKinds.quote(DeployKinds.extraString(h, "mdttDomain"))}"
    }

    private suspend fun runMrtt(env: DeployEnv, h: ManagedHost, ssh: Session, uninstall: Boolean): DeployOutcome {
        val machine = env.exec(h, ssh, "uname -m", 30_000, root = false, quiet = true).second.trim()
        val archName = if (uninstall) "" else arch(machine)
        env.step(5, UiText.get(R.string.ui_zagruzka_faylov_mrtt))
        val tar = DeployArtifacts.gunzip(env.download(MRTT_URL, MRTT_SHA))
        val names = mutableSetOf("deploy.sh")
        if (!uninstall) {
            names.add("mrtt-server-linux-$archName")
            if (DeployKinds.extraString(h, "mdttDomain").isNotBlank()) names.add("mdtt-server-linux-$archName")
        }
        val files = DeployArtifacts.untar(tar, MRTT_PREFIX, names)
        val dir = env.exec(h, ssh, "mktemp -d /tmp/mrtt-deploy.XXXXXXXX", 30_000, root = false, quiet = true).second.trim()
        if (!Regex("/tmp/mrtt-deploy\\.[A-Za-z0-9]{8}").matches(dir)) throw IllegalStateException(UiText.get(R.string.ui_ne_udalos_sozdat_vremennuyu_papku_na_vps))
        try {
            DeploySsh.upload(ssh, "$dir/deploy.sh", pick(files, "deploy.sh"))
            if (!uninstall) {
                currentCoroutineContext().ensureActive()
                env.step(15, UiText.get(R.string.ui_peredacha_faylov_mrtt))
                DeploySsh.upload(ssh, "$dir/mrtt-server", pick(files, "mrtt-server-linux-$archName"), 448)
                DeploySsh.upload(ssh, "$dir/mrtt-admin.token", h.adminToken.toByteArray())
                DeploySsh.upload(ssh, "$dir/mrtt-main.password", h.password.toByteArray())
                val domain = DeployKinds.extraString(h, "mdttDomain")
                if (domain.isNotBlank()) DeploySsh.upload(ssh, "$dir/mdtt-server", pick(files, "mdtt-server-linux-$archName"), 448)
            }
            val envLine = mrttEnv(h, dir)
            val script = DeployKinds.quote("$dir/deploy.sh")
            if (uninstall) {
                env.step(30, UiText.get(R.string.ui_udalenie_mrtt))
                val result = env.exec(h, ssh, "$envLine bash $script uninstall", 15 * 60_000L)
                if (result.first != 0) throw IllegalStateException(DeployProtocol.mrttFailure(result.second))
                return DeployOutcome(h.copy(installed = false, profileLink = ""), true, UiText.get(R.string.ui_mrtt_udalen), log = env.state.value.logs)
            }
            env.step(25, UiText.get(R.string.ui_ustanovka_mrtt))
            val result = env.exec(h, ssh, "$envLine bash $script install", 30 * 60_000L)
            if (!DeployProtocol.successful(DeployKinds.MRTT, result.first, result.second)) {
                throw IllegalStateException(DeployProtocol.mrttFailure(result.second))
            }
            val pin = Regex("(?m)^MRTT_ADMIN_PIN\\|(sha256/[A-Za-z0-9+/=]{44})\\s*$").find(result.second)?.groupValues?.get(1).orEmpty()
            if (pin.isBlank()) throw IllegalStateException(UiText.get(R.string.ui_ne_poluchen_tls_otpechatok_api_mrtt))
            val dnsKey = Regex("(?m)^MRTT_DNS_KEY\\|([0-9a-f]{32})\\s*$").find(result.second)?.groupValues?.get(1).orEmpty()
            val withKey = DeployKinds.withExtra(h.copy(adminPin = pin), "mdttKey" to dnsKey)
            val link = DeployProtocol.mrttLink(withKey)
            val updated = withKey.copy(installed = true, profileLink = link, version = "2.6")
            return DeployOutcome(updated, true, UiText.get(R.string.ui_mrtt_ustanovlen), config = link, log = env.state.value.logs)
        } finally {
            runCatching { env.exec(h, ssh, "rm -rf ${DeployKinds.quote(dir)}", 30_000, root = false, quiet = true) }
        }
    }

    private fun freeturnArgs(h: ManagedHost, uninstall: Boolean): List<String> {
        if (uninstall) return listOf("uninstall", "--target=all", "--purge")
        val args = mutableListOf(
            "apply",
            "--method=" + DeployKinds.extraString(h, "ftMethod", "docker"),
            "--backend=" + DeployKinds.extraString(h, "ftBackend", "new"),
            "--host=" + h.host,
            "--listen-port=" + h.dtlsPort,
        )
        if (DeployKinds.extraString(h, "ftBackend", "new") == "external") {
            args.add("--connect=" + DeployKinds.extraString(h, "ftConnect"))
            args.add("--mode=" + DeployKinds.extraString(h, "ftMode", "udp"))
        } else {
            args.add("--wg-port=" + DeployKinds.port(h, "wgPort"))
        }
        args.add("--obf-profile=" + DeployKinds.extraString(h, "ftObf", "rtpopus3"))
        args.add("--version=$FREETURN_VERSION")
        return args
    }

    private fun freeturnData(output: String): JSONObject {
        val answer = output.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("{\"proto\"") }
            ?: throw IllegalStateException(UiText.get(R.string.ui_ustanovschik_freeturn_ne_vernul_otvet))
        val json = JSONObject(answer)
        if (json.optString("result") != "ok") throw IllegalStateException(json.optString("msg").ifBlank { json.optString("code") })
        return json.optJSONObject("data") ?: JSONObject()
    }

    private suspend fun runFreeturn(env: DeployEnv, h: ManagedHost, ssh: Session, uninstall: Boolean): DeployOutcome {
        env.step(10, UiText.get(R.string.ui_zagruzka_ustanovschika_freeturn))
        val installer = env.download(FREETURN_URL, FREETURN_SHA)
        DeploySsh.upload(ssh, "/tmp/.freeturn-install.sh", installer)
        val target = DeployKinds.quote(FREETURN_SCRIPT)
        val prepare = "install -D -m 0700 /tmp/.freeturn-install.sh $target && rm -f /tmp/.freeturn-install.sh && bash $target"
        val arguments = freeturnArgs(h, uninstall).joinToString(" ") { DeployKinds.quote(it) }
        env.step(25, if (uninstall) UiText.get(R.string.ui_udalenie_freeturn) else UiText.get(R.string.ui_ustanovka_freeturn))
        val result = env.exec(h, ssh, "$prepare $arguments", 30 * 60_000L, quiet = true)
        val data = freeturnData(result.second)
        if (uninstall) {
            return DeployOutcome(h.copy(installed = false, profileLink = ""), true, UiText.get(R.string.ui_freeturn_udalen), log = env.state.value.logs)
        }
        val link = data.optJSONObject("owner")?.optString("link").orEmpty()
        if (link.isBlank()) throw IllegalStateException(UiText.get(R.string.ui_ustanovschik_freeturn_ne_vernul_ssylku))
        env.log(UiText.get(R.string.ui_server_ustanovlen_dobavte_ssylku_na_zvonok_vk_v))
        val updated = h.copy(installed = true, profileLink = link)
        return DeployOutcome(updated, true, UiText.get(R.string.ui_freeturn_ustanovlen), config = link, log = env.state.value.logs)
    }
}
