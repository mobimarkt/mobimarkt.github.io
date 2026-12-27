plugins {
    id("com.android.application")
    kotlin("plugin.compose")
}
android {
    namespace = "com.mobimarkt.android"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.mobimarkt.android"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("mobimarktBuildNumber").orElse("1").get().toInt().also { require(it > 0) }
        versionName = providers.gradleProperty("mobimarktVersion").orElse("0.2.0").get()
    }
    val origin = providers.gradleProperty("mobimarktOrigin")
        .orElse(providers.environmentVariable("MOBIMARKT_API_ORIGIN")).orElse("").get()
    require(origin.isEmpty() || origin.matches(Regex("https://[A-Za-z0-9.-]+(:[0-9]{1,5})?|http://10\\.0\\.2\\.2:[0-9]{1,5}"))) { "Use an HTTPS origin or the Android emulator debug origin" }
    buildFeatures { buildConfig = true }
    val releaseOrigin = origin.takeIf { it.startsWith("https://") }.orEmpty()
    defaultConfig { buildConfigField("String", "MOBIMARKT_API_ORIGIN", "\"$releaseOrigin\"") }
    buildTypes.getByName("debug") { buildConfigField("String", "MOBIMARKT_API_ORIGIN", "\"$origin\"") }
    val uploadKeystore = providers.environmentVariable("MOBIMARKT_ANDROID_UPLOAD_KEYSTORE").orNull
    if (!uploadKeystore.isNullOrBlank()) {
        val releaseSigning = signingConfigs.create("mobimarktUpload") {
            storeFile = file(uploadKeystore)
            storePassword = providers.environmentVariable("MOBIMARKT_ANDROID_UPLOAD_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("MOBIMARKT_ANDROID_UPLOAD_ALIAS").get()
            keyPassword = providers.environmentVariable("MOBIMARKT_ANDROID_UPLOAD_KEY_PASSWORD").get()
            require(storeFile?.isFile == true) { "The Mobimarkt upload keystore path does not exist" }
        }
        buildTypes.getByName("release") { signingConfig = releaseSigning }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
dependencies {
    implementation(project(":mobile"))
    implementation("androidx.activity:activity-compose:1.8.2")
}
