package dev.framecraft.app.ui.components

import android.annotation.TargetApi
import android.content.Context
import android.os.Build
import android.view.View
import android.view.ViewParent
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

@Composable
fun rememberWindowBlurAvailable(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && crossWindowBlurEnabled(context)
    }
}

@Composable
fun glassPanelColor(base: Color, alpha: Float = 0.88f): Color =
    if (rememberWindowBlurAvailable()) base.copy(alpha = alpha) else base

@Composable
fun BlurBehindWindow(radius: Dp = 28.dp) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val view = LocalView.current
    val density = LocalDensity.current
    val radiusPx = with(density) { radius.roundToPx() }
    DisposableEffect(view, radiusPx) {
        val window = findDialogWindow(view)
        val context = view.context
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && crossWindowBlurEnabled(context)) {
            val restore = applyBlurBehind(window, radiusPx)
            onDispose { restore() }
        } else {
            onDispose {}
        }
    }
}

@TargetApi(Build.VERSION_CODES.S)
private fun crossWindowBlurEnabled(context: Context): Boolean =
    (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.isCrossWindowBlurEnabled() == true

@TargetApi(Build.VERSION_CODES.S)
private fun applyBlurBehind(window: Window, radiusPx: Int): () -> Unit {
    val original = window.attributes
    val previousFlags = original.flags
    val previousRadius = original.blurBehindRadius
    val params = window.attributes
    params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
    params.blurBehindRadius = radiusPx
    window.attributes = params
    return {
        val restore = window.attributes
        restore.flags = previousFlags
        restore.blurBehindRadius = previousRadius
        window.attributes = restore
    }
}

private fun findDialogWindow(view: View): Window? {
    var parent: ViewParent? = view.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) return parent.window
        parent = parent.parent
    }
    return null
}
