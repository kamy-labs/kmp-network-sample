package com.tk.network.sample

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.tk.auth.AuthError
import com.tk.auth.AuthManager
import com.tk.auth.AuthResult
import com.tk.auth.AuthState
import com.tk.auth.LoginMethod
import com.tk.auth.SessionEvent
import com.tk.network.ApiError
import kotlinx.coroutines.launch

/** Guest login, logout and account deletion with kmp-auth. */
@Composable
internal fun AuthDemo() {
    val manager = authManager
    if (manager == null) {
        Text("Add qa.baseUrl and qa.key to local.properties to try the login")
    } else {
        AuthDemo(manager)
    }
}

@Composable
private fun AuthDemo(manager: AuthManager) {
    val scope = rememberCoroutineScope()
    val state by manager.authState.collectAsState()
    var message by remember { mutableStateOf("") }
    var lastEvent by remember { mutableStateOf("none") }
    var isBusy by remember { mutableStateOf(false) }

    LaunchedEffect(manager) {
        manager.sessionEvents.collect { event ->
            lastEvent = when (event) {
                SessionEvent.Expired -> "session expired"
                SessionEvent.LoggedOut -> "logged out"
            }
        }
    }

    fun run(name: String, action: suspend () -> AuthResult<*>) {
        isBusy = true
        message = "$name..."
        scope.launch {
            try {
                message = "$name: " + action().describe()
            } finally {
                isBusy = false
            }
        }
    }

    val isSignedIn = state is AuthState.SignedIn
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("kmp-auth: " + state.describe())
        Button(
            onClick = { run("Guest login") { manager.login(LoginMethod.Guest) } },
            enabled = !isBusy && state == AuthState.SignedOut,
        ) { Text("Guest login") }
        Button(
            onClick = { run("Logout") { manager.logout() } },
            enabled = !isBusy && isSignedIn,
        ) { Text("Logout") }
        Button(
            onClick = { run("Delete account") { manager.deleteAccount() } },
            enabled = !isBusy && isSignedIn,
        ) { Text("Delete account") }
        Text(message)
        Text("Last session event: $lastEvent")
    }
}

private fun AuthState.describe(): String = when (this) {
    AuthState.Loading -> "loading"
    AuthState.SignedOut -> "signed out"
    is AuthState.SignedIn -> "signed in"
}

private fun AuthResult<*>.describe(): String = when (this) {
    is AuthResult.Success -> "done"
    is AuthResult.Failure -> when (val error = error) {
        is AuthError.Api -> error.error.describe()
        is AuthError.StorageFailed -> "Secure storage can't be used right now"
        AuthError.ChallengeExpired -> "The login took too long, try again"
        is AuthError.ProviderNotSupported -> "The server doesn't allow ${error.provider} login here"
        else -> "Failed: $error"
    }
}

private fun ApiError.describe(): String = when (this) {
    is ApiError.Http -> "HTTP error $status $code"
    is ApiError.Network -> "No connection"
    is ApiError.Serialization -> "Unexpected response format"
    ApiError.SessionExpired -> "Session expired"
    ApiError.SessionChanging -> "Session is changing, try again"
}
