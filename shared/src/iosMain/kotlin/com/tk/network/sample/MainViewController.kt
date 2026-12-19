package com.tk.network.sample

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController {
    startAuth()
    return ComposeUIViewController { App() }
}
