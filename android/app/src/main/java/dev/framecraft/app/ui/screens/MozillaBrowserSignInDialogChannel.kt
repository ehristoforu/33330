package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import dev.framecraft.app.connect.MozillaService
import dev.framecraft.app.connect.MozillaSignIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.Executor
import kotlin.concurrent.thread

internal const val FIREFOX_ANDROID_UA =
    "Mozilla/5.0 (Android 14; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0"

internal const val FXA_HOOK_JS = """
(function () {
  if (window.__framecraftHooked) return;
  window.__framecraftHooked = true;
  var send = function (o) { try { FramecraftFxa.postMessage(JSON.stringify(o)); } catch (e) {} };
  var onChannel = function (e) {
    var d = e.detail;
    if (typeof d === 'string') { try { d = JSON.parse(d); } catch (e) { return; } }
    if (d && d.message) send({ kind: 'webchannel', detail: d });
  };
  window.addEventListener('WebChannelMessageToChrome', onChannel);
  document.addEventListener('WebChannelMessageToChrome', onChannel);
  window.__framecraftReply = function (id, messageId, command, data) {
    var detail = { id: id, message: { messageId: messageId, command: command, data: data } };
    window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
    document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
  };
})();
"""

internal class FxaWebChannel {
    @Volatile var onSession: ((String, String) -> Unit)? = null
    @Volatile private var webView: WebView? = null
    private val main = Handler(Looper.getMainLooper())
    private var lastToken = ""

    fun attach(view: WebView?) {
        webView = view
    }

    @JavascriptInterface
    fun postMessage(raw: String) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (root.optString("kind") != "webchannel") return
        val detail = root.optJSONObject("detail") ?: return
        val message = detail.optJSONObject("message") ?: return
        val id = detail.optString("id", "")
        val command = message.optString("command", "")
        val rawMessageId = message.opt("messageId")
        val messageId = if (rawMessageId == null || rawMessageId == JSONObject.NULL) null else rawMessageId
        when (command) {
            "fxaccounts:fxa_status" -> {
                val data = JSONObject()
                    .put("capabilities", JSONObject())
                    .put("signedInUser", JSONObject.NULL)
                reply(id, messageId, command, data.toString())
            }
            "fxaccounts:can_link_account" -> {
                reply(id, messageId, command, JSONObject().put("ok", true).toString())
            }
            "fxaccounts:login", "fxaccounts:oauth_login" -> {
                val data = message.optJSONObject("data") ?: return
                val token = data.optString("sessionToken", "")
                    .ifBlank { data.optString("token", "") }
                    .lowercase()
                if (!Regex("^[0-9a-f]{64}$").matches(token)) return
                if (token == lastToken) return
                lastToken = token
                onSession?.invoke(data.optString("email", ""), token)
            }
        }
    }

    private fun reply(id: String, messageId: Any?, command: String, data: String) {
        val idLiteral = JSONObject.quote(id)
        val messageLiteral = when (messageId) {
            null -> "null"
            is String -> JSONObject.quote(messageId)
            else -> messageId.toString()
        }
        val js = "window.__framecraftReply($idLiteral,$messageLiteral,${JSONObject.quote(command)},$data);"
        main.post { webView?.evaluateJavascript(js, null) }
    }
}
