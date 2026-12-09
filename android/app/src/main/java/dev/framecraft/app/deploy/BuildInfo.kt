package dev.framecraft.app.deploy

import android.content.Context

object BuildInfo {
    fun serverVersion(ctx: Context): String = runCatching {
        ctx.assets.open("server-version.txt").bufferedReader(Charsets.UTF_8).readText().trim()
    }.getOrDefault("")
}
