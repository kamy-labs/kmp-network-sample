package com.tk.network.sample

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform
