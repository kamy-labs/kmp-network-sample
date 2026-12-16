# Plan: KMP Network Module & KMP Auth Module

Status: Architecture review applied; ready for implementation
Host project: `NetworkSample`, a Compose Multiplatform app (Kotlin 2.5.0, AGP 9.3.1, targets: Android, iosArm64, iosSimulatorArm64)

---

## 1. Goals

| Module | Responsibility |
|---|---|
| **Network** (`kmp-network`) | Make API calls and parse JSON into typed results (generics). Attach the auth token. When the token expires, refresh it, hold every other request until a valid token arrives, then send the held requests with the new token. |
| **Auth** (`kmp-auth` repo → `auth` module) | Manage the auth and refresh tokens and the auth flows (providers, challenge, one generic `login()` for guest and social (password / OTP reserved for later), link, logout, delete account). The consumer can **read** the access token and **ask for** a refresh, but can never **set** a token. |
| **Auth Social** (`kmp-auth` repo → `auth-social` module, optional) | Centralized social sign-in: Google, Facebook, Apple. Providers are enabled with **one build-time switch** (`authSocial { }`); disabled providers' SDKs are never included. Social can be switched off entirely. |

**The host provides all configuration** (see 6.6): `BASE_URL`, `X-QA-Key`, headers, retry, and which social providers are enabled with their IDs. The modules contain no app-specific values.

---

## 2. Architecture & Dependency Direction

Auth owns the tokens, but Network does the refresh. To have both, **Auth depends on Network**. Network defines two interfaces, `TokenStore` (where tokens live) and `TokenRefresher` (how to get new ones), and Auth implements both `internal`ly. Network decides **when** to refresh and holds the requests; Auth knows **how** to call this backend's `/refresh`.

```mermaid
flowchart TD
    App["App<br/>androidApp / iosApp / sharedLogic / sharedUI"]

    subgraph AuthRepo["kmp-auth repo"]
        subgraph Auth["auth module"]
            AM["AuthManager (public facade)"]
            TSI["TokenStoreImpl (internal)"]
            TRI["TokenRefresherImpl (internal)"]
            SF["SocialAuthProviderFactory (lazy)"]
            SS["SecureStorage (internal)"]
            SAP["SocialAuthProvider (interface)"]
        end
        subgraph Social["auth-social module (optional)"]
            GP["Google / Facebook / Apple providers"]
        end
    end

    Plugin["authSocial { } Gradle plugin<br/>(build time)"]
    SDKs["Native SDKs<br/>(only enabled ones)"]

    subgraph Network["Network module (kmp-network)"]
        AC["ApiClient"]
        CH["Sender chain (internal)<br/>PendingCalls → Retry → Auth → Http"]
        TRC["TokenRefreshCoordinator"]
        TS["TokenStore (interface)"]
        TRF["TokenRefresher (interface)"]
    end

    Server[("Auth / API server")]

    App -->|uses| AM
    App -->|"uses (authorized)"| AC
    AM -->|uses| AC
    TSI -.->|implements| TS
    TSI --> SS
    AC --> CH
    CH --> TRC
    TRC -->|"read / replace tokens"| TS
    CH -->|HTTPS| Server
    TRC -->|"refresh()"| TRF
    TRI -.->|implements| TRF
    TRI -->|"POST /auth/v1/refresh"| Server
    App -->|"uses (optional)"| Social
    GP -.->|implements| SAP
    SF --> GP
    GP --> SDKs
    Plugin -.->|"adds SDKs, generates<br/>EnabledSocialProviders"| Social
```

- **Network** doesn't know about login, providers or accounts. It knows how to attach a bearer token, hold requests while a refresh runs, ask the `TokenRefresher` for new tokens, and retry. It contains no endpoint path or payload of this backend, so it can be reused with another one.
- **Auth** handles the auth flows and secure storage. The writable token store is never exposed to the consumer. It defines the `SocialAuthProvider` interface but contains **no social SDKs**.
- **Auth Social** implements `SocialAuthProvider` for each provider. An app without social login doesn't add it at all.

**Modules**

| # | Module | Repo (git submodule) | Depends on |
|---|---|---|---|
| 1 | `network` | `kmp-network` | – |
| 2 | `auth` | `kmp-auth` | `network` |
| 3 | `auth-social` (optional) + one internal module per provider (`auth-social-google`, `-facebook`, `-apple`) | `kmp-auth` | `auth` |
| + | `auth-social-plugin` (Gradle plugin, build time only) | `kmp-auth` | – |

---

## 3. Repository Layout (Git Submodules)

**Decision: 2 git submodules.** `auth` and `auth-social` live in the same `kmp-auth` repo, so they're versioned and released together and can't get out of step.

```
NetworkSample/  (host)
  modules/
    kmp-network/            ← git submodule 1
      network/              Gradle module
    kmp-auth/               ← git submodule 2
      auth/                 Gradle module: tokens, storage, login() (guest; password / OTP later), link, logout
      auth-social/          Gradle module: provider factory + shared helpers (optional)
        google/             internal Gradle module: Google provider (expect/actual)
        facebook/           internal Gradle module: Facebook provider (expect/actual)
        apple/              internal Gradle module: Apple provider (expect/actual)
      auth-social-plugin/   Gradle plugin: the authSocial { } switch (adds only the enabled provider modules)
```

```mermaid
flowchart LR
    Host["NetworkSample<br/>(host repo)"] --> Modules["modules/"]
    Modules --> Net["kmp-network<br/>git submodule<br/>standalone Gradle build"]
    Modules --> AuthRepo["kmp-auth<br/>git submodule<br/>standalone Gradle build"]
    AuthRepo --> AuthM["auth"]
    AuthRepo --> SocialM["auth-social (optional)"]
    AuthRepo --> PluginM["auth-social-plugin"]
    AuthM -.->|"depends on<br/>com.tk.network:network"| Net
    SocialM -.->|depends on| AuthM
```

- Each submodule is a standalone Gradle build that compiles and tests by itself.
- The host adds `com.tk.auth:auth` always, and `com.tk.auth:auth-social` + the `com.tk.auth.social` plugin only if it uses social login.
- Host `settings.gradle.kts`:
  ```kotlin
  includeBuild("modules/kmp-network")
  includeBuild("modules/kmp-auth")
  ```
  Dependency substitution makes `implementation("com.tk.network:network")` / `("com.tk.auth:auth")` / `("com.tk.auth:auth-social")` resolve to local source. The plugin is resolved with `pluginManagement { includeBuild("modules/kmp-auth/auth-social-plugin") }`.
- Auth depends on Network by Maven coordinates. When Auth is built standalone, it uses the `kmp-network` folder next to it (`includeBuild("../kmp-network")`). Inside the host, `includeBuild` substitutes the local copy.
- The host folder is not a git repo yet. Step 0 is `git init` and creating the two remote repos.

### 3.1 Naming

All libraries use the **`com.tk`** prefix (short for Tumbleknot).

| Item | Network | Auth | Auth Social |
|---|---|---|---|
| Maven coordinates | `com.tk.network:network` | `com.tk.auth:auth` | `com.tk.auth:auth-social` |
| Kotlin package (root) | `com.tk.network` | `com.tk.auth` | `com.tk.auth.social` |
| Android namespace | `com.tk.network` | `com.tk.auth` | `com.tk.auth.social` |
| Internal code | `com.tk.network.internal` | `com.tk.auth.internal` | `com.tk.auth.social.internal` |
| iOS framework | No separate frameworks. All three are compiled into the host's **single** shared framework (`SharedLogic`), so the Kotlin runtime is included once. | ← same | ← same |
| Gradle plugin ID | – | – | `com.tk.auth.social` |

- Per-provider packages in auth-social: `com.tk.auth.social.google`, `.facebook`, `.apple`, one internal Gradle module each (`com.tk.auth:auth-social-google`, `-facebook`, `-apple`). The host never lists these; the plugin adds the enabled ones (6.5.1).
- Code in `.internal` packages is also marked `internal` in Kotlin; the package name isn't the only barrier.
- **Host sample app** is renamed from the template's `com.ad.networksample` to **`com.tk.networksample`** (phase 0): Gradle `namespace` / `applicationId` in `androidApp`, `sharedLogic`, `sharedUI`; source folders `com/ad/networksample` → `com/tk/networksample`; iOS bundle identifier.

---

## 4. API Reference (from AUTH_LIB_DATA.txt + Postman collection)

All requests send `X-QA-Key` (**QA only, never in production**) and `accept: */*`.

**Headers seen in the Postman collection** (the only header reference we have):

| Header | Where | Set by |
|---|---|---|
| `accept: */*` | every request | Network |
| `Content-Type: application/json` | every request with a body | Network |
| `X-QA-Key` | every request (QA only) | Host (`defaultHeaders`) |
| `Authorization` | `DELETE /account` (and `/link` in the API notes) | Network auth gate, as `Bearer <accessToken>` |

- The collection has **no** device ID, platform or app-version headers: those values travel in the request **body** (`deviceId`, `client { platform, appVersion }`) on `/login`, `/refresh` and `/link`.
- They are also to be sent as headers on every API (backend question 7), but the collection gives no names for them. So the **host chooses the names**: platform and app version through `defaultHeaders`, and the device ID through `AuthConfig.deviceIdHeaderName` (default `X-Device-Id`; the value stays module-owned).
- The collection's `/logout` request has no `Authorization` header, while the answer to backend question 3 says it needs Bearer. The plan sends Bearer; to be re-confirmed.

| Endpoint | Method | Auth | Request | Response |
|---|---|---|---|---|
| `/auth/v1/providers?platform={android\|ios}` | GET | – | – | `{ providers: [{ provider, credentialType }] }` |
| `/auth/v1/challenge` | POST | – | `{ provider, credentialType }` | `{ challengeId, expiresIn, params?: { nonce? } }`. **No nonce for guest** |
| `/auth/v1/login` | POST | – | `{ provider, credentialType, challengeId, credential: { secret } \| { idToken }, deviceId, client: { platform, appVersion } }` | `TokenResponse` (with `account`, `merged`) |
| `/auth/v1/refresh` | POST | – | `{ refreshToken, deviceId, client }` | `TokenResponse` **without** `account`/`merged`. **Refresh token is rotated** |
| `/auth/v1/link` | POST | Bearer | `{ provider, credentialType, challengeId, credential: { idToken }, deviceId, client, refreshToken }` | `TokenResponse`. `merged: true` may come with a **different accountId** |
| `/auth/v1/logout` | POST | Bearer | `{ refreshToken }` | Success = 2xx status (body ignored); failure = error envelope |
| `/auth/v1/account` | DELETE | Bearer | – | Success = 2xx status (body ignored); failure = error envelope |

**TokenResponse**
```json
{
  "accessToken": "...", "tokenType": "Bearer", "expiresIn": 900,
  "refreshToken": "...", "refreshExpiresIn": 2592000,
  "account": { "accountId": "...", "isNew": false, "linkedProviders": ["guest"] },
  "merged": false
}
```

**Error envelope**
```json
{ "error": { "code": "AUTH_VALIDATION_FAILED", "message": "Request is invalid" } }
```

Providers: `apple` / `google` → `id_token`; `guest` → `device_secret`.
Facebook is confirmed by the backend (`id_token`, 6.5.6). Password and OTP login are a future plan (backend question 8).

---

## 5. Network Module (`kmp-network`)

### 5.1 Stack
- Ktor Client: OkHttp engine (Android), Darwin engine (iOS)
- kotlinx.serialization JSON (`ignoreUnknownKeys = true`, `explicitNulls = false`)
- kotlinx.coroutines
- Ktor Logging, debug builds only, with `Authorization` and `X-QA-Key` redacted

### 5.2 Public API (draft)
```kotlin
class NetworkConfig(                      // built via DSL builder
    val baseUrl: String,
    val defaultHeaders: Map<String, String> = emptyMap(),   // fixed host headers: X-QA-Key, platform, app version (5.5)
    val headerProviders: List<ScopedHeaderProvider> = emptyList(), // dynamic host headers: language, timezone (5.5, 5.6)
    val tokenStore: TokenStore? = null,                     // null → no authenticated calls (5.3)
    val tokenRefresher: TokenRefresher? = null,             // how to get new tokens; implemented by Auth (5.3)
    val enableLogging: Boolean = false,
    val retryPolicy: RetryPolicy = RetryPolicy(maxRetries = 2),  // global default (5.4)
    val retryRules: List<ScopedRetryPolicy> = emptyList(),       // scoped retry defaults (5.6)
    val authErrorRules: AuthErrorRules = AuthErrorRules(),       // host says which responses mean "token expired" / "session over" (5.3)
    val onSessionExpired: () -> Unit = {},                  // called once when the refresh is rejected; Auth turns it into SessionEvent.Expired (5.3)
)

// Host-provided: the modules hard-code no status or error code
class AuthErrorRules(
    val tokenExpired: Set<ErrorMatch> = setOf(ErrorMatch(status = 401)),   // on an authenticated call → refresh and retry once
    val sessionInvalid: Set<ErrorMatch> = setOf(ErrorMatch(status = 401)), // on the TokenRefresher's failure → session over
)

data class ErrorMatch(val status: Int, val code: String? = null)  // code = error.code from the envelope; null matches any code

fun interface HeaderProvider {                // called before EVERY request
    suspend fun headers(): Map<String, String>
}

sealed interface Scope {                      // which API groups a rule applies to (5.6)
    data object All : Scope
    data class AllExcept(val groups: Set<String>) : Scope
    data class Only(val groups: Set<String>) : Scope
}

data class ScopedHeaderProvider(val scope: Scope = Scope.All, val provider: HeaderProvider)
data class ScopedRetryPolicy(val scope: Scope, val policy: RetryPolicy)

data class RetryPolicy(
    val maxRetries: Int,                              // 0 = no retry, 1 = one retry, ...
    val initialDelayMs: Long = 500,
    val maxDelayMs: Long = 5_000,
    val backoffFactor: Double = 2.0,
    val retryOn: Set<RetryReason> = RetryReason.DEFAULT,  // NETWORK, TIMEOUT, SERVER_5XX, TOO_MANY_REQUESTS
) {
    companion object { val NONE = RetryPolicy(maxRetries = 0) }
}

sealed interface ApiResult<out T> {
    data class Success<T>(val data: T, val status: Int) : ApiResult<T>
    data class Failure(val error: ApiError) : ApiResult<Nothing>
}

sealed interface ApiError {
    val attempts: Int                          // number of tries made; filled in by the retry layer
    data class Http(val status: Int, val code: String?, val message: String?, override val attempts: Int = 1) : ApiError
    data class Network(val cause: Throwable, override val attempts: Int = 1) : ApiError
    data class Serialization(val cause: Throwable, override val attempts: Int = 1) : ApiError
    data object SessionExpired : ApiError { override val attempts: Int = 1 }  // this call's session is over; show the login screen on onSessionExpired, not on this error
    data object SessionChanging : ApiError { override val attempts: Int = 1 } // stopped because a logout, account deletion or link is running (5.8)
}

class ApiClient {                              // the "default" group
    // Per-call settings: null / empty → fall back to group, then global
    suspend inline fun <reified T> get(path: String, query: Map<String, Any?> = emptyMap(), options: CallOptions = CallOptions()): ApiResult<T>
    suspend inline fun <reified T, reified B> post(path: String, body: B, options: CallOptions = CallOptions()): ApiResult<T>
    suspend inline fun <reified T, reified B> put(path: String, body: B, options: CallOptions = CallOptions()): ApiResult<T>
    suspend inline fun <reified T> delete(path: String, options: CallOptions = CallOptions()): ApiResult<T>
    // T = Unit: any 2xx is Success(Unit) and the body is not parsed (used by /logout, DELETE /account)

    fun group(name: String, block: ApiGroupConfig.() -> Unit = {}): ApiClient  // scoped view, see 5.6

    // Asks for new tokens now, even if the current one is still valid. Joins a refresh that is already running.
    // Returns no token. Signed out or no token store → Failure(SessionExpired)
    // During a logout or link → Failure(SessionChanging), except on the client passed to the block (5.8)
    suspend fun refreshToken(): ApiResult<Unit>

    // For logout, account deletion and link: refuses new authenticated calls, waits for the important ones,
    // then runs block. Only calls made with the client passed to block are let through meanwhile (5.8)
    suspend fun <T> afterPendingCalls(timeoutMs: Long = 10_000, block: suspend (ApiClient) -> T): T
}

data class CallOptions(
    val auth: Boolean? = null,                     // null → group default (true unless the group says otherwise)
    val headers: Map<String, String> = emptyMap(), // one-off extra headers
    val skipHeaders: Set<String> = emptySet(),     // drop specific global/group headers for this call
    val retry: RetryPolicy? = null,                // null → group, then global
    val finishBeforeLogout: Boolean? = null,       // true → logout waits for this call (5.8); null → group default
)

class ApiGroupConfig {
    var basePath: String = ""
    var auth: Boolean = true
    var sendAuthToken: Boolean = true              // false by default if the group points to another host
    var headers: Map<String, String> = emptyMap()  // fixed, for this group only
    val headerProviders: MutableList<HeaderProvider> = mutableListOf() // dynamic, for this group only
    var retry: RetryPolicy? = null
    var finishBeforeLogout: Boolean = false        // true → logout waits for the calls of this group (5.8)
}

interface TokenStore {                         // implemented internally by Auth
    suspend fun snapshot(): TokenSnapshot?     // accessToken, refreshToken, expiresAtEpochMs, generation
    // Saves the tokens (null = clear) only if the stored generation is still the expected one.
    // Check and write are ONE atomic step; returns false if nothing was changed (5.3 step 8)
    // (also when the store is empty). A generation is never used twice, even after a clear
    suspend fun replace(expectedGeneration: Long, tokens: TokenSnapshot?): Boolean
}

fun interface TokenRefresher {                 // implemented internally by Auth: the only place that knows /auth/v1/refresh
    // bareClient: same headers and error parsing, but NO auth gate and NO retries, so the refresh call can't recurse
    suspend fun refresh(current: TokenSnapshot, bareClient: ApiClient): ApiResult<TokenSnapshot>
}
```

### 5.3 Token Refresh Coordinator (core requirement)

**Who decides a token has expired:** the Network module (`TokenRefreshCoordinator`), in two ways:
- **Before sending (client side):** Auth saves `expiresAtEpochMs = receivedAt + expiresIn × 1000` with every token. It uses the device's own clock at the moment the response arrives, not the JWT `exp` claim, so a wrong device clock doesn't matter.
- **After sending (server side):** a response on an authenticated call that matches the host's `authErrorRules.tokenExpired` (default: any 401). The server always has the final say (revoked session, deleted account, clock drift).

**Which status / error codes count is provided by the host** (`AuthErrorRules` in 5.2, also settable through `AuthConfig`). The modules contain no backend-specific codes:
- `tokenExpired`: matched on authenticated calls → refresh and retry once. Example: `ErrorMatch(401, "AUTH_TOKEN_EXPIRED")`.
- `sessionInvalid`: matched on the `/refresh` response → session over (step 5). Example: `ErrorMatch(401, "AUTH_REFRESH_INVALID")`.
- Anything that matches neither is an ordinary error and goes to the retry policy (5.4) or back to the caller. A `/refresh` failure that isn't in `sessionInvalid` keeps the tokens (step 6).
- The example codes above are placeholders; the host fills in the backend's real values.

Auth only stores the expiry; the app only reads `accessToken` and observes `sessionEvents`. Neither checks expiry.

**Who attaches the token:** the Network module, in the auth gate (`AuthSender`, 5.7). The app never adds `Authorization` itself: any call through `apiClient` with `auth = true` gets it automatically.

1. **Proactive gate:** before each authenticated request, `validToken()`. If the access token expires within a 60 s margin (`expiresIn` = 900 s), refresh first.
2. **Single flight:** `Mutex` + one shared `Deferred`. The first caller starts the refresh. All other requests (new or retried) suspend on the same `Deferred`, so **nothing reaches the server with a stale token**.
3. **Reactive path (response matches `tokenExpired`):** compare the token the request used with the current token.
   - Token already changed → retry right away.
   - Otherwise join or start a refresh, then retry **once**. A second 401 is returned as a failure (no loop).
   - **Signed out** (there is a token store, but it is empty): the call is sent without a token, and a 401 is returned as it is, with no refresh. The server decides whether the API needs a login.
4. **Refresh call:** the coordinator calls `TokenRefresher.refresh(current, bareClient)`. Auth's implementation sends `POST /auth/v1/refresh` (with `refreshToken`, `deviceId`, `client`) through the bare client, which has no auth gate and no retries, so it can't recurse. The **rotated refresh token** is saved together with the access token before the gate opens.
5. **Refresh rejected** (the refresher's failure matches `sessionInvalid`; this is also what happens after a login on another device, see below): clear the store, fail all waiting requests with `ApiError.SessionExpired`, and emit `SessionEvent.Expired`.
6. **Network error during refresh:** keep the tokens, fail the waiting requests with `ApiError.Network`, and let the next request try again. **Known limit:** the backend invalidates the old refresh token immediately, with no grace window. If the server completed the refresh but the response was lost, the next attempt is rejected and the session ends (step 5); the user logs in again. The client can't prevent this; `/refresh` is never auto-retried (5.4) so we don't make it more likely. A network failure alone **never** logs the user out.
7. **Cancellation:** the refresh runs in the coordinator's own `SupervisorJob` scope, so cancelling one caller doesn't cancel the shared refresh.
   - **One active session per account (confirmed by the backend):** when the user logs in on another device, the server revokes this device's access and refresh tokens **with immediate effect** and issues new ones to the other device. Here, the very next authenticated call is rejected, the refresh is rejected too, and the session ends through this same step. Nothing extra is needed in the client.
   - The server returns the **normal invalid / expired token error** for this; there is no separate code for "signed in on another device" (suggested to the backend as good to have, 11.1 G1). So the client can't tell the two apart, and the host shows one message for both (e.g. "Your session has ended. Please sign in again.").
8. **Session generation (no stale saves):** every login, link, logout and account deletion bumps a `generation` number stored with the tokens. A refresh remembers the generation it started with and saves its result **only if the generation is unchanged**. `TokenStore.replace` does the check and the write as one atomic step; with a separate check and `save()`, a logout in between would be undone. So a refresh that finishes just after `logout()` is discarded and can't sign the user back in, and clearing the tokens never has to wait for a running refresh.
   - **A generation is never used twice.** The counter is stored separately from the tokens and only goes up; clearing the tokens doesn't reset it, and neither does an app restart. Otherwise a logout followed by a login could get the old number again, and a late refresh would overwrite the new session.
   - **A call stays in its session.** A call belongs to the generation it found when it first reached the gate. If the generation changes while the call waits for a refresh or between two tries, the call fails with `ApiError.SessionExpired` and is not sent again; otherwise one user's request could go out with another user's token. `onSessionExpired` is not called, because the new session is fine. This also applies to `link()`, which can change the account; the app repeats such a call if it still needs it. Calls that must not be lost this way are marked `finishBeforeLogout` (5.8).
9. **App start:** the saved tokens are read from storage once. Requests made before that read finishes simply wait at the gate. Then the normal rules apply: valid token → use it; expired → refresh with the saved refresh token; refresh rejected → session over (step 5); no network → session kept (step 6).
10. **One coordinator per backend:** two coordinators would both refresh, and the second would be rejected because the old refresh token dies immediately. `AuthModule.create` therefore returns the same `AuthManager` for the same `baseUrl` (6.1).

```mermaid
sequenceDiagram
    participant A as Request A
    participant B as Request B
    participant C as TokenRefreshCoordinator
    participant S as TokenStore
    participant API as Server

    A->>C: validToken()
    C->>S: snapshot()
    S-->>C: token expires soon
    C->>C: lock mutex, start shared refresh (Deferred)
    B->>C: validToken()
    Note over B,C: B suspends on the same Deferred,<br/>nothing is sent with the stale token
    C->>API: TokenRefresher.refresh() → POST /auth/v1/refresh (sent by Auth)
    alt refresh OK
        API-->>C: new accessToken + rotated refreshToken
        C->>S: replace(generation, tokens)
        C-->>A: new token
        C-->>B: new token
        A->>API: original request (new token)
        B->>API: original request (new token)
    else refresh rejected
        API-->>C: 401 / invalid refresh token
        C->>S: replace(generation, null)
        C-->>A: ApiError.SessionExpired
        C-->>B: ApiError.SessionExpired
        Note over C: emit SessionEvent.Expired
    end
```

Built as **one link in our own sender chain** (`AuthSender`, 5.7), not as a Ktor plugin and not with Ktor's built-in `Auth { bearer {} }`. The reasons are in 13.3.

### 5.4 Retry Policy (configurable, per-API override)

**Count meaning:** `maxRetries` is the number of retries **after** the first attempt.

| `maxRetries` | Total attempts |
|---|---|
| 0 | 1 (no retry) |
| 1 | 2 (one retry) |
| N | N + 1 |

**Resolution order (first one set wins):**
1. Per-call `options.retry`
2. Group `retry` (5.6)
3. First matching scoped rule in `NetworkConfig.retryRules` (5.6)
4. `NetworkConfig.retryPolicy` (global default)

```kotlin
// Global default: 2 retries for every API; payments never retries
val config = networkConfig {
    baseUrl = BASE_URL
    retryPolicy = RetryPolicy(maxRetries = 2)
    retryRules += ScopedRetryPolicy(Scope.Only(setOf("payments")), RetryPolicy.NONE)
}

// Override for one API
apiClient.get<Profile>("/profile")                                                          // global (2)
apiClient.post<Order, OrderBody>("/orders", body, CallOptions(retry = RetryPolicy.NONE))     // 0 → no retry
apiClient.get<Feed>("/feed", options = CallOptions(retry = RetryPolicy(maxRetries = 5)))    // 5 retries
```

**What is retried (default `retryOn`)**
- Network / IO errors and timeouts (of the call itself, not of a token refresh, see below)
- HTTP 5xx
- HTTP 429, waiting for `Retry-After` if the server sends it

**Never retried:** other 4xx (400, 403, 404, 409, 422, …) and serialization errors. Retrying won't change the result.

**Backoff:** exponential with jitter: `min(maxDelayMs, initialDelayMs × backoffFactor^attempt) ± 20 %`. Defaults: 500 ms → 1 s → 2 s …, capped at 5 s.

**How it works with token refresh**
- The **401 → refresh → retry once** in 5.3 is separate. It does **not** use up the retry count, and it still happens with `maxRetries = 0`.
- Each retry goes through the token gate again, so a retry never goes out with a stale token.
- If the session expires during retries, the call stops at once with `ApiError.SessionExpired`.
- If the refresh itself fails, for any reason, the call stops with that error and is not retried (`canRetry = false`, 5.7).
- The refresh call is **never retried** (0 retries, fixed). The backend invalidates the old refresh token immediately, so a repeated refresh with an already rotated token would end the session.

**Defaults the Auth module sets for its own endpoints**

| Endpoint | Retries | Reason |
|---|---|---|
| `GET /providers` | global | Safe to repeat |
| `POST /challenge` | global | Creates a new challenge; harmless |
| `POST /login`, `POST /link` | 0 | The challenge may be single use; a duplicate could fail or double-merge |
| `POST /refresh` | 0 | Refresh token rotation (see above) |
| `POST /logout` | 1 | Local clear happens anyway |
| `DELETE /account` | 0 | Destructive; the user retries explicitly |

**Cancellation:** cancelling the caller cancels any pending backoff delay and remaining retries.

**Failure result:** after the last attempt, the error from that attempt is returned. `ApiError` carries `attempts: Int`, so logs show how many tries were made.

### 5.5 Request Headers

**The host provides app-specific headers. Network attaches every header.** The host sets headers up once, at initialization; it doesn't add headers per request.

| Kind | Examples | Host passes | When it's read | Provided by |
|---|---|---|---|---|
| **Fixed** | `X-QA-Key` (QA builds only), `X-Platform`, `X-App-Version` (both on every API, confirmed; exact names to confirm), `User-Agent` | A `Map` of values (`defaultHeaders`) | Once, at setup | Host |
| **Dynamic** | `Accept-Language`, `X-Timezone`, feature flags | A `HeaderProvider` function (`headerProviders`) | Before **every** request | Host |
| **Group** | `X-Payments-Version`, `X-Wallet-Id` | Group `headers` / `headerProviders` (5.6) | Fixed: once; dynamic: every request | Host |
| **Per-call** | anything one API needs | `CallOptions.headers` | That call only | Caller |
| **Device ID** | `X-Device-Id` on **every** API; the host sets the name with `AuthConfig.deviceIdHeaderName` | — | Every request | Auth (generates and persists the value, registers a header provider) |
| **Auth** | `Authorization: Bearer …` | — | Every authenticated request | Auth via `TokenStore`; attached by the auth gate |

```kotlin
networkConfig {
    baseUrl = BASE_URL
    defaultHeaders = mapOf(                                   // fixed, all APIs
        "X-QA-Key" to qaKey,
        "X-Platform" to "android",
        "X-App-Version" to "1.0.0",
    )
    headerProviders += ScopedHeaderProvider(Scope.All) {      // dynamic, all APIs
        mapOf("Accept-Language" to currentLanguage(), "X-Timezone" to currentTimeZoneId())
    }
}
```

**Why dynamic headers are functions:** if the user switches language from English to Hindi, the next request sends `hi` automatically. A plain value would stay `en` until the app restarted.

**Rules**
- `HeaderProvider` is `suspend`, so it can read DataStore or settings. Several providers can be registered; they're merged in registration order.
- **Dynamic headers apply to ALL calls**, including Auth's own calls and the `/refresh` call. The bare refresh client is built with the same fixed headers and providers (it goes straight to `HttpSender`, so it skips only the retry and token links, 5.7).
- **Precedence (later wins):** fixed → global providers (filtered by scope) → group fixed → group providers → per-call `headers` → `skipHeaders` removed → `Authorization`.
- **`Authorization` is protected:** fixed, dynamic, group and per-call headers can't set or override it. This keeps the "consumer can't modify the token" rule.
- **Token scope:** `Authorization` is added only for requests to the `baseUrl` host, unless a group explicitly sets `sendAuthToken = true`.
- **Body fields are not headers:** `deviceId` and `client { platform, appVersion }` in the `/login`, `/link` and `/refresh` bodies are all filled in by **Auth** (the `/refresh` body in its `TokenRefresher`). Network never builds an auth payload.

### 5.6 API Groups & Scopes (include / exclude)

**API group:** a named, scoped view of the same `ApiClient`. It shares the HTTP client, token gate, refresh coordinator and global headers (no new connections, no separate refresh), and adds its own settings.

```kotlin
val paymentsApi = apiClient.group("payments") {
    basePath = "/payments/v1"
    headers = mapOf("X-Payments-Version" to "3")
    headerProviders += HeaderProvider { mapOf("X-Wallet-Id" to walletId()) }
    retry = RetryPolicy.NONE
}

paymentsApi.post<Order, OrderBody>("/orders", body)                                        // global + group headers, no retry
paymentsApi.get<Balance>("/balance", options = CallOptions(retry = RetryPolicy(maxRetries = 1))) // per-call overrides group
```

**Scopes:** global header providers and retry rules can target groups by **include** or **exclude**:

| Scope | Use when | Example |
|---|---|---|
| `Scope.All` | Every API | Language header |
| `Scope.AllExcept(groups)` | Almost all APIs, exclude a few | Analytics headers on everything except `auth`, `public` |
| `Scope.Only(groups)` | Just a few APIs | Wallet header only for `payments` |

```kotlin
networkConfig {
    headerProviders += ScopedHeaderProvider(Scope.AllExcept(setOf("auth", "public"))) {
        mapOf("X-Session-Id" to analyticsSessionId())
    }
    headerProviders += ScopedHeaderProvider(Scope.Only(setOf("payments"))) {
        mapOf("X-Wallet-Id" to walletId())
    }
    retryRules += ScopedRetryPolicy(Scope.Only(setOf("payments")), RetryPolicy.NONE)
}
```

**Rules**
- **Match by group name, not URL path.** Names are explicit and searchable; paths change and patterns match by accident. An optional `pathPrefix` matcher can be added later if needed.
- **One scope per rule:** `AllExcept` **or** `Only`, never both in one rule, so a group can't be "included and excluded" at once.
- **Calls without a group** belong to the `"default"` group: `AllExcept` covers them, `Only` doesn't (unless it lists `"default"`).
- **Single call opt-out:** `CallOptions.skipHeaders` removes a header for one call even if a scope includes it.
- **Same `Scope` for headers and retry**, so both behave the same way.
- **Different host:** a group with a full URL `basePath` on another host doesn't get `Authorization` unless `sendAuthToken = true`.

**Overall precedence (later wins)**

| Level | Headers | Retry | auth |
|---|---|---|---|
| 1. Global (`NetworkConfig`, filtered by scope) | ✓ | ✓ | – |
| 2. Group | ✓ | ✓ | ✓ |
| 3. Per-call (`CallOptions`) | ✓ (+ skip) | ✓ | ✓ |
| 4. `Authorization` | always last, protected | – | – |

### 5.7 Internal Structure: Sender Chain & SOLID

`ApiClient` must not grow with every feature. It only offers the public functions and converts JSON. Everything else is a link in a chain of small `internal` classes, where each link does one job and passes the request on:

```mermaid
flowchart LR
    AC["ApiClient<br/>public API, JSON"] --> PS["PendingCallsSender<br/>running calls"]
    PS --> RS["RetrySender<br/>policy, backoff"]
    RS --> AS["AuthSender<br/>token, 401 → refresh"]
    AS --> HS["HttpSender<br/>headers, one request"]
    HS --> K["Ktor<br/>OkHttp / Darwin"]
    AS --> TRC["TokenRefreshCoordinator<br/>single-flight refresh"]
    BC["bare ApiClient<br/>(refresh call only)"] --> HS
```

```kotlin
internal fun interface Sender {
    suspend fun send(request: ApiRequest): ApiResponse
}

// What the links tell each other, besides the call and its result:
//   ApiRequest.accessToken: String?   set by AuthSender, written as the Authorization header by HttpSender
//   ApiRequest.generation: Long?      the call's session; set by AuthSender on the first try, kept for retries (5.3 step 8)
//   ApiResponse.canRetry: Boolean     true by default; AuthSender sets false when no valid token could be had
```

| Class | Its only job |
|---|---|
| `ApiClient` | Public functions; request body to JSON, response JSON to `T`. `refreshToken()` only passes the request on to the coordinator |
| `PendingCallsSender` | Knows which calls are running; before a logout it refuses new ones and waits for the important ones (5.8) |
| `RetrySender` | Picks the retry policy (5.4), waits, sends again |
| `AuthSender` | The auth gate: puts a valid token on the request; on `tokenExpired`, gets a new one and sends once more (5.3) |
| `HttpSender` | Makes one HTTP request. Helper functions build the headers (5.5) and parse the error envelope |
| `TokenRefreshCoordinator` | Decides when to refresh; runs one refresh at a time |
| `createSenderChain()` | The only place that puts the chain, the coordinator and the bare client together |

**Rules**
- **The order is fixed:** retry is outside the token link, so every retry passes the auth gate again, and a refresh never uses up a retry.
- **`PendingCallsSender` is first**, so a call counts as running until its last retry is done.
- **No token store set:** `PendingCallsSender` and `AuthSender` are left out of the chain.
- **A failed refresh is final:** `AuthSender` returns the error with `canRetry = false`, and `RetrySender` stops, because another try would repeat the refresh. Without this mark, a network error from the refresh would look like one from the call. `RetrySender` still knows nothing about tokens.
- **Only `HttpSender` writes `Authorization`:** it removes the header from all other sources and then adds `ApiRequest.accessToken`, if there is one.
- **Signed out, or the session changed between two tries:** see 5.3 steps 3 and 8.
- **Links return errors, they don't throw** (except cancellation).

**SOLID, for both modules**

| Principle | Network | Auth |
|---|---|---|
| **Single responsibility** | One job per link (table above) | `AuthManager` only delegates. `LoginFlow`: login and link; `LogoutFlow`: logout and account deletion; `ProvidersCache`: `/providers`; `AuthRepository`: HTTP calls; `TokenStoreImpl`: tokens and generation; `SecureStorage`: encrypted storage |
| **Open/closed** | New behaviour across all calls = a new link; `ApiClient` and the other links' jobs stay the same | A new login method = a new `LoginMethod` subtype, a `LoginStrategy` and its registry entry; `LoginFlow` stays the same, because differences between methods are strategy properties |
| **Liskov substitution** | Every `Sender` keeps the same contract (returns errors, throws only on cancellation), so a link works with any next link, including a fake | Any `LoginStrategy` or `SocialAuthProvider` works in the same flow; the registry makes sure a strategy only gets its own method type |
| **Interface segregation** | `Sender`, `HeaderProvider` and `TokenRefresher` have one function each; `TokenStore` has two | `SocialAuthProvider` has only sign-in and sign-out |
| **Dependency inversion** | Links depend on `Sender`; the coordinator depends on `TokenStore` and a refresh function, not on Auth | Auth implements Network's interfaces; `auth-social` implements Auth's; the flows depend on the `SecureStorage` interface, not on Keystore or Keychain |

SOLID is a guide here, not a goal: a class or interface is added only when it separates a real job (see "Deliberately not used" in 7).

### 5.8 Finishing Important Calls Before Logout

An important call, such as placing an order, should not be lost because the user taps logout. The app marks such calls; logout waits only for those, so a slow or unimportant call can't hold the user up.

```kotlin
paymentsApi.post<Order, OrderBody>("/orders", body, CallOptions(finishBeforeLogout = true))   // one call
apiClient.group("payments") { basePath = "/payments/v1"; finishBeforeLogout = true }          // a whole group
```

The default is `false`. It is not called "priority", because it doesn't change the order in which calls are sent.

**What happens on `logout()`**
1. New calls with `auth = true` are refused with `ApiError.SessionChanging`; otherwise the wait might never end. It is not `SessionExpired`, because the user may still be signed in, for example during a link. `refreshToken()` is refused in the same way. Calls with `auth = false` are not affected.
2. Logout waits for the marked calls, including their retries and any token refresh, for **at most 10 seconds** in total.
3. Normal calls are not waited for. One that is already sent may still return its result, but once step 5 starts it gets no token any more: it isn't sent again, starts no refresh and fails with `SessionChanging`.
4. Logout waits for a token refresh that is already running. If that refresh were rejected during step 5, it would end the session, even after a successful link.
5. `POST /logout` is sent, then the tokens are cleared, and new calls are accepted again.

**Rules**
- **Same for `deleteAccount()` and `link()`.** `link()` waits just before `POST /link`, after the native sign-in, so new calls are refused only for a short time.
- **Time limit reached:** logout goes on. The calls are not cancelled, but they can't be sent again once step 5 starts. The limit covers only the marked calls; a running refresh ends by itself at the request timeout (15 seconds by default).
- **One after another:** a logout and a link never run at the same time; the second one waits for the first. So Auth reads the tokens inside the `afterPendingCalls` block, and never calls `afterPendingCalls` inside such a block, because it would wait for itself.
- **Logout cancelled or failed:** new calls are always accepted again afterwards.
- **One event:** if a token refresh is rejected while a logout is running, Auth emits only `LoggedOut`, not `Expired`.
- **The app** shows its own "Signing out…" state while `logout()` runs.

**What the client can't do**
- **The server ended the session** (e.g. a login on another device): the tokens are already dead, so pending calls can't finish, marked or not. They fail with `SessionExpired` (5.3 step 5).
- **Time limit reached, app closed or connection lost:** the client can't know whether the server processed the call. For orders and payments, the backend should accept a unique request ID, so the app can safely send the same one again (11.1 G2).

---

## 6. Auth Module (`kmp-auth`)

### 6.1 Public API (draft)
```kotlin
class AuthConfig(                                // built via DSL builder; all values come from the host
    val baseUrl: String,
    val clientInfo: ClientInfo,                  // platform, appVersion → auth request bodies
    val defaultHeaders: Map<String, String> = emptyMap(),          // X-QA-Key (QA only), X-Platform, X-App-Version (5.5)
    val headerProviders: List<ScopedHeaderProvider> = emptyList(),
    val deviceIdHeaderName: String? = "X-Device-Id",               // null = don't send the device ID as a header
    val retryPolicy: RetryPolicy = RetryPolicy(maxRetries = 2),
    val retryRules: List<ScopedRetryPolicy> = emptyList(),
    val authErrorRules: AuthErrorRules = AuthErrorRules(),
    val socialProviders: Map<SocialProvider, () -> SocialAuthProvider> = emptyMap(), // EnabledSocialProviders.all (6.5); empty = social off
    val enableLogging: Boolean = false,
)

object AuthModule {
    // Instant (no I/O). Called again with the same baseUrl, it returns the SAME AuthManager (5.3 step 10).
    fun create(config: AuthConfig, platformContext: PlatformContext): AuthManager
}

class AuthManager {
    val apiClient: ApiClient                     // shared, already authorized, for the app's other APIs
    val authState: StateFlow<AuthState>          // Loading (until saved tokens are read) | SignedOut | SignedIn(account) | Refreshing
    val accessToken: StateFlow<String?>          // read-only
    suspend fun deviceId(): String               // read-only; generated and persisted by Auth (read from storage)
    val sessionEvents: SharedFlow<SessionEvent>  // Expired, AccountChanged, LoggedOut

    suspend fun getProviders(): ApiResult<List<Provider>>
    suspend fun availableLoginMethods(): AuthResult<List<LoginMethodType>>  // enabled in this build AND allowed by /providers → which buttons to show; Failure = couldn't load (show error + retry)
    suspend fun lastLoginMethod(): LoginMethodType?  // method last used on this device, or null; for "sign in again with Google" and wrong-option reminders
    suspend fun login(method: LoginMethod): AuthResult<Account>                  // ONE entry point for every method
    suspend fun link(method: LoginMethod): AuthResult<LinkResult>                // same methods, upgrades the current account
    suspend fun requestOtp(destination: OtpDestination): AuthResult<OtpSession>  // OTP step 1: send the code
    suspend fun requestTokenRefresh(): ApiResult<Unit>   // calls apiClient.refreshToken() (5.2)
    suspend fun logout(): ApiResult<Unit>
    suspend fun deleteAccount(): ApiResult<Unit>
}

sealed interface LoginMethod {
    data object Guest : LoginMethod
    data class Password(val identifier: String, val password: String) : LoginMethod
    data class Otp(val session: OtpSession, val code: String) : LoginMethod
    data class Social(val provider: SocialProvider) : LoginMethod   // handled by auth-social (6.5)
}

enum class SocialProvider { GOOGLE, FACEBOOK, APPLE }
enum class LoginMethodType { GUEST, GOOGLE, FACEBOOK, APPLE }   // PASSWORD, OTP added when those are built

// Defined in auth so the sealed LoginMethod can reference it; implemented in auth-social
interface SocialAuthProvider {
    val id: SocialProvider
    suspend fun signIn(nonce: String): SocialCredential    // runs the native SDK; nonce = /challenge value, passed as is
    suspend fun signOut()                                  // called by logout()
}

// All three providers return an id token; Apple adds the authorization code. No user data.
data class SocialCredential(val idToken: String, val authorizationCode: String? = null)

sealed interface OtpDestination {
    data class Phone(val number: String) : OtpDestination
    data class Email(val address: String) : OtpDestination
}

data class OtpSession(val challengeId: String, val expiresAtEpochMs: Long, val destination: OtpDestination)

// ApiError is sealed in Network, so Auth wraps it and adds its own local errors
sealed interface AuthResult<out T> {
    data class Success<T>(val data: T) : AuthResult<T>
    data class Failure(val error: AuthError) : AuthResult<Nothing>
}

sealed interface AuthError {
    data class Api(val error: ApiError) : AuthError        // server / network / parsing
    data class ProviderNotSupported(val provider: String) : AuthError   // server's /providers doesn't allow it
    data class ProviderNotConfigured(val provider: String) : AuthError  // not enabled in this build (or auth-social not added)
    data object Cancelled : AuthError                      // the user backed out of the native sign-in; UI shows nothing
    data class ProviderFailed(val provider: String, val message: String?) : AuthError  // SDK or configuration error; UI shows an error
    data object ChallengeExpired : AuthError               // challenge ran out (300 s) before /login; start the login again
    data object OtpExpired : AuthError
    data object NotSignedIn : AuthError                    // link() without a current session
}
```

**How the app uses it**
```kotlin
authManager.login(LoginMethod.Guest)
// Password / OTP: reserved in the API, built later (phase 3b)

authManager.login(LoginMethod.Social(SocialProvider.GOOGLE))     // needs auth-social + Google enabled
authManager.login(LoginMethod.Social(SocialProvider.FACEBOOK))
authManager.login(LoginMethod.Social(SocialProvider.APPLE))

authManager.link(LoginMethod.Social(SocialProvider.GOOGLE))      // guest → Google
```

- **Social is centralized:** the app passes only the provider. The module calls `/challenge`, hands the nonce to the registered `SocialAuthProvider` (which runs the native SDK), and finishes the login. The `auth` module itself has no SDK dependency.
- **Social not available:** if `auth-social` isn't added, or the provider isn't enabled in `authSocial { }`, `login(Social(...))` returns `AuthError.ProviderNotConfigured` at once: no crash, no network call. Use `availableLoginMethods()` to show only the buttons that work.
- **Login options failed to load:** `availableLoginMethods()` returns a `Failure`, never an empty or partial list, when `/providers` can't be fetched and there is no saved copy. The error tells the UI what happened: `ApiError.Network` (no connection), or `ApiError.Http` with the server's status, `code` and `message` (server error or down). The host shows the matching message and a retry; it never shows a lone guest button by accident.
- **Last login method:** after every successful login or link, the module saves which method was used (not sensitive) and returns it from `lastLoginMethod()`. It survives logout and session expiry, and is cleared by account deletion, app-data clear or reinstall. The host uses it to put that option first ("Sign in again with Google") and to **remind the user if they pick a different option** than last time, so a returning Google user doesn't land in an empty guest account by mistake. A user who does can log out and sign in with the right option; signing in with Google returns their original account.
- **OTP (future) will be the only two-step method**, because the user must read the code in between: `requestOtp` sends it, `login(Otp(...))` finishes. `OtpSession` carries the challengeId and expiry; an expired session fails early with a clear error.
- **Unsupported method:** `login` checks the method against `/providers` and fails early with `AuthError.ProviderNotSupported` if the server doesn't allow it on this platform. **Cache rule:** the `/providers` result is saved to storage and refreshed once per app launch. If the fetch fails, the saved copy is used. With no saved copy at all (first launch, no network), every method including guest fails with the network error until `/providers` can be fetched once.
- **Link** accepts the same `LoginMethod`s except `Guest` (`ProviderNotSupported`), and needs a current session (`NotSignedIn` otherwise).
- **Cancelled or failed native sign-in:** if the user backs out of the Google / Facebook / Apple sheet, `login` returns `AuthError.Cancelled`; if the SDK or its configuration fails, it returns `AuthError.ProviderFailed`. Nothing is saved in either case.
- **Logout** also calls `signOut()` on the social provider used for the session, so the next social login shows the account picker again.

There is no `setToken` / `setRefreshToken`. `TokenStore` and `SecureStorage` are `internal`.

`AuthConfig` builds the `NetworkConfig` itself: it passes on the host's headers, retry settings and `AuthErrorRules`, and plugs in its own `TokenStore`, `TokenRefresher`, `onSessionExpired` (emits `SessionEvent.Expired`) and device-ID header provider (5.3, 5.5, 5.6).

Auth calls its endpoints through an internal group: `apiClient.group("auth") { basePath = "/auth/v1"; auth = false }`, overriding `auth = true` per call for `/link`, `/logout` and `DELETE /account`. Host rules can therefore exclude or target Auth's calls with the `"auth"` group name.

### 6.1.1 Internal design of `login()` / `link()`

```kotlin
internal interface LoginStrategy<M : LoginMethod> {
    val provider: String                 // "guest", "google", "facebook", "apple", "password", "otp"
    val credentialType: String           // "device_secret", "id_token" ("password", "otp" later)
    val retryExpiredChallenge: Boolean   // true for guest; false for social, whose id token is bound to the old nonce (6.2)
    suspend fun challenge(method: M): Challenge?                          // null → no challenge needed
    suspend fun credential(method: M, challenge: Challenge?): JsonObject  // the "credential" body field
}

internal class LoginStrategyRegistry(strategies: List<LoginStrategy<*>>) {
    fun strategyFor(method: LoginMethod): LoginStrategy<LoginMethod>      // Guest → GuestStrategy, Social → SocialLoginStrategy, …
    // The only place with a cast to LoginStrategy<LoginMethod>; a test checks that every method gets its own strategy
}

internal class LoginFlow(/* registry, repository, tokenStore, providersCache */) {
    // Template method: identical steps for every method, used by both login() and link()
    suspend fun run(method: LoginMethod, mode: Mode /* LOGIN | LINK */): AuthResult<Account> {
        // 1. check method against /providers          → ProviderNotSupported
        // 2. strategy.challenge(method)                → POST /challenge (if needed)
        // 3. strategy.credential(method, challenge)    → e.g. SocialAuthProvider.signIn(nonce) → Cancelled / ProviderFailed
        // 4. POST /login or /link with provider, credentialType, challengeId, credential, deviceId, client
        //    LINK: steps 4 and 5 run inside apiClient.afterPendingCalls (5.8)
        // 5. save tokens atomically, update authState, emit LoggedIn / AccountChanged
        // Challenge expired in step 4: start again from step 2 once if strategy.retryExpiredChallenge, else ChallengeExpired
    }
}
```

`LogoutFlow` does the same for `logout()` and `deleteAccount()`: wait for the important calls (`apiClient.afterPendingCalls`, 5.8), server call, clear local data, social `signOut()`, event (6.2). `ProvidersCache` loads and saves the `/providers` result (6.1).

| Strategy | Methods | Challenge | Credential body |
|---|---|---|---|
| `GuestStrategy` | `Guest` | Yes (no nonce) | `{ secret }` from secure storage (created on first use) |
| `SocialLoginStrategy` | `Social(GOOGLE / FACEBOOK / APPLE)` | Yes, nonce passed to `SocialAuthProvider.signIn` | `{ idToken }` (+ `authorizationCode` for Apple) Facebook uses `{ idToken }` too (Limited Login, 6.5.6) |
| `PasswordStrategy` *(future, not in this plan's scope)* | `Password` | TBC | `{ identifier, password }` (TBC) |
| `OtpStrategy` *(future, not in this plan's scope)* | `Otp` | Already done by `requestOtp`; reuses `session.challengeId` | `{ code }` (TBC) |

**Adding a new method later:**
- A new **social provider** (e.g. Microsoft, X) = one new `SocialProvider` value + one new `SocialAuthProvider` in `auth-social` + a switch entry in the plugin. `login()` and `SocialLoginStrategy` don't change.
- A new **non-social method** (e.g. magic link) = one new `LoginMethod` subtype + one new strategy + its registry entry. `LoginFlow` doesn't change.

### 6.2 Flows

Every method runs through the same `LoginFlow` (6.1.1). Only the challenge and credential steps differ.

- **Guest:** `login(LoginMethod.Guest)`
  1. `POST /challenge { guest, device_secret }` returns a `challengeId` (no nonce).
  2. `POST /login` with `credential.secret` + `deviceId`.
  3. The **guest secret** (32 random bytes, base64url) and the **deviceId** (UUID) are generated once and persisted. Losing them loses the guest account.
- **Social (Google / Facebook / Apple):** `login(LoginMethod.Social(GOOGLE))`
  1. Check the provider is enabled in this build (`ProviderNotConfigured`) and allowed by `/providers` (`ProviderNotSupported`).
  2. `POST /challenge` returns `challengeId` + `nonce`.
  3. `SocialAuthProviderFactory` (in `auth`) creates the provider on first use (lazy) from `AuthConfig.socialProviders` and calls `signIn(nonce)`, which runs the native SDK and returns a `SocialCredential`.
  4. `POST /login` with `credential.idToken` (all three providers return an id token).
- **Password and OTP are future work** (backend decision): the API shape below is reserved so adding them later doesn't change `login()`, but nothing is built now.
- **Password:** `login(LoginMethod.Password(identifier, password))`. Challenge (if the backend needs one) → `POST /login` with the password credential. Payload TBC (backend question 8).
- **OTP:** two app calls, because the user reads the code in between.
  1. `requestOtp(destination)` → `POST /challenge` (sends the code) → returns `OtpSession` (challengeId, expiry).
  2. `login(LoginMethod.Otp(session, code))` → `POST /login` with the OTP credential, reusing `session.challengeId`. Payload TBC (backend question 8).

```mermaid
sequenceDiagram
    participant App
    participant AM as AuthManager / LoginFlow
    participant SP as SocialAuthProvider (auth-social)
    participant SDK as Google / Facebook / Apple SDK
    participant API as Server

    alt Guest
        App->>AM: login(Guest)
        AM->>API: POST /challenge {guest, device_secret}
        API-->>AM: challengeId (no nonce)
        AM->>API: POST /login {challengeId, secret, deviceId, client}
    else Social
        App->>AM: login(Social(GOOGLE))
        AM->>AM: enabled in build? allowed by /providers?
        AM->>API: POST /challenge {google, id_token}
        API-->>AM: challengeId + nonce
        AM->>SP: signIn(nonce) (provider created lazily)
        SP->>SDK: native sign-in with nonce
        SDK-->>SP: idToken
        SP-->>AM: SocialCredential
        AM->>API: POST /login {challengeId, credential, deviceId, client}
    else Password
        App->>AM: login(Password(identifier, password))
        AM->>API: POST /challenge (if required, TBC)
        AM->>API: POST /login {password credential, deviceId, client}
    else OTP
        App->>AM: requestOtp(Phone / Email)
        AM->>API: POST /challenge {otp, destination}
        API-->>AM: challengeId (code sent to user)
        AM-->>App: OtpSession
        App->>AM: login(Otp(session, code))
        AM->>API: POST /login {challengeId, code, deviceId, client}
    end
    API-->>AM: TokenResponse
    AM->>AM: save tokens, update authState
    AM-->>App: AuthResult.Success(Account)
```

- **Link (current account → social / password / OTP):** `link(method)` runs the same flow against `POST /link`, with Bearer + `refreshToken` in the body. If `merged: true` and the accountId changes, replace the tokens and account atomically and emit `SessionEvent.AccountChanged`.
- **Challenge is mandatory and its expiry is enforced:** `/login` and `/link` fail without a valid, unexpired challenge (300 s). The module always requests a fresh challenge at the start of each `login()` / `link()` and never reuses one. If the server rejects the challenge as expired (e.g. the user left the Google sheet open too long), guest login requests a new challenge and retries once; social login returns `AuthError.ChallengeExpired`, because the id token is bound to the old nonce and the user must sign in again. `LoginFlow` reads this from `strategy.retryExpiredChallenge`; it never checks which method it is running.
- **Logout:** wait for the important calls (5.8), `POST /logout` **with the Bearer token**, then clear local tokens **even if the server call fails**, and call `signOut()` on the social provider if the session came from one.
- **Delete account:** wait for the important calls (5.8), `DELETE /account`, then clear everything, including the guest secret.

### 6.3 Secure Storage
- **`SecureStorage` is an internal interface** with one implementation per platform, so common tests can use a fake. Only the function that creates it is `expect/actual`.
- **Android:** DataStore + Android Keystore AES-GCM key (`EncryptedSharedPreferences` is deprecated).
- **iOS:** Keychain, `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`.
- Stores: access token, refresh token, expiry, session generation (kept when the tokens are cleared, 5.3 step 8), account, deviceId, guest secret, the saved `/providers` result and the last login method.
- `TokenStoreImpl` uses one mutex for all its writes (login, link, logout, refresh), so `replace` is atomic, and guards them by the session generation (5.3 step 8).
- **Startup:** `authState` is `Loading` until the first read finishes, then `SignedIn` or `SignedOut`. The app shows its splash while `Loading`, so the login screen never flashes for a signed-in user.
- **Reinstall = fresh start on both platforms.** iOS Keychain items survive an uninstall, so on the first launch after install (detected by a marker kept outside the Keychain) the module clears its leftover Keychain items. A reinstall therefore means a new guest account and a new login, as on Android.
- **Android backup:** the store must not be restored onto another device, because the Keystore key doesn't travel with it. The module ships backup-exclusion rules for the host to reference, and in any case treats a decrypt failure as an empty store (`SignedOut`), never a crash.

### 6.4 Models
`@Serializable` DTOs that match the payloads exactly:
- `ProvidersResponse`
- `ChallengeRequest` (optional OTP `destination`, TBC) / `ChallengeResponse` (nullable `params.nonce`)
- `LoginRequest` with the `credential` field built by the strategy (`{ secret }`, `{ idToken }` + optional `authorizationCode`; password and OTP shapes later)
- `TokenResponse` (nullable `account` and `merged`)
- `LinkRequest`, `LogoutRequest`, `RefreshRequest`
- `ClientInfo`, `ErrorEnvelope`

Public (non-DTO) types: `LoginMethod`, `LoginMethodType`, `SocialProvider`, `SocialAuthProvider`, `SocialCredential`, `OtpDestination`, `OtpSession`, `AuthResult`, `AuthError`, `Account`, `LinkResult`.

### 6.5 Auth Social Module (`auth-social`, optional)

**Centralized social sign-in** for Google, Facebook and Apple, behind the `SocialAuthProvider` interface from `auth`.

```kotlin
// auth (internal): built from AuthConfig.socialProviders
internal class SocialAuthProviderFactory(            // Factory / Registry
    private val factories: Map<SocialProvider, () -> SocialAuthProvider>  // EnabledSocialProviders.all, passed by the host
) {
    private val created = mutableMapOf<SocialProvider, SocialAuthProvider>()
    fun get(id: SocialProvider): SocialAuthProvider? =               // null → ProviderNotConfigured
        created.getOrPut(id) { factories[id]?.invoke() ?: return null }  // created lazily, on first use
}
```

| Provider | Android | iOS | Credential |
|---|---|---|---|
| **Google** | Credential Manager + Google ID (`setNonce`) | GoogleSignIn 9.x (sign-in call with `nonce`) | id token (nonce-bound) |
| **Facebook** | Facebook Login SDK 18.x, **Limited Login** (`LoginConfiguration(permissions, nonce)`) | FacebookLogin 18.x, **Limited Login** (`FBSDKLoginConfiguration(..., tracking = Limited, nonce)`) | id token on **both** platforms (OIDC JWT, nonce-bound). Confirmed by the backend (6.5.6) |
| **Apple** | Web OAuth flow (Custom Tab + redirect); Apple has no Android SDK. `authorizationCode` comes from the OAuth callback | AuthenticationServices (system framework). `authorizationCode` comes from the SDK's credential | id token + `authorizationCode` (backend takes the code from either source) |

**No personal data (decided):** the backend needs no user details, so providers ask for the minimum (no extra scopes; Facebook `public_profile` only, which Facebook requires) and return only the token and, for Apple, the authorization code. `SocialCredential` carries no name, email or picture.

**Nonce rule (decided):** the backend verifies the nonce in every social id token. Each provider gives the SDK the `nonce` string from the `/challenge` response **exactly as received**: no hashing, no encoding, no client-generated nonce. So the token's `nonce` claim equals the server's value.

**How social reaches `auth` (one line in the host):**
```kotlin
// EnabledSocialProviders is generated by the authSocial { } plugin in the host's shared module
val config = authConfig {
    baseUrl = BASE_URL
    socialProviders = EnabledSocialProviders.all   // only the providers switched on; omit the line = social off
}
```
Each provider module exposes **one public function** that creates its provider (e.g. `googleAuthProvider(config)`); everything else in it is `internal`. The generated `EnabledSocialProviders.all` is a map of those functions for the enabled providers, so nothing is created until first use. `auth-social` itself holds the shared helpers and `AuthSocial.handleOpenUrl`.

Each provider is written in Kotlin with **expect/actual** (an `expect fun` factory per provider, `actual` in `androidMain` / `iosMain`). There is no Swift code in the modules. The platform calls follow KMPAuth's implementation (13.2), changed to take the server nonce.

#### 6.5.1 One build-time switch (`authSocial { }`)

KMP is built by Gradle, so **one Gradle block controls both platforms**. It lives in the host's shared module `build.gradle.kts`:

```kotlin
plugins { id("com.tk.auth.social") }

authSocial {
    google   { enabled = true;  clientId = providers.gradleProperty("google.clientId") }
    apple    { enabled = true;  servicesId = "...";  redirectUri = "..." }   // ids used by the Android web flow
    facebook { enabled = false }                                           // off on Android AND iOS
}
```

From that one block the plugin:

| Output | Android | iOS |
|---|---|---|
| Provider modules | Adds only the enabled `auth-social-<provider>` modules to the host's shared module. Each module carries its own Android SDK dependency. | ← same modules. Each declares its iOS SDK with Kotlin's Swift package import (`swiftPMDependencies { swiftPackage(...) }`); Apple needs none. |
| Generated code | `EnabledSocialProviders` in `commonMain`: the same list for both platforms | ← same |
| Platform config | Generated values (Google client ID, Facebook app ID / client token), set in code at first use; manifest entries only for enabled providers | Generated `xcconfig` values referenced from `Info.plist` (URL schemes, `FacebookAppID`, `GIDClientID`, …) |
| iOS SDK linking | – | The matching Swift packages must be linked into the Xcode app target (6.5.3). The build fails with a clear message if an enabled provider's package is missing. |
| Validation | Build fails if an enabled provider is missing a required value | ← same |

- **Disabled providers are never included:** no code, no SDK, no manifest entries, no startup init, no privacy manifest. This matters most for Facebook (size, startup init, privacy declarations). It holds by construction: a disabled provider's Gradle module is simply not a dependency (KMPAuth is split per provider the same way).
- **Per build / environment:** the values come from Gradle properties, so a build can switch a provider or use different client IDs for `qa` and `prod` (e.g. `-Psocial.google=false`). Android product flavors aren't available in a KMP shared module, so the switch is per build, not per flavor.
- R8 / linker dead stripping stays on as an extra cleanup for our own code, but it isn't relied on: it can't remove SDKs kept alive by their manifest entries, keep rules or the `-ObjC` linker flag.

#### 6.5.2 Lazy start of included SDKs

SDKs that **are** included start only when the user first uses them, not at app launch:
- Providers are registered as factories (`() -> SocialAuthProvider`) and created on the first `login(Social(...))`.
- **Facebook:** its automatic startup is turned off (`FacebookAutoInitEnabled = NO`, `FacebookAutoLogAppEventsEnabled = NO` on iOS; the equivalent manifest flags on Android). The provider sets the app ID and client token in code and initializes the SDK just before the first login.
- **Google:** configured with the client ID at sign-in time.
- **Apple:** nothing to initialize.
- A misconfigured provider therefore never crashes the app at launch.

#### 6.5.3 iOS integration

- **Kotlin only, via expect/actual.** The iOS `actual` providers call the SDKs' Objective-C APIs directly from Kotlin (`GIDSignIn`, `FBSDKLoginManager`, `ASAuthorizationController`). KMPAuth does exactly this, so it is proven. No Swift classes, no `kmp-auth/ios/` folder.
- **SDKs come through Kotlin's Swift package import** (`swiftPMDependencies`, experimental, Kotlin 2.4+), not CocoaPods: CocoaPods trunk is read-only since December 2026, so new SDK versions no longer arrive there. Versions to start from (the ones KMPAuth uses): `GoogleSignIn-iOS` 9.1.0 (product `GoogleSignIn`), `facebook-ios-sdk` 18.0.0 (products `FacebookCore`, `FacebookLogin`).
- **Linking in Xcode:** the Swift package import gives Kotlin the headers, but the app target still has to link the packages. KMPAuth asks the host to add them by hand in Xcode (File → Add Package Dependencies). We do the same, once per enabled provider, and the plugin fails the build if one is missing. Automating this step is a spike in phase 5c.
- **One framework:** the libraries are Gradle dependencies of the host's shared module and are compiled into its single framework (`SharedLogic`). We don't ship `TKNetwork` / `TKAuth` frameworks, because each Kotlin framework would carry its own Kotlin runtime.
- **Presenting view controller:** looked up from the active `UIWindowScene` (not the deprecated `keyWindow`).
- SDK calls run on the **main thread** (`Dispatchers.Main`).
- **Redirect URLs:** the app forwards them with one call, `AuthSocial.handleOpenUrl(url)`, from `onOpenURL` / `application(_:open:options:)`. The Kotlin helper passes the URL to whichever enabled SDK owns it, so the app has no SDK imports in Swift.
- **Cancel detection:** mapped from the SDK result (`GIDSignIn` error domain `com.google.GIDSignIn` code `-5`, Facebook `isCancelled`, Apple `ASAuthorizationErrorCanceled`) to `AuthError.Cancelled`.

#### 6.5.4 Android integration

- Providers that show UI need the current `Activity`; `PlatformContext` supplies an `ActivityProvider` (no Activity is held, so nothing leaks).
- **Google:** Credential Manager with `GetGoogleIdOption.setNonce(nonce)`. Fallback to the legacy Google Sign-In only if Credential Manager is unavailable on the device (KMPAuth does this; decide in phase 5b whether we need it).
- **Facebook:** Limited Login only returns its result through `onActivityResult`. The Facebook module contains a small transparent **internal Activity** that starts the login and receives the result, so the host does **not** override `onActivityResult` (KMPAuth requires the host to forward it).
- **Apple on Android** uses a Custom Tab. Apple redirects only to an HTTPS address on a registered domain, so the **backend hosts the redirect endpoint**: it receives Apple's response and bounces it into the app through an app link carrying the `id_token` and `authorizationCode`. This needs a small backend addition (backend question 13).
- **Interrupted sign-in:** the login runs in the module's own scope, not the Activity's, so a screen rotation doesn't lose it. If the process is killed while the user is in the Custom Tab or Facebook screen, the pending login is gone: the returning redirect is ignored and the user taps the button again (a fresh challenge is requested).

#### 6.5.5 Switching social off

| Way | How | Result |
|---|---|---|
| Don't add the module | Only `implementation("com.tk.auth:auth")`, no plugin | No social code or SDKs at all (recommended if never needed) |
| Disable everything | `authSocial { }` with every provider `enabled = false` | No SDKs; empty `EnabledSocialProviders`; useful when social varies by build |

In both cases the `auth` module works as normal with guest login (and password / OTP once built). `login(Social(...))` returns `ProviderNotConfigured`, and `availableLoginMethods()` returns no social methods, so no social buttons are shown.

#### 6.5.6 Facebook

**Decision: Facebook is in scope, and the backend has confirmed it will support it.** KMPAuth shows it works in pure Kotlin on both platforms. Like every provider, it is on only where the host enables it in `authSocial { }`.

- **Limited Login on both platforms.** It returns an **OIDC id token (JWT)** that carries the nonce, the same shape as Google and Apple. So Facebook fits the existing `/challenge` → `signIn(nonce)` → `/login { idToken }` flow with no special case, and no access-token credential is needed.
- **No tracking prompt:** Limited Login doesn't need the iOS App Tracking Transparency prompt. Classic login (Graph API access token) does, and isn't planned.
- **Nonce:** the token's `nonce` claim is exactly the string given to the SDK. We pass the server nonce **as is** (see the nonce rule in 6.5). KMPAuth generates its own nonce here; that's the part we change.
- **What the backend adds (confirmed):** `facebook` in `/providers` with `credentialType: id_token`; verify the JWT against Facebook's public keys (`https://www.facebook.com/.well-known/oauth/openid/jwks/`), `iss = https://www.facebook.com`, `aud =` our Facebook app ID, and the nonce.
- **Host setup when enabled:** `authSocial { facebook { enabled = true; appId = …; clientToken = … } }`, the Facebook Swift package in Xcode, and `Info.plist` entries (`FacebookAppID`, `FacebookClientToken`, `FacebookDisplayName`, the `fb<appId>` URL scheme, `LSApplicationQueriesSchemes`). Android needs nothing by hand: the module's manifest and the generated values cover it.
- **Until `facebook` actually appears in `/providers`:** `login(Social(FACEBOOK))` returns `ProviderNotSupported`, and `availableLoginMethods()` hides the button, even if the build has Facebook enabled.

### 6.6 Host Configuration

**The host provides all configuration. The modules contain no app-specific values**: they define what can be configured, supply defaults, and validate.

| When | Where | What |
|---|---|---|
| **Build time** | Host's shared-module `build.gradle.kts` (`authSocial { }`) | Which social providers are on; Google `clientId`, Facebook `appId` / `clientToken`, Apple `servicesId` / `redirectUri`; per-flavor / per-environment values |
| **Run time** | Host code at startup (`AuthConfig` → `NetworkConfig`) | `baseUrl`; fixed headers (`X-QA-Key`, platform, app version); `HeaderProvider`s; retry policy and scoped rules; `AuthErrorRules` (which status / error codes mean token expired or session over); `clientInfo`; device-ID header name; `socialProviders = EnabledSocialProviders.all`; `PlatformContext` (`ActivityProvider` on Android) |

- **Module defaults** the host can override: 2 retries, 60 s refresh margin, backoff timings, `AuthErrorRules` (any 401).
- **Module-owned values** the host can read but never configure or change: device ID, guest secret, tokens.
- **Validation:** a missing required value (no `baseUrl`, an enabled provider without its ID) fails the build or startup with a clear message.
- **Where values are kept:** keys and environment-specific values go in `local.properties` / `gradle.properties` or CI secrets, never committed. Gradle feeds them to `authSocial { }`, BuildConfig and `xcconfig`, so both platforms get them from one place.

---

## 7. Design Patterns (used only where they solve a problem)

How the modules follow SOLID is in 5.7.

| Pattern | Where | Why |
|---|---|---|
| **Facade** | `AuthManager` | One entry point. Hides challenge, login, link, storage and refresh. Lets the app read tokens but not change them. |
| **Builder (Kotlin DSL)** | `NetworkConfig`, `AuthConfig` | Several optional fields. Checks required values like `baseUrl` up front. |
| **Factory** | `AuthModule.create(...)`, `HttpClientFactory` | Picks the platform engine (OkHttp/Darwin) and wires internals. The app never constructs internal classes. |
| **Sealed class (type-safe input)** | `LoginMethod` | One `login()` for every method; the compiler forces every method to be handled. |
| **Strategy** | `LoginStrategy`: `GuestStrategy`, `SocialLoginStrategy`, `PasswordStrategy`, `OtpStrategy` | Methods differ in challenge, nonce and credential body. A new method means a new strategy, without touching the login flow. |
| **Registry / Factory** | `LoginStrategyRegistry` | Maps a `LoginMethod` to its strategy, checked against `/providers`. |
| **Template Method** | `LoginFlow.run()` | Same steps for every method and for both login and link: check → challenge → credential → `/login` or `/link` → save tokens → events. |
| **Strategy (social)** | `SocialAuthProvider`: Google, Facebook, Apple | Centralized social sign-in; each provider wraps its own SDK behind one interface. |
| **Provider Factory (lazy)** | `SocialAuthProviderFactory` | Creates only enabled providers, on first use; unknown or disabled → `ProviderNotConfigured`. |
| **Adapter (social)** | Each `SocialAuthProvider` | Turns each SDK's result into a common `SocialCredential`. |
| **Dependency inversion** | `SocialAuthProvider` interface in `auth`, implementations in `auth-social` | `auth` has no SDK dependency; social is optional. |
| **Build-time configuration (code generation)** | `authSocial { }` plugin → `EnabledSocialProviders` | One switch for both platforms; disabled SDKs never enter the app. |
| **Repository** | `AuthRepository` (remote API only; tokens are kept by `TokenStoreImpl`) | Keeps HTTP apart from logic and storage, and is easy to fake in tests. |
| **Adapter / Dependency inversion** | `TokenStore` and `TokenRefresher` (Network interfaces, Auth internal impls) | Network can gate and refresh without depending on Auth or knowing its endpoints. Dependencies point one way. |
| **Policy (Strategy)** | `RetryPolicy`: global → scoped rule → group → per-call | Retry behaviour is data, not hard-coded. Each API or group picks its own count without new code paths. |
| **Provider (Supplier)** | `HeaderProvider` | Dynamic header values are read when each request is sent, so changes (e.g. language) apply without re-initialising. |
| **Scoped view (Decorator)** | `apiClient.group(name) { … }` | Adds group settings on top of the shared client without new connections or a second refresh coordinator. |
| **Specification** | `Scope.All / AllExcept / Only` | One small rule object decides which groups a header provider or retry rule applies to. |
| **Interceptor / Chain of Responsibility** | `Sender` chain: `PendingCallsSender` → `RetrySender` → `AuthSender` → `HttpSender` (5.7) | Each concern is its own step, in a fixed order, testable alone. |
| **Single-flight (Mutex + shared Deferred)** | `TokenRefreshCoordinator` | Meets "no API hits the server until a valid token arrives". |
| **Result type (sealed)** | `ApiResult<T>`, `ApiError` | Typed success and failure. No exceptions cross the module boundary. |
| **Observer** | `authState` (StateFlow), `sessionEvents` (SharedFlow) | The app reacts to expiry or account change without polling. |
| **expect/actual** | Creating the `SecureStorage` implementation, `ClientInfo`, `PlatformContext` | Keychain / Keystore behind one common API. |

**Deliberately not used**
- **Global `object` singletons for state:** they hurt testability. The app holds the single `AuthManager` instance, or injects it with Koin if it already uses Koin.
- **A DI framework inside the libraries:** libraries shouldn't force Koin or Hilt on consumers. Wire by hand in the factory.
- **One UseCase class per endpoint:** layers without value at this size. `AuthManager` methods are already the use cases.

---

## 8. Implementation Phases

| # | Phase | Output | Patterns |
|---|---|---|---|
| 0 | Repo setup | `git init` host; rename host from `com.ad.networksample` to `com.tk.networksample` (3.1); create `kmp-network` and `kmp-auth` repos (`kmp-auth` with `auth`, `auth-social` + its provider modules, `auth-social-plugin`); add as submodules; `includeBuild` wiring; version catalog entries (ktor, kotlinx-serialization, kotlinx-coroutines) | – |
| 1 | Network core | `NetworkConfig`, `HttpClientFactory`, `ApiClient`, `ApiResult`/`ApiError`, error-envelope parsing, logging, `RetryPolicy` with backoff; fixed + dynamic headers (`HeaderProvider`), per-call `CallOptions`, API groups, `Scope` include/exclude for headers and retry | Builder, Factory, Result, Interceptor, Policy, Provider, Scoped view, Specification |
| 2 | Refresh coordinator | Split `ApiClient` into the `Sender` chain (5.7); `AuthSender`; single-flight; proactive and reactive refresh; `TokenRefresher` interface + bare client; session generation check; signed-out calls; public `refreshToken()`; `SessionExpired` propagation | Chain of Responsibility, Single-flight, Adapter |
| 2b | Finish calls before logout | `PendingCallsSender`, `finishBeforeLogout` for calls and groups, `ApiClient.afterPendingCalls()` (5.8). Built after `AuthSender` works | Chain of Responsibility |
| 3 | Auth core | DTOs, `AuthRepository`, `LoginMethod`, `LoginStrategyRegistry`, `LoginFlow`, `AuthResult`/`AuthError`, `AuthManager`; generic `login()` with the Guest strategy; `SocialAuthProvider` interface + `SocialLoginStrategy` + lazy factory; `availableLoginMethods()`; `TokenRefresherImpl`; `Loading` state; single instance per `baseUrl`; `/providers` cache | Sealed class, Strategy, Registry, Template Method, Repository, Facade, Dependency inversion |
| 3b | Password & OTP | **Deferred (future plan).** `PasswordStrategy`, `OtpStrategy`, `requestOtp()`; not built now. `LoginMethod.Password` / `Otp` stay reserved in the API | Strategy |
| 4 | Secure storage | `SecureStorage` interface with Android Keystore + DataStore and iOS Keychain implementations; deviceId and guest-secret persistence; fresh start after reinstall (iOS); decrypt-failure reset and backup exclusion (Android) | expect/actual |
| 5 | Link, logout, delete | `LogoutFlow`, merged-account handling, local cleanup, social `signOut()`, session events | Observer |
| 5b | Auth Social | `auth-social`: Google and Apple provider modules in Kotlin expect/actual (Android + iOS), server nonce passed to each SDK; `AuthSocial.handleOpenUrl`. Apple on Android waits for the backend redirect endpoint (backend question 13) | Strategy, Provider Factory, Adapter, expect/actual |
| 5c | Social switch plugin | `auth-social-plugin`: `authSocial { }` DSL, adds only the enabled provider modules, `EnabledSocialProviders` generation, platform config, validation. **Spike first:** Swift package import in an included build, and how the packages get linked into the Xcode app target | Build-time configuration |
| 5d | Facebook provider | `auth-social/facebook`: Limited Login on Android (internal result Activity) and iOS; lazy SDK init. Backend support confirmed; end-to-end test once `facebook` is live in `/providers` | Strategy, expect/actual |
| 6 | iOS consumption | Single host framework (`SharedLogic`); the only Swift code is the one-line `AuthSocial.handleOpenUrl(url)` forward. No Swift-friendly API layer: the host is Compose Multiplatform, so Swift never calls the libraries | – |
| 7 | Sample app | `sharedUI` screen: login buttons from `availableLoginMethods()` → guest / social login → protected call → force expiry → watch queued requests resume | – |

### 8.1 Steps for Phases 2 and 2b

Each step is built, tested and committed before the next one starts.

| Step | Work | Status |
|---|---|---|
| 1 | `TokenStore`, `TokenRefresher`, `TokenRefreshCoordinator` and its tests (5.3) | Done |
| 2 | Token settings in `NetworkConfig` (5.2) | Done |
| 3 | Split `ApiClient` into `RetrySender` → `HttpSender`, with no behaviour change (5.7) | Done |
| 4 | Coordinator: a waiting call fails with `SessionExpired` if the session changed, instead of using the new session's token; update the test `rejectedRefreshDoesNotRemoveANewerLogin` (5.3 step 8) | Done |
| 5 | `auth` setting for calls and groups, `ApiRequest.accessToken`, `ApiResponse.canRetry`, `AuthSender`, bare client (5.7) | Done |
| 6 | `ApiClient.refreshToken()` (5.2) | Done |
| 7 | Try it in the sample app: force an expiry and watch the waiting calls continue | Done |
| 8 | Phase 2b: `PendingCallsSender`, `finishBeforeLogout`, `afterPendingCalls()` (5.8) | Done |
| 9 | Logout and link: `SessionChanging`, no refresh by older calls, wait for a running refresh, one block at a time (5.8) | Done |

---

## 9. Testing (Ktor `MockEngine`, `commonTest`)

- 20 parallel requests with an expired token → **exactly one** `/refresh` call; all 20 succeed with the new token.
- `AuthErrorRules`: only responses matching `tokenExpired` trigger a refresh; only a `/refresh` response matching `sessionInvalid` ends the session; a non-matching 401 is returned as a normal error.
- 401 → one refresh and one retry; a second 401 returns a failure (no infinite loop).
- Refresh rejected → store cleared, all waiting requests get `SessionExpired`, `SessionEvent.Expired` emitted.
- Tokens revoked by a login on another device (normal invalid-token error, immediate): next call rejected → refresh rejected → same session-over path.
- The rotated refresh token is saved; the old one is never reused.
- Network failure during refresh → tokens kept; the next request retries the refresh. If that retry is rejected (old token already invalidated) → `SessionExpired`.
- Logout and delete account: any 2xx is success regardless of body; a non-2xx is parsed from the error envelope.
- Cancelling one waiting caller doesn't cancel the shared refresh.
- Logout during an in-flight refresh: the refresh result is discarded (generation changed); the user stays signed out.
- Logout and a new login during an in-flight refresh: the old result is discarded and the new session is untouched (the generation is never used twice, even after a clear or an app restart).
- `TokenStore.replace` with an old generation, or on an empty store, returns false and changes nothing.
- Session changed while a call waits at the gate or between two tries → `SessionExpired`, the call is not sent with the new token, `onSessionExpired` is not called.
- Signed out with `auth = true`: the call goes out without a token; a 401 is returned with no refresh.
- Refresh fails with a network error or a 5xx → the waiting call is not retried, even with `maxRetries > 0`; exactly one `/refresh` call.
- No token store → calls go out without a token; a 401 is returned as a normal error.
- `refreshToken()`: refreshes a token that is still valid; joins a running refresh; signed out → `SessionExpired`.
- Logout waits for a call marked `finishBeforeLogout` (per call or group), including its retries and token refresh, and not for a normal call.
- Logout stops waiting after 10 seconds (virtual time); a marked call still running is not sent again once the logout itself has started.
- During the wait, new `auth = true` calls → `SessionChanging`, `auth = false` calls go through, and `POST /logout` itself is let through. Afterwards new calls are accepted again, also when the logout failed or was cancelled.
- Refresh rejected while a logout is running → only `LoggedOut` is emitted, not `Expired`.
- `link()` waits for marked calls before `POST /link`.
- During a logout or link, an older call that gets a 401 or waits for its retry starts no refresh → `SessionChanging`; `onSessionExpired` is not called.
- A logout or link starts only after a running refresh is done.
- `refreshToken()` during a logout or link → `SessionChanging`; the client passed to the block can refresh.
- A logout started during a link runs after the link.
- App start: `authState` is `Loading` until storage is read; requests made meanwhile wait, then go out with the saved token.
- App start offline with an expired token: the request fails with `ApiError.Network`; the session is kept.
- `AuthModule.create` twice with the same `baseUrl` returns the same instance.
- `TokenRefresher` is called through the bare client: no `Authorization` header, no recursion, no retry on a 5xx or network error.
- `/providers` cache: fetch failure falls back to the saved copy; no saved copy → the login fails with the network error.
- `availableLoginMethods()`: no saved copy and no network → `Failure(Api(Network))`; server error → `Failure(Api(Http))` with status, code and message; never an empty list on failure.
- `lastLoginMethod()`: set after login and link; kept after logout and session expiry; cleared by account deletion.
- Storage: a decrypt failure yields an empty store (`SignedOut`); first launch after reinstall clears leftover Keychain items.
- Empty 2xx body with `T = Unit` → `Success(Unit)`.
- Guest challenge parses with no nonce.
- Link with `merged: true` replaces the accountId and emits `AccountChanged`.
- Error envelope maps to `ApiError.Http(status, code, message)`.
- Logout sends the Bearer token and clears local state even when the server call fails.
- Expired challenge: guest requests a new one and retries once; social returns `ChallengeExpired`.
- Retry count: `maxRetries = 0` → 1 attempt; `1` → 2 attempts; `N` → N + 1 attempts on repeated 5xx / IO errors.
- Per-call `retry` overrides the global policy; `null` falls back to it.
- 4xx (except 429) is never retried; 429 waits for `Retry-After`.
- A 401 refresh-retry doesn't use up the retry count and still happens with `maxRetries = 0`.
- Backoff delays grow and are capped (virtual time via `runTest`).
- Cancelling during a backoff delay stops further attempts.
- Fixed headers are on every request; a `HeaderProvider` is called per request, so a changed value (language) shows up on the next call.
- Dynamic headers are also on Auth calls and the `/refresh` call.
- Header precedence: per-call beats group beats global; `skipHeaders` removes a header for one call.
- `Authorization` can't be set or overridden by any host or per-call header.
- `Authorization` isn't sent to a non-`baseUrl` host unless the group sets `sendAuthToken = true`.
- `Scope.AllExcept` skips the listed groups and covers `"default"`; `Scope.Only` covers just the listed groups.
- Retry resolution: per-call → group → scoped rule → global.
- `login()` picks the right strategy for every `LoginMethod` subtype and sends the correct `provider`, `credentialType` and `credential`.
- Social: the nonce from `/challenge` is passed to `SocialAuthProvider.signIn`; user cancels → `AuthError.Cancelled`; SDK or configuration error → `AuthError.ProviderFailed`; nothing saved in either case (fake providers).
- Social provider not in `AuthConfig.socialProviders` (not enabled, or `auth-social` not added) → `ProviderNotConfigured`, no network call.
- `SocialAuthProviderFactory` creates a provider only on first use, and only once.
- `availableLoginMethods()` success = enabled in build ∩ allowed by `/providers`; contains no social methods when social is off.
- Logout calls `signOut()` on the social provider used for the session.
- Plugin (Gradle TestKit): a disabled provider adds no provider module, SDK dependency or Swift package; `EnabledSocialProviders` matches the switch; an enabled provider without its ID fails the build.
- A method not in `/providers` → `AuthError.ProviderNotSupported`, no network call to `/login`.
- Facebook: the provider returns an id token on both platforms; not in `/providers` → `ProviderNotSupported` even when enabled in the build.
- OTP (when built): `requestOtp` returns a session; `login(Otp)` reuses its challengeId; an expired session → `AuthError.OtpExpired`.
- `link(Guest)` → `ProviderNotSupported`; `link()` without a session → `NotSignedIn`.
- The same `LoginFlow` runs for login and link (only the endpoint differs).
- Strategies and the repository are tested with fakes.

### 9.1 Device test list (social providers)

The native providers and the Gradle switch can't be covered by a mock server. Each row is run by hand on a real device or simulator, for every enabled provider:

| Check | Google | Facebook | Apple |
|---|---|---|---|
| Android: sign in → `/login` succeeds (nonce accepted) | ✓ | ✓ | ✓ (web flow) |
| iOS: sign in → `/login` succeeds (nonce accepted) | ✓ | ✓ | ✓ |
| User cancels → `Cancelled`, no error shown | ✓ | ✓ | ✓ |
| Wrong / missing client ID → `ProviderFailed`, no crash | ✓ | ✓ | ✓ |
| Redirect back into the app works (`handleOpenUrl` / app link) | iOS | iOS + Android | Android |
| Screen rotation during sign-in (Android) | ✓ | ✓ | ✓ |
| `link()` from a guest account | ✓ | ✓ | ✓ |
| Logout, then sign in again shows the account picker | ✓ | ✓ | – |
| Provider switched off → SDK absent from the built app | ✓ | ✓ | – |

---

## 10. Security Notes

- **Don't commit the `X-QA-Key` or sample tokens** to any repo. Load the key from `local.properties` → BuildConfig (Android) / `.xcconfig` (iOS), and leave it out of release builds. The key is in plain text in the shared API notes, so rotate it if those have been shared.
- Never log full tokens. Redact `Authorization` and `X-QA-Key` in the logging plugin.
- Tokens and the guest secret live only in secure storage (Keychain / Keystore), never in plain prefs.
- Social provider IDs (client IDs, Facebook app ID / client token) come from `gradle.properties` / `local.properties` / CI secrets per environment, not hard-coded in the modules.

---

## 11. Backend Questions (answered, and what remains)

1. ~~Which status / `error.code` mean expired access token and invalid refresh token?~~ **Decided:** the host provides them through `AuthErrorRules` (5.3); the modules hard-code none. The host team still needs the real values from the backend.
2. ~~Does `/refresh` invalidate the old refresh token right away?~~ **Answered: yes, immediately, no grace window.** See the known limit in 5.3 step 6.
3. ~~Does `/logout` need a Bearer header?~~ **Answered: yes.** Note: the Postman `/logout` request sends no `Authorization` header, so re-confirm.
4. ~~Is `X-QA-Key` sent in production?~~ **Answered: no, QA only.** The host adds it only in QA builds.
5. ~~`/logout` and `DELETE /account` responses~~ **Answered:** success is the HTTP status (2xx), no body to parse. Errors use the standard envelope `{ "error": { "code", "message" } }`.
6. ~~Is the challenge expiry enforced at `/login`?~~ **Answered: yes.** A challenge is mandatory and login fails without a valid one (6.2).
7. ~~Device ID / platform / app version as headers on every API?~~ **Answered: yes, all three.** The Postman collection defines no header names for them (it only has `accept`, `Content-Type`, `X-QA-Key`, `Authorization`), so the host sets the names (section 4). **To confirm with the backend:** the names it expects.
8. ~~Password and OTP login payloads~~ **Deferred: future plan, not now.** Phase 3b is on hold; the questions (provider / credentialType values, OTP delivery, credential bodies, sign-up / forgot-password) come back when it's scheduled.
9. ~~Apple: authorizationCode and user name~~ **Answered:** the backend takes the `authorizationCode` (Apple SDK on iOS, OAuth callback on Android). It needs **no user details**: auth only decides whether the user is logged in. So no provider requests or sends name, email or profile data.
10. ~~Facebook support~~ **Answered: yes.** The backend will accept `facebook` with `credentialType: id_token` (Limited Login OIDC token on Android and iOS, 6.5.6).
11. ~~Apple on Android~~ **Answered:** the standard Sign in with Apple web flow. The host supplies the Services ID and redirect URI in `authSocial { apple { … } }` from its Apple developer account.
12. ~~Social id-token nonce: required? raw or hashed?~~ **Answered:** the backend verifies the nonce in the Google / Apple / Facebook id token, and the client passes the `/challenge` nonce to the SDK **as is** (no hashing). This is what rules out using KMPAuth as-is (13.2).
13. **New — Apple on Android redirect endpoint:** the backend needs to host the HTTPS redirect URL for Apple's web flow and bounce the result (`id_token`, `authorizationCode`) into the app through an app link (6.5.4). Apple sign-in on Android waits for this; iOS doesn't.
14. **New — token audiences:** Apple's id token is issued to the bundle ID on iOS and to the Services ID on Android; Google's client IDs can also differ per platform. Confirm the backend accepts the audience for each platform.

**Still open:** 7 (exact header names), 13, 14, and re-confirming Bearer on `/logout` (3).

### 11.1 Feedback for the backend (good to have, not blocking)

| # | Suggestion | Why | If not done |
|---|---|---|---|
| G1 | Return a **distinct error code** when a session was ended by a login on another device (e.g. `AUTH_SESSION_REVOKED`), separate from the normal invalid / expired token error. | Today both cases return the same error, so the app can't tell them apart. With a distinct code the app can say "You signed in on another device" instead of a generic message, which avoids confusion and support queries. | The app shows one message for both: "Your session has ended. Please sign in again." (5.3 step 5) |
| G2 | Accept a **unique request ID** on calls that must not run twice (orders, payments). | If the connection drops or the app closes, the client can't know whether the call was processed. With an ID the server recognises a repeated call, so the app can safely send it again. | The app has to check the state first (e.g. load the order list) before it sends the call again (5.8) |

Client impact if G1 is added: small. The host adds the new code to `AuthErrorRules.sessionInvalid`, and `SessionEvent.Expired` is extended to carry the server's code so the UI can pick the message.

## 12. Pending Decisions (for us)

1. ~~iOS integration: CocoaPods or Swift Package Manager~~ **Decided: Swift package import** (6.5.3). CocoaPods is no longer an option (trunk is read-only); KMPAuth also dropped it in 3.0.
2. **Xcode linking of the Swift packages:** added by hand per enabled provider (as KMPAuth does), or automated by the plugin? Decided by the phase 5c spike.
3. **Legacy Google Sign-In fallback on Android** (devices without Credential Manager support): include it as KMPAuth does, or skip it? Decide in phase 5b.

### 12.1 Decided in the architecture review

| Topic | Decision |
|---|---|
| Connecting social to `auth` | The host passes `socialProviders = EnabledSocialProviders.all` in `AuthConfig` (6.5) |
| App start | `authState` starts as `Loading`; a network failure never logs the user out (5.3 step 9, 6.3) |
| Logout racing a refresh | Session generation check; a stale refresh result is discarded (5.3 step 8) |
| `TokenStore` writes | One atomic `replace(expectedGeneration, tokens?)` instead of `save` / `clear` (5.2, 5.3 step 8) |
| Where retries and tokens live | In our own `Sender` chain, not in `ApiClient` and not in a Ktor plugin (5.7) |
| Refresh failed | The waiting call is not retried; `AuthSender` marks the response with `canRetry = false` (5.7) |
| Session changes during a call | The call fails with `SessionExpired` and is never sent with another session's token; also after `link()` (5.3 step 8) |
| Calls still running at logout | Logout waits up to 10 seconds for calls marked `finishBeforeLogout`; off by default (5.8) |
| Calls during a logout or link | Fail with `SessionChanging`, not `SessionExpired`, because the user may still be signed in (5.8) |
| Server ends the session | Pending calls fail with `SessionExpired`; the client can't finish them (5.3 step 5, 5.8) |
| Signed out, `auth = true` | Sent without a token; a 401 is returned with no refresh (5.3 step 3) |
| App asks for a refresh | Public `ApiClient.refreshToken()`; `AuthManager.requestTokenRefresh()` calls it (5.2, 6.1) |
| Second `AuthModule.create` | Returns the same instance for the same `baseUrl` (5.3 step 10) |
| Who calls `/refresh` | Auth, through the `TokenRefresher` interface; Network only decides when (5.2, 5.3) |
| Apple on Android redirect | Backend-hosted endpoint (6.5.4, backend question 13) |
| Social errors | `Cancelled` (user backed out) and `ProviderFailed` (SDK / configuration) are separate (6.1) |
| After reinstall | Fresh start on both platforms (6.3) |
| `/providers` cache | Saved, refreshed once per launch, saved copy used on failure; guest also needs it once (6.1). Chosen so a failed `/providers` never leaves a returning user with only a guest button |
| Login options fail to load | `availableLoginMethods()` returns a `Failure` with the network or server error; the UI shows the error and a retry (6.1) |
| Returning user picks the wrong option | The module exposes `lastLoginMethod()`; the host reminds the user (6.1) |
| Swift-friendly API | Dropped; the host is Compose Multiplatform (phase 6) |

## 13. Decisions & Rejected Alternatives

Options we considered and why we didn't choose them, so the reasoning isn't lost.

### 13.1 Firebase Authentication — not used

**Why not:** the backend is **already its own authentication server**. It runs `/providers` → `/challenge` (server nonce) → `/login` / `/refresh` / `/link` / `/logout`, verifies Google and Apple id tokens itself, has its own guest accounts (`device_secret`) and account linking/merging, and **issues its own ES256-signed JWTs** with rotating refresh tokens. Firebase Auth does the same job, so adding it would mean two identity systems.

| | Firebase Auth | Current backend (chosen) |
|---|---|---|
| Social SDK work in the app | Less (Firebase handles Google / Apple / Facebook, Apple on Android) | Three thin providers |
| OTP / password | Built in | Backend must build them |
| Guest / linking | Built in | Already built in the backend |
| Backend changes | **Large**: trust Firebase tokens, rework guest, challenge and link | None |
| Vendor dependency | Locked into Firebase; phone-auth SMS is paid | Fully under our control |
| App size / SDKs | Firebase iOS SDK + a KMP wrapper | Only the provider SDKs |
| Token control | Firebase decides its token lifetimes | Full control (900 s / 30 days, rotation) |

**Possible narrow use later:** phone OTP only, if the backend team doesn't want to build SMS delivery (backend question 8). This is a backend decision.

### 13.2 KMPAuth (github.com/mirzemehdi/KMPAuth) — used as a reference, not as a dependency

KMPAuth is a well-organised KMP social-login library (Apache 2.0; Google, Apple, Facebook; Android + iOS; iOS via Kotlin's SwiftPM import, no Swift bridge). It proves our approach works, but it doesn't fit as-is. Reviewed from source (3.x, `main`).

**Option A — use KMPAuth as-is: rejected**
- **Server nonce (blocker):** our backend issues the nonce in `/challenge`. KMPAuth's Google sign-in passes no nonce on Android or iOS, and its Facebook and Apple flows **generate their own nonce**. None of them accepts one from the caller. The id token wouldn't contain our nonce, so `/login` would fail: the backend verifies it (backend question 12, answered).
- **Sign-in is launched from the UI** (`rememberFacebookSignInState`, `launch()`; even the suspend `GoogleAuthUiProvider.signIn()` is obtained from a `@Composable` function). Our host is Compose, so this alone wouldn't block it, but the host UI would have to run the sign-in and hand the token over, which breaks centralized social auth, and the libraries would pick up a Compose dependency.
- **Apple on Android** is a no-op stub; it needs their Firebase or Supabase backend module.
- **Facebook on Android** needs the host to override `onActivityResult`; ours doesn't (6.5.4).
- Doesn't fit the `authSocial { }` single switch, our naming or our module layout.
- *Would become viable for iOS social only if the backend drops the server-nonce check.*

**Option B — fork KMPAuth and modify it: rejected**
- Our changes (nonce parameter, suspend API instead of Compose state) hit the **core** of the library, so upstream merges quickly become painful. A fork that drifts gives the downsides of both approaches.
- We'd carry code we don't use: Compose UI / button helpers, Firebase and Supabase modules, desktop/web targets, their user/state models.
- Retrofitting our naming (`com.tk.*`), module layout and single switch onto their structure.
- *Would make sense only if we wanted their Compose UI, desktop/web targets or Firebase/Supabase, and the backend didn't need the server nonce.*

**Option C — contribute upstream (external nonce + suspend API): optional, not relied on.** Useful to others, but not on our timeline.

**Chosen — our own expect/actual providers, with KMPAuth as the reference**
- Fits our flow: `signIn(nonce)` called inside `login()`, server nonce passed through unchanged.
- Small: three thin providers on two platforms.
- Reuse KMPAuth's proven platform code: `swiftPMDependencies` setup, `FBSDKLoginManager` / `FBSDKLoginConfiguration` and `GIDSignIn` calls, Facebook Limited Login on Android (`LoginConfiguration`), token reading, view-controller lookup, cancel-error mapping, host setup steps.
- Taken from its structure: one Gradle module per provider, so a disabled provider is simply not a dependency (6.5.1).
- Improved on it: caller-supplied nonce, plain suspend API (no Compose), no `onActivityResult` override, no Swift-side SDK calls in the app (`AuthSocial.handleOpenUrl`), lazy Facebook init.
- **Apache 2.0 attribution:** keep their copyright header in any file with copied code, and add a `NOTICE` entry crediting KMPAuth.

### 13.3 Other alternatives considered earlier

| Alternative | Why not |
|---|---|
| Ktor's built-in `Auth { bearer {} }` plugin | No proactive gating before expiry and no clean `SessionExpired` propagation (5.3) |
| Our own Ktor plugin for tokens and retries | It would have to throw `SessionExpired` and have it converted back to an `ApiResult`, and the group and call settings would have to be attached to every request. The `Sender` chain does the same without that (5.7) |
| OkHttp `Interceptor` for headers and tokens | Android only; iOS would need a second implementation |
| App passes a `getIdToken(nonce)` callback per provider | Replaced by centralized social auth: the app passes only the provider |
| Social SDKs inside the `auth` module | Every app would ship every SDK; `auth` stays SDK-free |
| Host picks a separate artifact per social provider | The host keeps one `authSocial { }` switch. Provider modules exist internally, but the plugin adds them; the host never lists them |
| CocoaPods for the iOS SDKs | Trunk is read-only since December 2026, so new SDK versions arrive only as Swift packages (6.5.3) |
| Swift classes implementing the providers | Kotlin expect/actual can call the SDKs' Objective-C APIs directly, as KMPAuth does; no second language in the modules |
| Facebook classic login (access token) | Needs the iOS tracking prompt and a different credential shape; Limited Login gives an id token like the other providers (6.5.6) |
| Separate iOS frameworks per library | Each would carry its own Kotlin runtime; one host framework instead (6.5.3) |
| Relying on R8 / linker stripping to remove unused SDKs | Can't remove SDKs kept alive by manifest entries, keep rules or the `-ObjC` flag (6.5.1) |
| Lazy initialization alone | Delays SDK startup, but unused SDKs and their privacy manifests are still shipped (6.5.2) |
| 3 git submodules (one per module) | `auth` and `auth-social` change together; one repo keeps them in step (3) |
| Network calling `/auth/v1/refresh` itself | Ties Network to this backend's paths and payloads; the `TokenRefresher` interface keeps it reusable (5.3) |
| A Swift-friendly API layer (SKIE, `KSerializer` overloads) | The host is Compose Multiplatform; Swift never calls the libraries (phase 6) |
| Path-pattern scope matching | Paths change and patterns match by accident; group names are explicit (5.6) |
| Global singletons / DI framework inside the libraries | Hurt testability and force a DI choice on consumers (7) |
| One UseCase class per endpoint | Layers without value at this size (7) |
