package com.mobimarkt.mobile

import androidx.compose.ui.window.ComposeUIViewController
import platform.Foundation.NSURL
import platform.UIKit.UIApplication

fun MainViewController(origin: String) = ComposeUIViewController {
    MobimarktApp(origin, "iOS") { url ->
        val uri = NSURL.URLWithString(url)
        if (uri?.scheme == "https") UIApplication.sharedApplication.openURL(uri, options = emptyMap<Any?, Any>(), completionHandler = null)
    }
}
