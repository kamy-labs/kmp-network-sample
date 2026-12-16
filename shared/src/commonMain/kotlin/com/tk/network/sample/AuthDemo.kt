package com.tk.network.sample

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.tk.network.ApiError
import com.tk.network.ApiResult
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private var expiredEvents by mutableStateOf(0)

private val session by lazy {
    DemoSession(QaConfig.BASE_URL, QaConfig.KEY, onSessionExpired = { expiredEvents++ })
}

/** Tries the token refresh against the QA server. */
@Composable
internal fun AuthDemo() {
    if (QaConfig.BASE_URL.isEmpty() || QaConfig.KEY.isEmpty()) {
        Text("Add qa.baseUrl and qa.key to local.properties to try the login")
        return
    }
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("Not signed in") }

    fun run(action: suspend () -> String) {
        message = "Loading..."
        scope.launch { message = action() + "\nRefresh calls so far: ${session.refreshCalls}" }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Button(onClick = { run { "Login: " + session.loginAsGuest().describe() } }) { Text("Guest login") }
        Button(
            onClick = {
                run {
                    session.expireAccessToken()
                    fiveCalls()
                }
            },
        ) { Text("Expire token, then 5 calls") }
        Button(onClick = { run { "Refresh: " + session.refreshNow().describe() } }) { Text("Refresh now") }
        Button(
            onClick = {
                run {
                    session.breakRefreshToken()
                    fiveCalls()
                }
            },
        ) { Text("Break refresh token, then 5 calls") }
        Button(
            onClick = {
                run {
                    val login = session.loginAsGuest()
                    if (login is ApiResult.Success) {
                        session.breakAccessToken()
                        "Delete: " + session.deleteAccount().describe()
                    } else {
                        "Login: " + login.describe()
                    }
                }
            },
        ) { Text("New login, break access token, delete guest") }
        Text(message)
        Text("Session expired events: $expiredEvents")
    }
}

/** Five calls at the same time, for example "5 x HTTP 200". */
private suspend fun fiveCalls(): String = coroutineScope {
    List(5) { async { session.call().describe() } }.awaitAll()
        .groupingBy { it }.eachCount()
        .entries.joinToString("\n") { "${it.value} x ${it.key}" }
}

private fun ApiResult<Unit>.describe(): String = when (this) {
    is ApiResult.Success -> "HTTP $status"
    is ApiResult.Failure -> when (val error = error) {
        is ApiError.Http -> "HTTP error ${error.status} ${error.code}"
        is ApiError.Network -> "No connection"
        is ApiError.Serialization -> "Unexpected response format"
        ApiError.SessionExpired -> "Session expired"
        ApiError.SessionChanging -> "Session is changing, try again"
    }
}
