plugins {
    kotlin("jvm")
    application
}
kotlin { jvmToolchain(21) }
application { mainClass.set("com.mobimarkt.tools.MainKt") }
dependencies {
    implementation(project(":contracts"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("com.nimbusds:nimbus-jose-jwt:10.11.1")
    testImplementation(kotlin("test-junit"))
}
