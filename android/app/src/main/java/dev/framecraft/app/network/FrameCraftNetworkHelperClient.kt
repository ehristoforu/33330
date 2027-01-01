package dev.framecraft.app.network

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

internal val networkHelperHttp by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}
