package com.kizakiworks.kizami.core.network

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * 全 app 共用一個 OkHttp。刻意不裝 logging interceptor——
 * 這些請求的 header 帶著使用者憑證,任何 log 都是外洩風險。
 */
object GaugeHttp {

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
