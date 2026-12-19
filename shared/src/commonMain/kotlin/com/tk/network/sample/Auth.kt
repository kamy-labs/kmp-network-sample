package com.tk.network.sample

import com.tk.auth.AuthManager
import com.tk.auth.AuthModule
import com.tk.auth.ClientInfo
import com.tk.auth.PlatformContext
import com.tk.auth.authConfig

/** Null if local.properties has no QA server, and in previews, where [startAuth] is not called. */
internal var authManager: AuthManager? = null
    private set

/** Called once by each platform when the app starts, before the UI. */
internal fun startAuth(platformContext: PlatformContext, clientInfo: ClientInfo) {
    if (QaConfig.BASE_URL.isEmpty() || QaConfig.KEY.isEmpty()) return
    authManager = AuthModule.create(
        authConfig {
            baseUrl = QaConfig.BASE_URL
            this.clientInfo = clientInfo
            defaultHeaders = mapOf("X-QA-Key" to QaConfig.KEY)
            enableLogging = true // URLs and headers only. Use it in debug builds only in a real app.
        },
        platformContext,
    )
}
