package dev.framecraft.app

import android.app.Application
import android.util.Log
import dev.framecraft.app.tor.HevTunnel
import dev.framecraft.app.tunnel.CoreController
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FrameCraftApp : Application() {
    override fun onCreate() {
        super.onCreate()
        HevTunnel.ensure(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val file = File(filesDir, "crash.log")
                if (file.length() > 256_000) {
                    file.writeText(file.readText().takeLast(128_000))
                }
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                file.appendText("$stamp ${thread.name}\n${Log.getStackTraceString(error)}\n\n")
            }
            runCatching {
                CoreController.log("[CRASH] ${thread.name}: ${error.javaClass.simpleName}: ${error.message}")
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
