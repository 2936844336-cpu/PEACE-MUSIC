plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}
android {
    namespace = "com.peace.nativeapp"
    // 本地 SDK 提供的是 Android 17 / API 37 base 平台，目录为 android-37.0（minor=0）
    // AGP 9.x 必须用新 DSL 显式声明 minorApiLevel，否则会回落到 36 触发依赖要求 37 的报错
    compileSdk {
        version = release(37) {
            minorApiLevel = 0
        }
    }
    defaultConfig {
        applicationId = "com.tencent.qqmusic"
        minSdk = 26
        targetSdk = 35
        versionCode = 464
        versionName = "4.0.5"
        // 应用名走占位符：原版=PEACE MUSIC，共存版=PEACE MUSIC (共存版)
        manifestPlaceholders["appLabel"] = "Peace Music"
    }
    // 共存版：改包名后缀，可与原版同时安装、互不覆盖
    flavorDimensions += "edition"
    productFlavors {
        create("normal") {
            dimension = "edition"
        }
        create("coexist") {
            dimension = "edition"
            // 共存版用 peace 包名，与原版 com.tencent.qqmusic 不同 → 可同时安装
            applicationId = "com.peace.nativeapp"
            manifestPlaceholders["appLabel"] = "Peace Music 共存版"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    // MSS 人声分离模型必须未压缩打包，TFLite Interpreter 才能 openFd 直接读取
    androidResources { noCompress += listOf("tflite") }
    kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
    packaging { resources { excludes += "/META-INF/*" } }
}
dependencies {
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.ui:ui:1.13.0")
    implementation("androidx.compose.foundation:foundation:1.13.0")
    implementation("androidx.compose.animation:animation:1.13.0")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.material:material-icons-core:1.6.8")
    implementation("androidx.compose.material:material-icons-extended:1.6.8")
    implementation("androidx.compose.ui:ui-tooling-preview:1.13.0")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.media3:media3-exoplayer:1.7.0")
    implementation("androidx.media3:media3-session:1.7.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.1")
    implementation("com.google.zxing:core:3.5.3")

    // 逐字歌词库（私有补丁版，libs/maven）
    implementation("com.mocharealm.accompanist:lyrics-ui:2.0.0-rc.2-patched28")
    implementation("com.mocharealm.accompanist:lyrics-core-jvm:0.5.0")

    // com.kyant.shapes：源码 Lens.kt/HighlightStyle.kt 用 1.0.0 的 cornerRadii 旧签名（1.2.x 已改名，不兼容）
    implementation("io.github.kyant0:shapes:1.0.0")

    // 酷狗本机 so：MMKV 凭证 + Gson 解析
    implementation("com.tencent:mmkv-static:1.3.5")
    implementation("com.google.code.gson:gson:2.10.1")

    // 人声分离实时推理（TFLite 解释器 + 硬件加速），对齐 SP Sonify v0.3.0
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
    implementation("org.tensorflow:tensorflow-lite-api:2.16.1")
    implementation("org.tensorflow:tensorflow-lite-gpu:2.16.1")
    implementation("org.tensorflow:tensorflow-lite-gpu-api:2.16.1")

    // 注意：OverScroll.kt 已直接放在 app/src 源码树内，不能再依赖 :overscroll_core 模块，
    // 否则 com.cormor.overscroll.core 下的类会被打包两次导致 mergeDexRelease 重复类错误。
    // cloud-lyric-engine 完整歌词引擎（QQ音乐 + LRCLIB 双源）
    implementation("io.github.proify.lyricon.lyric:model:0.1.85")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

}
