pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "shiponce-kotlin"
include(":contracts", ":backend", ":web", ":tools")
if (!providers.gradleProperty("serverOnly").isPresent) include(":mobile", ":androidApp")
