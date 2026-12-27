plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
}

// Only the static build opts out of Ktor. Relative assets also work in forks and subdirectories.
tasks.register<Sync>("pagesDistribution") {
    val console = providers.environmentVariable("MOBIMARKT_CONSOLE_ORIGIN").orElse("").get().trimEnd('/')
    inputs.property("consoleOrigin", console)
    val accounts = console.isNotEmpty()
    require(!accounts || Regex("""https://[a-zA-Z0-9.-]+(?::[0-9]{1,5})?""").matches(console)) {
        "Configure an HTTPS console origin without a path."
    }
    val auth = if (accounts) """ data-console="$console"""" else ""
    val target = if (accounts) "$console/auth/start" else "'none'"
    dependsOn("jsBrowserDistribution")
    from(layout.buildDirectory.dir("dist/js/productionExecutable")) {
        include("index.html", "platform.css", "mobimarkt.js", "favicon.ico", "brand/**")
        filteringCharset = "UTF-8"
        filesMatching("index.html") {
            filter { line: String ->
                line.replace("""<base href="/">""", """<base href="./" data-pages="true"$auth>
  <link rel="canonical" href="https://mobimarkt.github.io/">
  <meta http-equiv="Content-Security-Policy" content="default-src 'self'; connect-src 'none'; frame-src 'none'; form-action $target; object-src 'none'; base-uri 'self'">""")
            }
        }
    }
    into(layout.buildDirectory.dir("pages"))
}
kotlin {
    js {
        browser {
            commonWebpackConfig { outputFileName = "mobimarkt.js" }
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
