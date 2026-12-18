pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories {
        maven { url = uri("$rootDir/libs/maven") }
        google(); mavenCentral()
    }
}
rootProject.name = "PeaceNative"
include(":app")
include(":overscroll_core")
