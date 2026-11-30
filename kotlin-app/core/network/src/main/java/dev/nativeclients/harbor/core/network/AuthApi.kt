package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.AuthSession
import dev.nativeclients.harbor.core.model.UserProfile
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

interface AuthDataSource {
    suspend fun login(email: String, password: String): AuthSession
    suspend fun register(email: String, password: String, name: String): AuthSession
    suspend fun refresh(refreshToken: String): AuthSession
    suspend fun logout(accessToken: String)
    suspend fun me(accessToken: String): UserProfile
}

class AuthApi(origin: HttpUrl, private val client: () -> OkHttpClient) : AuthDataSource {
    private val url = origin.newBuilder().addPathSegments("api/v1/auth").build()

    override suspend fun login(email: String, password: String): AuthSession =
        post("login", JSONObject().put("email", email).put("password", password)).toSession()

    override suspend fun register(email: String, password: String, name: String): AuthSession =
        post("register", JSONObject().put("email", email).put("password", password).put("name", name)).toSession()

    override suspend fun refresh(refreshToken: String): AuthSession =
        post("refresh", JSONObject().put("refreshToken", refreshToken)).toSession()

    override suspend fun logout(accessToken: String) {
        post("logout", JSONObject(), accessToken)
    }

    override suspend fun me(accessToken: String): UserProfile =
        client().readData(request("me").bearer(accessToken).build()).toUser()

    private suspend fun post(path: String, payload: JSONObject, accessToken: String? = null): JSONObject =
        client().readData(request(path).apply {
            if (accessToken != null) bearer(accessToken)
        }.post(payload.asBody()).build())

    private fun request(path: String) = Request.Builder().url(url.newBuilder().addPathSegment(path).build())
}

internal fun Request.Builder.bearer(accessToken: String) = header("Authorization", "Bearer $accessToken")

internal fun JSONObject.asBody() = toString().toRequestBody("application/json".toMediaType())

private fun JSONObject.toSession() = AuthSession(
    getString("userId"), getString("accessToken"), getString("refreshToken"),
    getLong("expiresAt"), getLong("refreshExpiresAt"), getJSONObject("user").toUser(),
)

private fun JSONObject.toUser() = UserProfile(getString("id"), getString("email"), getString("name"))
