package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import com.jcraft.jsch.Session
import dev.framecraft.app.data.ManagedHost
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

object DeployQwdtt {
    private const val QWDTT_URL = "https://github.com/SpaceNeuroX/proxy-turn-vk-android/releases/download/v1.5.1/qwdtt-1.5.1-universal.apk"
    private const val QWDTT_SHA = "f2fd464e22083fa7e60c5d5fc83ab1596e2e35789e97ebe25fc9411c40ee5f9a"
    private const val CSQTT_URL = "https://github.com/ttrroyy/MRTT/releases/download/v2.5.0-legacy/CSQTT-universal.apk"
    private const val CSQTT_SHA = "bbc261eff2fce56b0ee774271416b0764b34ee16349e9e250ce3c8d45d660d0f"

    suspend fun run(env: DeployEnv, host: ManagedHost, uninstall: Boolean): DeployOutcome =
        env.withSession(host) { h, ssh ->
            if (h.kind == DeployKinds.QWDTT) runQwdtt(env, h, ssh, uninstall)
            else runCsqtt(env, h, ssh, uninstall)
        }

    private suspend fun runQwdtt(env: DeployEnv, h: ManagedHost, ssh: Session, uninstall: Boolean): DeployOutcome {
        val machine = env.exec(h, ssh, "uname -m", 30_000, root = false, quiet = true).second.trim()
        if (!uninstall && machine != "x86_64") throw IllegalStateException(UiText.get(R.string.ui_ofitsialnyy_qwdtt_ustanovschik_soderzhit_server))
        val probe = env.exec(h, ssh, DeployProtocol.qwdttForeignProbe(), 30_000, root = true, quiet = true)
        val foreign = DeployProtocol.qwdttForeign(probe.second).takeIf { probe.first == 0 }
            ?: throw IllegalStateException(UiText.get(R.string.ui_ne_udalos_proverit_chya_ustanovka_wdtt_na_server))
        if (foreign) throw IllegalStateException(
            UiText.get(R.string.ui_na_servere_ustanovlen_wdtt_plus_ili_hranyatsya_e),
        )
        val apk = env.download(QWDTT_URL, QWDTT_SHA)
        val script = DeployArtifacts.unzipEntry(apk, "assets/deploy.sh")
        DeploySsh.upload(ssh, "/tmp/deploy.sh", script)
        if (uninstall) {
            env.step(30, UiText.get(R.string.ui_udalenie_qwdtt))
            val result = env.exec(h, ssh, "bash /tmp/deploy.sh uninstall", 15 * 60_000L)
            if (result.first != 0) throw IllegalStateException(DeployProtocol.qwdttFailure(result.first, result.second))
            return DeployOutcome(h.copy(installed = false, profileLink = ""), true, UiText.get(R.string.ui_qwdtt_udalen), log = env.state.value.logs)
        }
        val binary = DeployArtifacts.unzipEntry(apk, "assets/server")
        if (!DeployProtocol.safeQwdttServer(binary)) throw IllegalStateException(UiText.get(R.string.ui_ustarevshiy_server_qwdtt_v_ustanovschike))
        env.step(30, UiText.get(R.string.ui_peredacha_faylov_na_vps))
        DeploySsh.upload(ssh, "/tmp/wdtt-server", binary, 448)
        DeploySsh.upload(ssh, "/tmp/wdtt-main.password", h.password.toByteArray())
        DeploySsh.upload(ssh, "/tmp/wdtt-admin.token", h.adminToken.toByteArray())
        DeploySsh.upload(ssh, "/tmp/wdtt-bot.token", "".toByteArray())
        val dns = DeployKinds.extraString(h, "dns1", "1.1.1.1") + "," + DeployKinds.extraString(h, "dns2", "1.0.0.1")
        val install = "env WDTT_DTLS_PORT=${h.dtlsPort} WDTT_WG_PORT=${DeployKinds.port(h, "wgPort")} " +
            "WDTT_RAW_PORT=${h.rawPort} WDTT_DIRECT_PORT=${DeployKinds.port(h, "directPort")} " +
            "WDTT_ADMIN_PORT=${h.adminPort} WDTT_SSH_PORT=${h.sshPort} " +
            "WDTT_ADMIN_ID=${DeployKinds.quote(DeployKinds.extraString(h, "adminId", "1"))} " +
            "WDTT_DNS_SERVERS=${DeployKinds.quote(dns)} bash /tmp/deploy.sh install"
        env.step(45, UiText.get(R.string.ui_ustanovka_i_zapusk_qwdtt))
        val result = env.exec(h, ssh, DeployProtocol.qwdttGuardedInstall(install), 30 * 60_000L)
        if (result.first != 0) throw IllegalStateException(DeployProtocol.qwdttFailure(result.first, result.second))
        if (!DeployProtocol.successful(DeployKinds.QWDTT, result.first, result.second)) throw IllegalStateException(UiText.get(R.string.ui_ustanovschik_ne_podtverdil_zapusk_qwdtt))
        val pin = Regex("WDTT_ADMIN_PIN\\|(sha256/[A-Za-z0-9+/=]+)").find(result.second)?.groupValues?.get(1).orEmpty()
        if (pin.isBlank()) throw IllegalStateException(UiText.get(R.string.ui_ne_poluchen_tls_otpechatok_paneli_qwdtt))
        val link = DeployKinds.qwdttLink(h.copy(adminPin = pin))
        val updated = h.copy(adminPin = pin, installed = true, profileLink = link, version = "1.5.1")
        return DeployOutcome(updated, true, UiText.get(R.string.ui_qwdtt_ustanovlen), config = link, log = env.state.value.logs)
    }

    private fun csqttEnvValue(value: String, docker: Boolean): String {
        val clean = value.replace("\n", " ").replace("\r", " ")
        return if (docker) clean else "\"" + clean.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    private suspend fun runCsqtt(env: DeployEnv, h: ManagedHost, ssh: Session, uninstall: Boolean): DeployOutcome {
        val machine = env.exec(h, ssh, "uname -m", 30_000, root = false, quiet = true).second.trim()
        val binaryName = when (machine) {
            "x86_64", "amd64" -> "assets/csqtt-linux-amd64"
            "aarch64", "arm64" -> "assets/csqtt-linux-arm64"
            "armv7l", "armv7" -> "assets/csqtt-linux-armv7"
            else -> if (uninstall) "assets/csqtt-linux-amd64" else throw IllegalStateException(UiText.get(R.string.ui_arhitektura_vps_ne_podderzhivaetsya, machine))
        }
        val apk = env.download(CSQTT_URL, CSQTT_SHA)
        val script = DeployArtifacts.unzipEntry(apk, "assets/deploy.sh")
        DeploySsh.upload(ssh, "/tmp/deploy.sh", script)
        val docker = DeployKinds.extraBool(h, "docker", false)
        val secretPath = DeployKinds.extraString(h, "secretPath")
        val envLine = "env CSQTT_PEER_PORT=${h.dtlsPort} CSQTT_WEB_PORT=${DeployKinds.port(h, "webPort")} " +
            "CSQTT_SSH_PORT=${h.sshPort} CSQTT_DEPLOY_MODE=${if (docker) "docker" else "systemd"} " +
            "CSQTT_PUBLIC_IP=${DeployKinds.quote(h.host)} CSQTT_WEB_SECRET_PATH=${DeployKinds.quote(secretPath)}"
        if (uninstall) {
            env.step(30, UiText.get(R.string.ui_udalenie_csqtt))
            val result = env.exec(h, ssh, "$envLine bash /tmp/deploy.sh uninstall", 15 * 60_000L)
            if (result.first != 0 && !result.second.contains("CSQTT_DEPLOY_OK")) {
                throw IllegalStateException(DeployProtocol.csqttFailure(result.first, result.second))
            }
            return DeployOutcome(h.copy(installed = false, profileLink = ""), true, UiText.get(R.string.ui_csqtt_udalen), log = env.state.value.logs)
        }
        val binary = DeployArtifacts.unzipEntry(apk, binaryName)
        env.step(30, UiText.get(R.string.ui_peredacha_faylov_na_vps))
        DeploySsh.upload(ssh, "/tmp/.csqtt-upload-server", binary, 448)
        val webUser = DeployKinds.extraString(h, "webUser", "admin")
        val webPass = DeployKinds.extraString(h, "webSecret")
        val webEnv = listOf(
            "CSQTT_WEB_USER" to webUser,
            "CSQTT_WEB_PASS" to webPass,
            "CSQTT_PUBLIC_IP" to h.host,
            "CSQTT_WEB_SECRET_PATH" to secretPath,
        ).joinToString("\n", postfix = "\n") { "${it.first}=${csqttEnvValue(it.second, docker)}" }
        DeploySsh.upload(ssh, "/tmp/.csqtt-upload-web.env", webEnv.toByteArray())
        DeploySsh.upload(ssh, "/tmp/.csqtt-upload-overrides.json", JSONObject().put("main_password", h.password).toString().toByteArray())
        env.step(45, UiText.get(R.string.ui_ustanovka_i_zapusk_csqtt))
        val result = env.exec(h, ssh, "$envLine bash /tmp/deploy.sh install", 30 * 60_000L)
        if (result.first != 0) throw IllegalStateException(DeployProtocol.csqttFailure(result.first, result.second))
        if (!DeployProtocol.successful(DeployKinds.CSQTT, result.first, result.second)) throw IllegalStateException(UiText.get(R.string.ui_ustanovschik_ne_podtverdil_zapusk_csqtt))
        val link = DeployKinds.csqttLink(h)
        val updated = h.copy(installed = true, profileLink = link, version = "2.5.0")
        return DeployOutcome(updated, true, UiText.get(R.string.ui_csqtt_ustanovlen), config = link, log = env.state.value.logs)
    }
}
