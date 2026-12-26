plugins {
    id("com.android.application")
    kotlin("plugin.compose")
}
android {
    namespace = "com.shiponce.android"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.shiponce.android"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("shiponceBuildNumber").orElse("1").get().toInt().also { require(it > 0) }
        versionName = providers.gradleProperty("shiponceVersion").orElse("0.2.0").get()
    }
    val origin = providers.gradleProperty("shiponceOrigin")
        .orElse(providers.environmentVariable("SHIPONCE_API_ORIGIN")).orElse("").get()
    require(origin.isEmpty() || origin.matches(Regex("https://[A-Za-z0-9.-]+(:[0-9]{1,5})?|http://10\\.0\\.2\\.2:[0-9]{1,5}"))) { "Use an HTTPS origin or the Android emulator debug origin" }
    buildFeatures { buildConfig = true }
    val releaseOrigin = origin.takeIf { it.startsWith("https://") }.orEmpty()
    defaultConfig { buildConfigField("String", "SHIPONCE_API_ORIGIN", "\"$releaseOrigin\"") }
    buildTypes.getByName("debug") { buildConfigField("String", "SHIPONCE_API_ORIGIN", "\"$origin\"") }
    val uploadKeystore = providers.environmentVariable("SHIPONCE_ANDROID_UPLOAD_KEYSTORE").orNull
    if (!uploadKeystore.isNullOrBlank()) {
        val releaseSigning = signingConfigs.create("shiponceUpload") {
            storeFile = file(uploadKeystore)
            storePassword = providers.environmentVariable("SHIPONCE_ANDROID_UPLOAD_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("SHIPONCE_ANDROID_UPLOAD_ALIAS").get()
            keyPassword = providers.environmentVariable("SHIPONCE_ANDROID_UPLOAD_KEY_PASSWORD").get()
            require(storeFile?.isFile == true) { "The ShipOnce upload keystore path does not exist" }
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
