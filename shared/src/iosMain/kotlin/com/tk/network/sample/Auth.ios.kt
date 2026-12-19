package com.tk.network.sample

import com.tk.auth.ClientInfo
import com.tk.auth.PlatformContext
import platform.Foundation.NSBundle

internal fun startAuth() {
    val appVersion = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String
    startAuth(PlatformContext(), ClientInfo(platform = "ios", appVersion = appVersion ?: "unknown"))
}
