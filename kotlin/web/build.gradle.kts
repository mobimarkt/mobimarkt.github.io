plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
}

// Only the static build opts out of Ktor. Relative assets also work in forks and subdirectories.
tasks.register<Sync>("pagesDistribution") {
    val console = providers.environmentVariable("SHIPONCE_CONSOLE_ORIGIN").orElse("").get().trimEnd('/')
    val siteKey = providers.environmentVariable("TURNSTILE_SITE_KEY").orElse("").get()
    inputs.property("consoleOrigin", console)
    inputs.property("siteKey", siteKey)
    // Refuse to put a private verification key or a Cloudflare test key in a public artifact.
    val accounts = console.isNotEmpty()
    require(siteKey.isEmpty() || Regex("0x[a-zA-Z0-9_-]{22}").matches(siteKey)) {
        "TURNSTILE_SITE_KEY must be a public production widget key."
    }
    require(!accounts || (Regex("""https://[a-zA-Z0-9.-]+(?::[0-9]{1,5})?""").matches(console) && siteKey.isNotEmpty())) {
        "Configure a valid HTTPS console origin and Turnstile site key together."
    }
    val auth = if (accounts) """ data-console="$console" data-sitekey="$siteKey"""" else ""
    val policy = if (accounts) "script-src 'self' https://challenges.cloudflare.com; frame-src https://challenges.cloudflare.com; connect-src 'self'; form-action $console/auth/start"
        else "connect-src 'none'; form-action 'none'"
    dependsOn("jsBrowserDistribution")
    from(layout.buildDirectory.dir("dist/js/productionExecutable")) {
        include("index.html", "platform.css", "shiponce.js", "favicon.ico", "brand/**")
        filteringCharset = "UTF-8"
        filesMatching("index.html") {
            filter { line: String ->
                line.replace("""<base href="/">""", """<base href="./" data-pages="true"$auth>
  <link rel="canonical" href="https://shiponce.github.io/">
  <meta http-equiv="Content-Security-Policy" content="default-src 'self'; $policy; object-src 'none'; base-uri 'self'">""")
            }
        }
    }
    into(layout.buildDirectory.dir("pages"))
}
kotlin {
    js {
        browser {
            commonWebpackConfig { outputFileName = "shiponce.js" }
        }
        binaries.executable()
    }
    sourceSets.jsMain.dependencies {
        implementation(project(":contracts"))
        implementation("org.jetbrains.compose.html:html-core:1.12.1")
        implementation("org.jetbrains.compose.runtime:runtime:1.12.1")
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
        implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    }
}
