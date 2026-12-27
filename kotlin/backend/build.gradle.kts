plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}
kotlin { jvmToolchain(21) }
application { mainClass.set("com.mobimarkt.backend.MainKt") }
dependencies {
    implementation(project(":contracts"))
    implementation("io.ktor:ktor-server-netty:3.5.2")
    implementation("io.ktor:ktor-server-content-negotiation:3.5.2")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.5.2")
    implementation("org.postgresql:postgresql:42.7.11")
    implementation("com.zaxxer:HikariCP:7.0.2")
    implementation("org.slf4j:slf4j-simple:2.0.17")
    implementation("com.nimbusds:nimbus-jose-jwt:10.11.1")
    implementation("software.amazon.awssdk:s3:2.61.2")
    implementation("software.amazon.awssdk:kms:2.61.2")
    testImplementation(kotlin("test-junit"))
    testImplementation("io.ktor:ktor-server-test-host:3.5.2")
    testImplementation("com.microsoft.playwright:playwright:1.66.0")
}

// The headless suites read the compiled web distribution at runtime.
tasks.test {
    mustRunAfter(":web:pagesDistribution", ":web:jsBrowserDistribution")
    inputs.files(fileTree("../web/build/pages"))
    inputs.files(fileTree("../web/build/dist/js/productionExecutable"))
    inputs.file("../../deploy/identity/mobimarkt-realm.json")
}
