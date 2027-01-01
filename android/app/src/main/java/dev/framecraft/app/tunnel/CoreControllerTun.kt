package dev.framecraft.app.tunnel
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

internal fun CoreController.serveTunFdImpl(
    sockPath: String,
    fd: android.os.ParcelFileDescriptor,
    isCancelled: () -> Boolean,
): Boolean {
    val name = sockPath.removePrefix("@")
    repeat(200) {
        if (isCancelled()) {
            log(UiText.get(R.string.ui_err_tun_fd_modul_ostanovilsya))
            return false
        }
        var client: android.net.LocalSocket? = null
        try {
            client = android.net.LocalSocket()
            client.connect(
                android.net.LocalSocketAddress(
                    name,
                    android.net.LocalSocketAddress.Namespace.ABSTRACT,
                ),
            )
            client.setFileDescriptorsForSend(arrayOf(fd.fileDescriptor))
            client.outputStream.write(1)
            client.outputStream.flush()
            log(UiText.get(R.string.ui_ok_tun_fd_otdan_yadru))
            return true
        } catch (_: Exception) {
            if (isCancelled()) {
                log(UiText.get(R.string.ui_err_tun_fd_modul_ostanovilsya))
                return false
            }
            try {
                Thread.sleep(50)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                log(UiText.get(R.string.ui_err_tun_fd_prervan))
                return false
            }
        } finally {
            runCatching { client?.close() }
        }
    }
    log(UiText.get(R.string.ui_err_tun_fd_ne_dostavlen_yadru_za_10_s))
    return false
}
