package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import dev.framecraft.app.data.ManagedHost
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object DeployProtocol {
    fun quote(value: String): String = DeploySsh.quote(value)

    fun progress(kind: String, line: String): Pair<Int, String>? {
        val prefix = when (kind) {
            DeployKinds.QWDTT, DeployKinds.WDTT_PLUS -> "WDTT_PROGRESS"
            DeployKinds.CSQTT -> "CSQTT_PROGRESS"
            DeployKinds.MRTT -> "MRTT_PROGRESS"
            else -> return null
        }
        val parts = line.trim().split('|', limit = 3)
        if (parts.size != 3 || parts[0] != prefix) return null
        val value = parts[1].toDoubleOrNull() ?: return null
        if (!value.isFinite() || value !in 0.0..1.0) return null
        return (value * 100).toInt().coerceIn(0, 99) to parts[2]
    }

    fun safeQwdttServer(bytes: ByteArray): Boolean {
        val text = String(bytes, Charsets.ISO_8859_1)
        return !text.contains("/etc/wireguard") && (!text.contains("wg0") || text.contains("wdtt0"))
    }

    fun qwdttForeignProbe(): String =
        "unit=/etc/systemd/system/wdtt.service\n" +
            "if [ -e /var/lib/wdtt-server-installer/ownership ] || [ -L /var/lib/wdtt-server-installer/ownership ] ||\n" +
            "   [ -e /etc/wdtt/.android-deploy-preserved ] || [ -L /etc/wdtt/.android-deploy-preserved ] ||\n" +
            "   { [ -f \"\$unit\" ] && grep -Eq '^# (Managed by WDTT Plus|WDTT deploy compatibility:)' \"\$unit\"; }; then\n" +
            "  printf 'QWDTT_FOREIGN=1\\n'\nelse\n  printf 'QWDTT_FOREIGN=0\\n'\nfi"

    fun qwdttForeign(output: String): Boolean? =
        Regex("(?m)^QWDTT_FOREIGN=([01])\\s*$").find(output)?.groupValues?.get(1)?.let { it == "1" }

    fun qwdttGuardedInstall(installer: String): String =
        "set -u\nunit=/etc/systemd/system/wdtt.service; bin=/usr/local/bin/wdtt-server; conf=/etc/wdtt\n" +
            "keep=/var/backups/framecraft-qwdtt; log=\$keep.log\nhad=0\n" +
            "if [ -f \"\$unit\" ] && [ ! -L \"\$unit\" ] && [ -f \"\$bin\" ] && [ ! -L \"\$bin\" ]; then\n" +
            "  rm -rf \"\$keep\" && mkdir -p \"\$keep\" && chmod 700 \"\$keep\" &&\n" +
            "    cp -p \"\$unit\" \"\$keep/wdtt.service\" && cp -p \"\$bin\" \"\$keep/wdtt-server\" &&\n" +
            "    { [ ! -d \"\$conf\" ] || cp -a \"\$conf\" \"\$keep/wdtt\"; } || { echo 'WDTT_BACKUP_FAILED=1'; exit 70; }\n" +
            "  had=1\nfi\n" +
            "$installer 2>&1 | tee \"\$log\"\nrc=\${PIPESTATUS[0]}\n" +
            "if [ \"\$rc\" = 0 ] && grep -q WDTT_DEPLOY_OK \"\$log\"; then rm -rf \"\$keep\" \"\$log\"; exit 0; fi\nrm -f \"\$log\"\n" +
            "if [ \"\$had\" = 1 ]; then\n" +
            "  systemctl stop wdtt >/dev/null 2>&1 || true\n" +
            "  rm -rf \"\$conf\" && { [ ! -d \"\$keep/wdtt\" ] || cp -a \"\$keep/wdtt\" \"\$conf\"; } &&\n" +
            "    mkdir -p \"\$(dirname \"\$bin\")\" && cp -p \"\$keep/wdtt-server\" \"\$bin\" && cp -p \"\$keep/wdtt.service\" \"\$unit\" &&\n" +
            "    systemctl daemon-reload && systemctl enable --now wdtt >/dev/null 2>&1 &&\n" +
            "    { rm -rf \"\$keep\"; echo 'WDTT_RESTORED=1'; } || echo 'WDTT_RESTORED=0'\nfi\nexit 1"

    fun qwdttFailure(exit: Int, output: String): String = when {
        output.contains("WDTT_BACKUP_FAILED=1") -> UiText.get(R.string.ui_ne_udalos_sohranit_kopiyu_rabotayuschego_servera)
        output.contains("WDTT_RESTORED=1") -> UiText.get(R.string.ui_ustanovka_ne_udalas_kod_prezhniy_server_vosstano, exit)
        output.contains("WDTT_RESTORED=0") -> UiText.get(R.string.ui_ustanovka_ne_udalas_kod_prezhniy_server_ne_zapus, exit)
        else -> UiText.get(R.string.ui_ustanovschik_zavershilsya_s_kodom, exit)
    }

    fun csqttFailure(exit: Int, output: String): String {
        val detail = output.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("CSQTT_DEPLOY_ERROR|") }
            ?.split('|', limit = 3)?.getOrNull(2)?.take(360).orEmpty()
        val message = when {
            output.lineSequence().any { it.trim() == "CSQTT_DEPLOY_ROLLBACK_FAILED" } || exit == 31 ->
                UiText.get(R.string.ui_ustanovka_ne_zavershena_avtomaticheskiy_otkat_ne)
            output.lineSequence().any { it.trim() == "CSQTT_DEPLOY_ROLLED_BACK" } || exit == 30 ->
                UiText.get(R.string.ui_ustanovka_ne_zavershena_prezhnyaya_ustanovka_vos)
            exit == 20 -> UiText.get(R.string.ui_novyy_server_ne_proshel_predzapuskovuyu_proverku)
            exit == 2 -> UiText.get(R.string.ui_ustanovschik_otklonil_parametry_razvertyvaniya)
            else -> UiText.get(R.string.ui_ustanovschik_csqtt_zavershilsya_s_kodom, exit)
        }
        return if (detail.isEmpty()) message else "$message: $detail"
    }

    fun mrttFailure(output: String): String {
        val lines = output.lineSequence().map { it.trim() }.toList()
        val reason = lines.lastOrNull { it.startsWith("MRTT_DEPLOY_ERROR|") }?.substringAfter('|')?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: lines.mapNotNull { it.substringAfter("[✗]", "").trim().takeIf(String::isNotEmpty) }.lastOrNull()?.take(360)
            ?: UiText.get(R.string.ui_ustanovschik_ne_podtverdil_zapusk_mrtt)
        return if (lines.any { it == "MRTT_DEPLOY_CLEANUP_FAILED" }) UiText.get(R.string.ui_chastichnuyu_ustanovku_ne_udalos_ubrat, reason) else reason
    }

    fun successful(kind: String, exit: Int, output: String): Boolean = exit == 0 && when (kind) {
        DeployKinds.QWDTT -> output.contains("WDTT_DEPLOY_OK") && Regex("WDTT_ADMIN_PIN\\|(sha256/[A-Za-z0-9+/=]+)").containsMatchIn(output)
        DeployKinds.CSQTT -> output.lineSequence().any { it.trim() == "CSQTT_DEPLOY_OK" }
        DeployKinds.MRTT -> output.lineSequence().any { it.trim() == "MRTT_DEPLOY_OK" }
        DeployKinds.WDTT_PLUS -> Regex("(?m)^WDTT_INSTALL_RESULT=success\\s*$").containsMatchIn(output)
        else -> false
    }

    fun unsafeLegacyWdttPlusServer(bytes: ByteArray): Boolean {
        val text = String(bytes, Charsets.ISO_8859_1)
        val current = "/etc/wdtt" in text && "wdtt0" in text
        val legacy = "/etc/wireguard" in text || "wg0" in text
        return legacy && !current
    }

    fun preparePasswordsDb(existing: JSONObject?, mainPassword: String, dns: String, ports: String): JSONObject {
        val db = existing?.let { JSONObject(it.toString()) } ?: JSONObject()
            .put("main_password", mainPassword)
            .put("admin_id", "")
            .put("bot_token", "")
            .put("passwords", JSONObject())
            .put("devices", JSONObject())
        if (mainPassword.isNotBlank()) db.put("main_password", mainPassword)
        if (dns.isNotBlank()) db.put("dns", dns)
        db.put("default_ports", ports)
        if (!db.has("max_passwords") || db.optInt("max_passwords", 0) <= 0) db.put("max_passwords", 50)
        return db
    }

    fun encryptQuery(seed: String, plain: String): ByteArray {
        val key = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return nonce + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    }

    fun mrttLink(h: ManagedHost, password: String = h.password, name: String = h.name.ifBlank { "MRTT ${h.host}" }): String {
        val q = "connect?v=2&host=${DeployKinds.encode(h.host)}&peer=${h.dtlsPort}&password=${DeployKinds.encode(password)}&name=${DeployKinds.encode(name)}"
        val blob = encryptQuery("mrtt-chiper-key", q)
        return "mrtt://" + Base64.getUrlEncoder().withoutPadding().encodeToString(blob)
    }

    private const val FRAME_START = "__WDTT_ADMIN_STDIN_V1__"
    private const val FRAME_END = "__WDTT_ADMIN_STDIN_END_V1__"

    fun framedStdinCommand(command: String): String {
        val start = quote(FRAME_START)
        val end = quote(FRAME_END)
        val invalid = "echo 'error: invalid WDTT admin stdin frame' >&2; exit 97"
        return "IFS= read -r wdtt_frame_first || { $invalid; }; " +
            "IFS= read -r wdtt_frame_second || { $invalid; }; " +
            "if [ \"\$wdtt_frame_first\" = $start ] && [ \"\$wdtt_frame_second\" = $end ]; then :; " +
            "elif [ \"\$wdtt_frame_second\" = $start ]; then " +
            "IFS= read -r wdtt_frame_third || { $invalid; }; " +
            "[ \"\$wdtt_frame_third\" = $end ] || { $invalid; }; " +
            "else $invalid; fi; exec bash -c ${quote(command)}"
    }

    fun rootStdinCommand(command: String, sudoPassword: String): String {
        val forward = quote(framedStdinCommand(command))
        return "if [ \"\$(id -u)\" = 0 ]; then exec bash -c $forward; " +
            "elif command -v sudo >/dev/null 2>&1; then exec sudo -S -p '' bash -c $forward; " +
            "else echo 'error: root privileges required and sudo not found'; exit 1; fi"
    }

    fun stdinPayload(sudoPassword: String, payload: String): ByteArray =
        (sudoPassword + "\n" + FRAME_START + "\n" + FRAME_END + "\n" + payload).toByteArray(Charsets.UTF_8)

    fun openFluxKeyLink(name: String, token: String, docUrl: String, controlUrl: String): String {
        val base = controlUrl.trim().trimEnd('/').let { if (it.endsWith("/admin")) it.removeSuffix("/admin") else it }
        val obj = JSONObject()
            .put("type", "openfluxkey")
            .put("name", name.ifBlank { "OpenFlux Key" })
            .put("transport", "yandex")
            .put("doc_url", docUrl)
            .put("key_token", token)
            .put("control_url", base)
        val data = Base64.getUrlEncoder().withoutPadding().encodeToString(obj.toString().toByteArray(Charsets.UTF_8))
        return "openflux://import?data=$data"
    }
}
