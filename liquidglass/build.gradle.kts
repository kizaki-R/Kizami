// 底欄用的 LiquidGlassTabBar-Android 0.2.0(github.com/kizaki-R)原樣複製進來。
// 要改手感請改 app 端傳進去的 style,不要改這裡的原始碼——之後才能整包換新版。
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.kizaki_r.liquidglass"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.ui)
    api(libs.backdrop)
    implementation(libs.backdrop.shapes)
}
