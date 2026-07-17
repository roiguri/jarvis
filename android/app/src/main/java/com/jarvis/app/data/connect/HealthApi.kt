package com.jarvis.app.data.connect

import com.jarvis.app.data.network.JsonHttp
import okhttp3.Request

/** The connect-time health check, behind an interface for fakes in tests. */
interface HealthApi {
    suspend fun check(baseUrl: String): ConnectResult
}

class HealthApiImpl(private val http: JsonHttp) : HealthApi {
    override suspend fun check(baseUrl: String): ConnectResult {
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/health")
            .get()
            .build()
        return http.send(request, HealthResponse.serializer()).toConnectResult()
    }
}
