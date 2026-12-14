pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories {
        // Sonify 同款补丁版逐字歌词库（质感/HDR/流畅渲染核心）
        maven { url = uri("$rootDir/libs/maven") }
        google(); mavenCentral()
    }
}
rootProject.name = "PeaceNative"
include(":app")
