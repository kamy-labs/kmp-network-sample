package com.tk.network.sample

import android.content.Context
import com.tk.auth.ClientInfo
import com.tk.auth.PlatformContext

/** Call it from `Application.onCreate`. */
fun startAuth(context: Context) {
    val appVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName
    startAuth(PlatformContext(context), ClientInfo(platform = "android", appVersion = appVersion ?: "unknown"))
}
