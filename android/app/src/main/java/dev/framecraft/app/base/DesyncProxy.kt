package dev.framecraft.app.base

object DesyncProxy {
    val available: Boolean = try {
        System.loadLibrary("desync")
        true
    } catch (_: Throwable) {
        false
    }

    external fun jniStartProxy(args: Array<String>): Int
    external fun jniStopProxy(): Int
    external fun jniIsProxyStarted(): Boolean
    external fun jniGetStats(): String?
}
