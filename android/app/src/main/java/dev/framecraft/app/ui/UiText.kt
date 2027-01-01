package dev.framecraft.app.ui

import android.content.Context
import android.content.res.Resources

object UiText {
    private var resources: Resources? = null

    fun init(context: Context) {
        resources = context.resources
    }

    fun get(id: Int, vararg args: Any?): String {
        val res = resources ?: return JvmTextResources.get(id, args)
        if (args.isEmpty()) return res.getString(id)
        val safe = Array<Any>(args.size) { index -> args[index] ?: "null" }
        return res.getString(id, *safe)
    }
}
