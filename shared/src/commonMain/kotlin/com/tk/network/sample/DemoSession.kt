package com.tk.network.sample

import com.tk.network.ApiClient
import com.tk.network.ApiResult
import com.tk.network.CallOptions
import com.tk.network.RetryPolicy
import com.tk.network.TokenRefresher
import com.tk.network.TokenSnapshot
import com.tk.network.TokenStore
import com.tk.network.networkConfig
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/**
 * A small stand-in for the auth module, only to try the token refresh.
 * It keeps everything in memory, so every app start creates a new guest account on the QA server.
 */
internal class DemoSession(baseUrl: String, qaKey: String, onSessionExpired: () -> Unit) {
    private val store = MemoryTokenStore()
    private val device = DeviceInfo()

    var refreshCalls = 0
        private set

    private val api = ApiClient(
        networkConfig {
            this.baseUrl = baseUrl
            defaultHeaders = mapOf("X-QA-Key" to qaKey)
            enableLogging = true
            tokenStore = store
            tokenRefresher = TokenRefresher { current, bareClient ->
                refreshCalls++
                bareClient.post<TokenResponse, RefreshRequest>(
                    "/auth/v1/refresh",
                    RefreshRequest(current.refreshToken, device.id, device.client),
                ).map { it.toSnapshot(current.generation) }
            }
            this.onSessionExpired = onSessionExpired
        },
    )
    private val authApi = api.group("auth") {
        basePath = "/auth/v1"
        auth = false
    }

    suspend fun loginAsGuest(): ApiResult<Unit> {
        val challenge = authApi.post<ChallengeResponse, ChallengeRequest>(
            "/challenge",
            ChallengeRequest(GUEST, DEVICE_SECRET),
        )
        val challengeId = when (challenge) {
            is ApiResult.Failure -> return challenge
            is ApiResult.Success -> challenge.data.challengeId
        }
        val login = authApi.post<TokenResponse, LoginRequest>(
            "/login",
            LoginRequest(GUEST, DEVICE_SECRET, challengeId, Credential(device.secret), device.id, device.client),
            CallOptions(retry = RetryPolicy.NONE),
        )
        return login.map { store.startSession(it) }
    }

    /** A harmless call that is sent with the access token. */
    suspend fun call(): ApiResult<Unit> = api.get("/auth/v1/providers", mapOf("platform" to "android"))

    suspend fun refreshNow(): ApiResult<Unit> = api.refreshToken()

    /** Deletes the guest account of this demo. Unlike [call], the server checks the access token here. */
    suspend fun deleteAccount(): ApiResult<Unit> {
        val result = api.delete<Unit>("/auth/v1/account", CallOptions(retry = RetryPolicy.NONE))
        return result.map { store.clear() }
    }

    /** The server will reject the next call that needs a login. */
    suspend fun breakAccessToken() = store.edit { it.copy(accessToken = "broken") }

    /** The next call must refresh first. */
    suspend fun expireAccessToken() = store.edit { it.copy(expiresAtEpochMs = 0) }

    /** The server will reject the next refresh. */
    suspend fun breakRefreshToken() = store.edit { it.copy(refreshToken = "broken", expiresAtEpochMs = 0) }
}

private class MemoryTokenStore : TokenStore {
    private val mutex = Mutex()
    private var tokens: TokenSnapshot? = null
    private var lastGeneration = 0L // only goes up, so a number is never used twice

    override suspend fun snapshot(): TokenSnapshot? = mutex.withLock { tokens }

    override suspend fun replace(expectedGeneration: Long, tokens: TokenSnapshot?): Boolean = mutex.withLock {
        val isCurrent = this.tokens?.generation == expectedGeneration
        if (isCurrent) this.tokens = tokens
        isCurrent
    }

    suspend fun startSession(response: TokenResponse) = mutex.withLock {
        tokens = response.toSnapshot(++lastGeneration)
    }

    suspend fun clear() = mutex.withLock { tokens = null }

    suspend fun edit(change: (TokenSnapshot) -> TokenSnapshot) = mutex.withLock {
        tokens = tokens?.let(change)
    }
}

@OptIn(ExperimentalUuidApi::class)
private class DeviceInfo {
    val id = Uuid.random().toString()
    val secret = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        .encode(Uuid.random().toByteArray() + Uuid.random().toByteArray())
    val client = ClientInfo(platform = "android", appVersion = "1.0.0")
}

private const val GUEST = "guest"
private const val DEVICE_SECRET = "device_secret"

@Serializable
private class ChallengeRequest(val provider: String, val credentialType: String)

@Serializable
private class ChallengeResponse(val challengeId: String)

@Serializable
private class LoginRequest(
    val provider: String,
    val credentialType: String,
    val challengeId: String,
    val credential: Credential,
    val deviceId: String,
    val client: ClientInfo,
)

@Serializable
private class Credential(val secret: String)

@Serializable
private class ClientInfo(val platform: String, val appVersion: String)

@Serializable
private class RefreshRequest(val refreshToken: String, val deviceId: String, val client: ClientInfo)

@Serializable
private class TokenResponse(val accessToken: String, val refreshToken: String, val expiresIn: Long)

private fun TokenResponse.toSnapshot(generation: Long) = TokenSnapshot(
    accessToken = accessToken,
    refreshToken = refreshToken,
    expiresAtEpochMs = Clock.System.now().toEpochMilliseconds() + expiresIn * 1_000,
    generation = generation,
)

private inline fun <T, R> ApiResult<T>.map(change: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Success -> ApiResult.Success(change(data), status)
    is ApiResult.Failure -> this
}
