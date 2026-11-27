package com.jarvis.app.data.auth

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** POST /v1/auth/login body. */
@Serializable
data class SignInRequest(
    val username: String,
    val password: String,
    @SerialName("device_name") val deviceName: String,
)

@Serializable
data class UserInfo(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val displayName: String,
)

@Serializable
data class SignInResponse(
    @SerialName("device_id") val deviceId: String,
    @SerialName("device_token") val deviceToken: String,
    val user: UserInfo,
)
