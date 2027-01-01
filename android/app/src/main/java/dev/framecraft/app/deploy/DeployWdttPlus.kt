package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.util.Base64
import com.jcraft.jsch.Session
import dev.framecraft.app.data.ManagedHost
import org.json.JSONObject

object DeployWdttPlus {
    private const val URL = "https://github.com/Ivan4537/WDTT-Plus/releases/download/v22/TARVIS-v22-arm64-v8a-release.apk"
    private const val SHA = "fdfbb40dbe697895e24ef226f3267ccd3b5a1bf4b63bc03709ce46b235a3cd36"

    suspend fun run(env: DeployEnv, host: ManagedHost, uninstall: Boolean, removeData: Boolean): DeployOutcome =
        env.withSession(host) { h, ssh ->
            if (uninstall) uninstall(env, h, ssh, removeData) else install(env, h, ssh)
        }

    private suspend fun readExistingDb(env: DeployEnv, h: ManagedHost, ssh: Session): JSONObject? {
        val out = env.exec(
            h, ssh,
            "if [ -f /etc/wdtt/passwords.json ] && [ ! -L /etc/wdtt/passwords.json ]; then base64 -w0 /etc/wdtt/passwords.json; fi",
            30_000, root = true, quiet = true,
        ).second.trim()
        if (out.isBlank()) return null
        return runCatching {
            val raw = Base64.decode(out.lines().last().trim(), Base64.DEFAULT)
            JSONObject(String(raw, Charsets.UTF_8))
        }.getOrNull()
    }

    private suspend fun install(env: DeployEnv, h: ManagedHost, ssh: Session): DeployOutcome {
        val machine = env.exec(h, ssh, "uname -m", 30_000, root = false, quiet = true).second.trim()
        if (machine != "x86_64" && machine != "amd64") throw IllegalStateException(UiText.get(R.string.ui_ofitsialnyy_server_wdtt_plus_sobran_tolko_dlya_x))
        env.step(5, UiText.get(R.string.ui_zagruzka_ustanovschika_wdtt_plus))
        val apk = env.download(URL, SHA)
        val script = DeployArtifacts.unzipEntry(apk, "assets/deploy.sh")
        val binary = DeployArtifacts.unzipEntry(apk, "assets/server")
        if (DeployProtocol.unsafeLegacyWdttPlusServer(binary)) {
            throw IllegalStateException(UiText.get(R.string.ui_server_asset_vyglyadit_ustarevshim_naydeno_wg0_i))
        }
        val existing = readExistingDb(env, h, ssh)
        val mode = if (existing != null) "preserve" else "fresh"
        val dns = DeployKinds.extraString(h, "dns").ifBlank { extraDns(h) }
        val ports = listOf(h.dtlsPort, DeployKinds.port(h, "wgPort"), DeployKinds.port(h, "localPort")).joinToString(",")
        val db = DeployProtocol.preparePasswordsDb(existing, h.password, dns, ports)
        val dir = env.exec(h, ssh, "mktemp -d /tmp/wdtt-plus-deploy.XXXXXX", 30_000, root = false, quiet = true).second.trim()
        if (!Regex("/tmp/wdtt-plus-deploy\\.[A-Za-z0-9]+").matches(dir)) throw IllegalStateException(UiText.get(R.string.ui_ne_udalos_sozdat_vremennyy_katalog))
        try {
            env.step(30, UiText.get(R.string.ui_peredacha_faylov_wdtt_plus))
            DeploySsh.upload(ssh, "$dir/deploy.sh", script)
            DeploySsh.upload(ssh, "$dir/server", binary, 448)
            DeploySsh.upload(ssh, "$dir/passwords.json", db.toString().toByteArray())
            env.step(40, if (mode == "preserve") UiText.get(R.string.ui_obnovlenie_s_sohraneniem_dannyh) else UiText.get(R.string.ui_ustanovka_i_zapusk_servisa))
            val cmd = "env WDTT_DTLS_PORT=${h.dtlsPort} WDTT_WG_PORT=${DeployKinds.port(h, "wgPort")} WDTT_SSH_PORT=${h.sshPort} " +
                "WDTT_INSTALL_MODE=$mode WDTT_PRESERVE_DATA=${if (mode == "preserve") 1 else 0} " +
                "WDTT_STAGED_SERVER=${DeployKinds.quote("$dir/server")} WDTT_STAGED_DB=${DeployKinds.quote("$dir/passwords.json")} " +
                "bash ${DeployKinds.quote("$dir/deploy.sh")}"
            val result = env.exec(h, ssh, cmd, 30 * 60_000L)
            if (result.first != 0 || Regex("^error:", RegexOption.MULTILINE).containsMatchIn(result.second)) {
                throw IllegalStateException(UiText.get(R.string.ui_servernaya_operatsiya_ne_zavershena) + result.second.lines().takeLast(30).joinToString("\n"))
            }
            if (!DeployProtocol.successful(DeployKinds.WDTT_PLUS, result.first, result.second)) {
                throw IllegalStateException(UiText.get(R.string.ui_ne_udalos_podtverdit_ustanovku_wdtt_plus))
            }
            env.step(90, UiText.get(R.string.ui_proverka_ustanovki))
            val verify = env.exec(
                h, ssh,
                "sleep 2; printf 'BINARY=%s\\n' \"\$([ -x /usr/local/bin/wdtt-server ] && echo 1 || echo 0)\"; " +
                    "printf 'CONFIG=%s\\n' \"\$([ -d /etc/wdtt ] && echo 1 || echo 0)\"; " +
                    "printf 'SERVICE=%s\\n' \"\$(systemctl is-active wdtt 2>/dev/null || true)\"; " +
                    "printf 'ADMIN_SOCKET=%s\\n' \"\$([ -S /run/wdtt/admin.sock ] && echo 1 || echo 0)\"",
                30_000, root = true, quiet = true,
            ).second
            val missing = buildList {
                if (!Regex("^BINARY=1$", RegexOption.MULTILINE).containsMatchIn(verify)) add(UiText.get(R.string.ui_binarnik))
                if (!Regex("^CONFIG=1$", RegexOption.MULTILINE).containsMatchIn(verify)) add(UiText.get(R.string.ui_konfig_etc_wdtt))
                if (!Regex("^SERVICE=active$", RegexOption.MULTILINE).containsMatchIn(verify)) add(UiText.get(R.string.ui_sluzhba_wdtt))
                if (!Regex("^ADMIN_SOCKET=1$", RegexOption.MULTILINE).containsMatchIn(verify)) add(UiText.get(R.string.ui_admin_soket))
            }
            if (missing.isNotEmpty()) throw IllegalStateException(UiText.get(R.string.ui_skript_zavershilsya_no_proverka_ne_proshla, missing.joinToString(", ")))
            val link = DeployKinds.wdttLink(h, h.name.ifBlank { "WDTT Plus" }, h.password)
            val updated = h.copy(installed = true, profileLink = link, version = "22")
            return DeployOutcome(updated, true, if (mode == "preserve") UiText.get(R.string.ui_wdtt_plus_obnovlen) else UiText.get(R.string.ui_wdtt_plus_ustanovlen), config = link, log = env.state.value.logs)
        } finally {
            runCatching { env.exec(h, ssh, "rm -rf ${DeployKinds.quote(dir)}", 30_000, root = false, quiet = true) }
        }
    }

    private fun extraDns(h: ManagedHost): String {
        val one = DeployKinds.extraString(h, "dns1")
        val two = DeployKinds.extraString(h, "dns2")
        return listOf(one, two).filter { it.isNotBlank() }.joinToString(",").ifEmpty { "1.1.1.1" }
    }

    private suspend fun uninstall(env: DeployEnv, h: ManagedHost, ssh: Session, removeData: Boolean): DeployOutcome {
        env.step(20, UiText.get(R.string.ui_ostanovka_sluzhby_wdtt_plus))
        env.exec(h, ssh, "systemctl unmask wdtt 2>/dev/null || true; systemctl stop wdtt 2>/dev/null || true; systemctl disable wdtt 2>/dev/null || true; rm -f /etc/systemd/system/wdtt.service; systemctl daemon-reload 2>/dev/null || true", 60_000)
        env.step(45, UiText.get(R.string.ui_udalenie_binarnika))
        env.exec(h, ssh, "pkill -x wdtt-server 2>/dev/null || true; rm -f /usr/local/bin/wdtt-server; ip link del wdtt0 2>/dev/null || true", 60_000)
        env.step(70, if (removeData) UiText.get(R.string.ui_udalenie_dannyh) else UiText.get(R.string.ui_sohranenie_dannyh))
        val dataCmd = if (removeData) {
            "if [ -L /etc/wdtt ]; then echo 'error: /etc/wdtt является символической ссылкой'; exit 1; fi; rm -rf /etc/wdtt"
        } else {
            "if [ -d /etc/wdtt ] && [ ! -L /etc/wdtt ]; then chmod 700 /etc/wdtt; for f in /etc/wdtt/passwords.json /etc/wdtt/wg-keys.dat; do [ -f \"\$f\" ] && chmod 600 \"\$f\"; done; fi"
        }
        env.exec(h, ssh, "$dataCmd; rm -f /etc/sysctl.d/99-wdtt.conf /tmp/deploy.sh /tmp/wdtt-server", 60_000)
        env.step(90, UiText.get(R.string.ui_proverka_udaleniya))
        val check = env.exec(h, ssh, "printf 'BIN=%s\\n' \"\$([ ! -e /usr/local/bin/wdtt-server ] && echo 0 || echo 1)\"; printf 'UNIT=%s\\n' \"\$([ ! -e /etc/systemd/system/wdtt.service ] && echo 0 || echo 1)\"", 30_000, root = true, quiet = true).second
        if (!check.contains("BIN=0") || !check.contains("UNIT=0")) throw IllegalStateException(UiText.get(R.string.ui_udalenie_wdtt_plus_zavershilos_ne_polnostyu))
        return DeployOutcome(h.copy(installed = false, profileLink = ""), true, UiText.get(R.string.ui_wdtt_plus_udalen), log = env.state.value.logs)
    }
}
