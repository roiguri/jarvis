package com.jarvis.app.data.auth

import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The auth endpoints, behind an interface so ViewModels/tests use a fake. */
interface AuthApi {
    suspend fun signIn(baseUrl: String, request: SignInRequest): SignInResult

    /** Best-effort revoke; returns true on a 2xx, false otherwise. */
    suspend fun signOut(baseUrl: String, token: String): Boolean
}

private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

class AuthApiImpl(private val http: JsonHttp) : AuthApi {

    override suspend fun signIn(baseUrl: String, request: SignInRequest): SignInResult {
        val body = protocolJson
            .encodeToString(SignInRequest.serializer(), request)
            .toRequestBody(JSON_MEDIA)
        val httpRequest = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/auth/login")
            .post(body)
            .build()
        return http.send(httpRequest, SignInResponse.serializer()).toSignInResult()
    }

    override suspend fun signOut(baseUrl: String, token: String): Boolean {
        val httpRequest = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/auth/logout")
            .header("Authorization", "Bearer $token")
            .post(ByteArray(0).toRequestBody(null))
            .build()
        return http.execute(httpRequest) is NetworkOutcome.Success
    }
}
