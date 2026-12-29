package dev.framecraft.app.deploy

import com.jcraft.jsch.Session
import dev.framecraft.app.data.ManagedHost
import org.json.JSONObject
import java.security.SecureRandom

object DeployOpenFlux {
    private fun randomHex(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    suspend fun run(env: DeployEnv, host: ManagedHost, uninstall: Boolean): DeployOutcome =
        env.withSession(host) { h, ssh ->
            if (uninstall) uninstall(env, h, ssh) else install(env, h, ssh)
        }

    private suspend fun uploadAsset(env: DeployEnv, ssh: Session, name: String, path: String) {
        val bytes = env.ctx.assets.open(name).use { it.readBytes() }
        DeploySsh.upload(ssh, path, bytes, 448)
    }

    private suspend fun uninstall(env: DeployEnv, h: ManagedHost, ssh: Session): DeployOutcome {
        env.step(20, "Удаление OpenFlux")
        uploadAsset(env, ssh, "openflux-uninstall.sh", "/tmp/openflux-uninstall.sh")
        val result = env.exec(
            h, ssh,
            "CONFIRM=yes NO_BACKUP=y bash /tmp/openflux-uninstall.sh",
            30 * 60_000L, quiet = true,
        )
        if (result.first != 0) throw IllegalStateException("Удаление OpenFlux завершилось с кодом ${result.first}")
        return DeployOutcome(h.copy(installed = false), true, "OpenFlux удалён", log = env.state.value.logs)
    }

    private suspend fun install(env: DeployEnv, h: ManagedHost, ssh: Session): DeployOutcome {
        env.step(10, "Подготовка установщика OpenFlux")
        uploadAsset(env, ssh, "openflux-install.sh", "/tmp/openflux-install.sh")
        val tls = DeployKinds.extraString(h, "tlsMode", "ip")
        val domain = DeployKinds.extraString(h, "domain")
        val email = DeployKinds.extraString(h, "leEmail")
        val httpsPort = DeployKinds.extraInt(h, "httpsPort", 443)
        val dbPass = DeployKinds.extraString(h, "dbPassword").ifBlank { randomHex(24) }
        val vars = linkedMapOf(
            "OPENFLUX_NONINTERACTIVE" to "1",
            "TLS_MODE" to tls,
            "HTTPS_PORT" to httpsPort.toString(),
            "RESERVE_PORT_80" to "n",
            "WEB_PANEL" to if (DeployKinds.extraBool(h, "webPanel", true)) "y" else "n",
            "REGISTER_NODE" to "y",
            "NODE_NAME" to "node-1",
            "NODE_MAX_KEYS" to "999999",
            "RUN_NODE_HERE" to "y",
            "ADMIN_TOKEN" to h.adminToken,
            "DB_PASSWORD" to dbPass,
            "SERVER_IP" to h.host,
            "OPENFLUX_LANG" to "ru",
        )
        if (tls == "domain") {
            vars["DOMAIN"] = domain
            vars["LE_EMAIL"] = email
        }
        val envLine = vars.entries.joinToString(" ") { "${it.key}=${DeployKinds.quote(it.value)}" }
        env.step(25, "Установка OpenFlux (5–15 минут)")
        val result = env.exec(h, ssh, "$envLine bash /tmp/openflux-install.sh", 30 * 60_000L, quiet = true)
        if (result.first != 0) {
            val tail = result.second.lines().filter { it.isNotBlank() }.takeLast(8).joinToString("\n")
            throw IllegalStateException("Установка OpenFlux не удалась (код ${result.first})${if (tail.isBlank()) "" else ":\n$tail"}")
        }
        val data = DeployArtifacts.parseOpenFluxResult(result.second)
        val panelUrl = data.optString("panel_url")
        val adminToken = data.optString("admin_token").ifBlank { h.adminToken }
        val nodeToken = data.optString("node_token")
        env.log("OpenFlux установлен: $panelUrl")
        var updated = DeployKinds.withExtra(
            h.copy(adminToken = adminToken, installed = true),
            "panelUrl" to panelUrl,
            "nodeToken" to nodeToken,
            "dbPassword" to dbPass,
        )
        var link = ""
        if (h.kind == DeployKinds.OPENFLUX_KEY) {
            env.step(90, "Создание ключа OpenFlux")
            val docUrl = DeployKinds.extraString(h, "docUrl")
            val label = h.name.ifBlank { "FrameCraft" }.replace("\"", "")
            val body = JSONObject().put("label", label).put("doc_url", docUrl).put("transport", "yandex").toString()
            val cmd = "curl -fsS --max-time 20 -X POST -H ${DeployKinds.quote("Authorization: Bearer " + adminToken)} " +
                "-H 'Content-Type: application/json' -d ${DeployKinds.quote(body)} http://127.0.0.1:8080/v1/admin/keys"
            val keyRes = env.exec(h, ssh, cmd, 40_000, root = false, quiet = true)
            val text = keyRes.second.trim()
            val keyJson = runCatching { JSONObject(text.lines().last { it.trim().startsWith("{") }) }.getOrNull()
            if (keyRes.first != 0 || keyJson == null) {
                env.log("Ключ OpenFlux не создан: ${keyRes.second.takeLast(300)}")
                updated = DeployKinds.withExtra(updated, "panelUrl" to panelUrl)
                return DeployOutcome(updated, false, "OpenFlux установлен, но ключ не создан. Создайте ключ в панели", config = panelUrl, log = env.state.value.logs)
            }
            val deep = keyJson.optString("deep_link")
            val token = keyJson.optString("token")
            link = if (deep.startsWith("openflux://")) deep else DeployProtocol.openFluxKeyLink(label, token, docUrl, panelUrl)
            updated = updated.copy(profileLink = link, adminToken = adminToken)
            env.log("Ключ OpenFlux создан")
        } else {
            updated = updated.copy(profileLink = panelUrl)
        }
        return DeployOutcome(updated, true, "OpenFlux установлен", config = link.ifBlank { panelUrl }, log = env.state.value.logs)
    }

    suspend fun createKey(env: DeployEnv, h: ManagedHost, label: String, docUrl: String): Result<String> = runCatching {
        val ssh = DeploySsh.connect(h)
        try {
            val body = JSONObject().put("label", label).put("doc_url", docUrl).put("transport", "yandex").toString()
            val cmd = "curl -fsS --max-time 20 -X POST -H ${DeployKinds.quote("Authorization: Bearer " + h.adminToken)} " +
                "-H 'Content-Type: application/json' -d ${DeployKinds.quote(body)} http://127.0.0.1:8080/v1/admin/keys"
            val res = env.exec(h, ssh, cmd, 40_000, root = false, quiet = true)
            if (res.first != 0) throw IllegalStateException(res.second.takeLast(300))
            val json = JSONObject(res.second.trim().lines().last { it.trim().startsWith("{") })
            val deep = json.optString("deep_link")
            val token = json.optString("token")
            if (deep.startsWith("openflux://")) deep else DeployProtocol.openFluxKeyLink(label, token, docUrl, DeployKinds.extraString(h, "panelUrl"))
        } finally {
            runCatching { ssh.disconnect() }
        }
    }
}
