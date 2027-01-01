package dev.framecraft.app.deploy
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.net.Uri
import android.util.Base64
import com.jcraft.jsch.Session
import dev.framecraft.app.data.ManagedHost
import java.nio.charset.StandardCharsets

object DeployOlcrtc {
    private const val SCRIPT_PATH = "/tmp/framecraft-olcrtc-install.sh"

    private fun assetText(env: DeployEnv, name: String): String =
        env.ctx.assets.open(name).use { it.readBytes() }.toString(StandardCharsets.UTF_8).replace("\r\n", "\n")

    private fun assetBase64(env: DeployEnv, name: String): String {
        val bytes = assetText(env, name).toByteArray(StandardCharsets.UTF_8)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    suspend fun run(env: DeployEnv, host: ManagedHost, uninstall: Boolean): DeployOutcome =
        env.withSession(host) { h, ssh -> execute(env, h, ssh, uninstall) }

    private suspend fun execute(env: DeployEnv, h: ManagedHost, ssh: Session, uninstall: Boolean): DeployOutcome {
        env.step(10, UiText.get(R.string.ui_podgotovka_ustanovschika_olcrtc))
        val script = assetText(env, "olcrtc_install.sh").toByteArray(StandardCharsets.UTF_8)
        DeploySsh.upload(ssh, SCRIPT_PATH, script, 448)
        val action = if (uninstall) "remove" else "install"
        val provider = if (DeployKinds.extraString(h, "olService", "jitsi") == "vkteams") "vkteams" else "jitsi"
        val room = DeployKinds.extraString(h, "olRoom").trim()
        val args = StringBuilder()
            .append("bash ").append(SCRIPT_PATH)
            .append(' ').append(DeployKinds.quote(action))
            .append(' ').append(DeployKinds.quote(h.id))
        if (!uninstall) {
            args.append(' ').append(DeployKinds.quote(room))
            args.append(' ').append(DeployKinds.quote(provider))
            if (provider == "vkteams") {
                args.append(' ').append(DeployKinds.quote(assetBase64(env, "olcrtc/vkteams.go.txt")))
                args.append(' ').append(DeployKinds.quote(assetBase64(env, "olcrtc/vkteams_engine.go.txt")))
            }
        }
        env.step(20, if (uninstall) UiText.get(R.string.ui_udalenie_olcrtc) else UiText.get(R.string.ui_sborka_i_zapusk_olcrtc_na_vps))
        val result = env.exec(h, ssh, args.toString(), 25 * 60_000L, quiet = true)
        if (result.first != 0) {
            val tail = result.second.lines().filter { it.isNotBlank() }.takeLast(6).joinToString("\n")
            throw IllegalStateException(UiText.get(R.string.ui_ustanovka_ili_udalenie_olcrtc_zavershilos_s_kodo, result.first, if (tail.isBlank()) "" else ":\n$tail"))
        }
        if (uninstall) {
            return DeployOutcome(
                host = h.copy(installed = false, profileLink = ""),
                ok = true,
                message = UiText.get(R.string.ui_olcrtc_udalen),
                log = env.state.value.logs,
            )
        }
        val output = result.second
        val key = Regex("(?m)^OLCRTC_KEY=([a-f0-9]{64})\\r?$").find(output)?.groupValues?.get(1)
            ?: throw IllegalStateException(UiText.get(R.string.ui_ustanovschik_olcrtc_ne_vernul_klyuch_podklyuchen))
        val joined = Regex("(?m)^OLCRTC_ROOM=(https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?/[a-zA-Z0-9._/-]+)\\r?$")
            .find(output)?.groupValues?.get(1) ?: room
        if (joined.isBlank()) throw IllegalStateException(UiText.get(R.string.ui_ustanovschik_olcrtc_ne_vernul_ssylku_na_zvonok))
        val transport = if (provider == "vkteams") "vp8channel" else "datachannel"
        val name = h.name.ifBlank { "olcRTC" }
        val link = "olcrtc://$provider?$transport@$joined#$key" + "$" + Uri.encode(name)
        env.log(UiText.get(R.string.ui_olcrtc_ustanovlen_9bbec6, provider, joined))
        return DeployOutcome(
            host = h.copy(installed = true, profileLink = link),
            ok = true,
            message = UiText.get(R.string.ui_olcrtc_ustanovlen),
            config = link,
            log = env.state.value.logs,
        )
    }
}
