package dev.framecraft.app
import dev.framecraft.app.ui.UiText

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.util.Log
import dev.framecraft.app.tunnel.CoreController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashGuard {
    private const val TAG = "CrashGuard"
    private const val PREFS = "crash_guard"
    private const val PENDING = "pending_crash"

    data class Notice(val message: String)

    private val _notice = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = _notice

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val summary = "${error.javaClass.simpleName}: ${error.message.orEmpty().take(160)}"
            runCatching { appendLog(app, thread.name, error) }
            runCatching { CoreController.log("[CRASH] ${thread.name}: $summary") }
            if (Looper.getMainLooper().thread === thread) {
                runCatching {
                    app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(PENDING, summary).apply()
                }
                runCatching { relaunch(app) }
                android.os.Process.killProcess(android.os.Process.myPid())
                Runtime.getRuntime().exit(0)
            } else {
                Log.e(TAG, "background crash swallowed: $summary", error)
                _notice.value = Notice(UiText.get(R.string.ui_sboy_ustranen, summary))
                if (isFatal(error)) {
                    runCatching { previous?.uncaughtException(thread, error) }
                }
            }
        }
    }

    private fun isFatal(error: Throwable): Boolean =
        error is OutOfMemoryError || error is ThreadDeath || error is VirtualMachineError

    private fun relaunch(app: Application) {
        val intent = Intent(app, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val pending = PendingIntent.getActivity(
            app,
            7711,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val am = app.getSystemService(AlarmManager::class.java)
        am?.set(AlarmManager.RTC, System.currentTimeMillis() + 400L, pending)
    }

    fun report(message: String) {
        if (message.isBlank()) return
        _notice.value = Notice(message)
    }

    fun dismiss() {
        _notice.value = null
    }

    fun takePending(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val value = prefs.getString(PENDING, null)
        if (value != null) prefs.edit().remove(PENDING).apply()
        return value
    }

    private fun appendLog(app: Application, thread: String, error: Throwable) {
        val file = File(app.filesDir, "crash.log")
        if (file.length() > 256_000) {
            file.writeText(file.readText().takeLast(128_000))
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        file.appendText("$stamp $thread\n${Log.getStackTraceString(error)}\n\n")
    }
}
