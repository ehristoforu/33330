package dev.unitt.app.base

/** JNI-обёртка независимого SOCKS5-движка обхода DPI. */
object DesyncProxy {
    val available: Boolean = try {
        System.loadLibrary("desync")
        true
    } catch (_: Throwable) {
        false
    }

    external fun jniStartProxy(args: Array<String>): Int
    external fun jniStopProxy(): Int
    external fun jniGetStats(): String?
}
