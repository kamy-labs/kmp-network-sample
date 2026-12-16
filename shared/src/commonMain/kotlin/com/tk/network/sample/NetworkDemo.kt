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
import com.tk.network.ApiClient
import com.tk.network.ApiError
import com.tk.network.ApiResult
import com.tk.network.networkConfig
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
internal data class DemoUser(val id: Int, val name: String, val email: String)

private val demoClient = ApiClient(
    networkConfig {
        baseUrl = "https://jsonplaceholder.typicode.com"
        enableLogging = true
    },
)

@Composable
internal fun NetworkDemo() {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("No call made yet") }

    fun load(path: String) {
        message = "Loading..."
        scope.launch { message = demoClient.get<DemoUser>(path).describe() }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Button(onClick = { load("/users/1") }) { Text("Load user") }
        Button(onClick = { load("/users/9999") }) { Text("Load missing user") }
        Text(message)
    }
}

private fun ApiResult<DemoUser>.describe(): String = when (this) {
    is ApiResult.Success -> "HTTP $status: ${data.name}, ${data.email}"
    is ApiResult.Failure -> when (val error = error) {
        is ApiError.Http -> "HTTP error ${error.status}"
        is ApiError.Network -> "No connection after ${error.attempts} tries"
        is ApiError.Serialization -> "Unexpected response format"
        ApiError.SessionExpired -> "Session expired"
    }
}