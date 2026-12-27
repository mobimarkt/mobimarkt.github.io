package com.mobimarkt.contracts

/** Draft destinations. A matching extension alone never authorizes a release. */
fun StoreInfo.formats() = when (id) {
    "GOOGLE_PLAY", "SAMSUNG_GALAXY", "HUAWEI_APPGALLERY" -> listOf("AAB", "APK")
    "APPLE_APP_STORE" -> listOf("IPA")
    else -> listOf("APK")
}

fun StoreInfo.releaseChannels() = when (id) {
    "GOOGLE_PLAY" -> listOf("internal", "closed", "open", "production")
    "APPLE_APP_STORE" -> listOf("internal", "external", "production")
    else -> listOf("beta", "production")
}
