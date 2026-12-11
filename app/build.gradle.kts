plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// 簽章資料只從環境變數讀,不進版控。缺任何一項就輸出未簽章的 APK(CI、全新 clone)
val keystorePath: String? = System.getenv("KIZAMI_KEYSTORE_PATH")
val keystorePassword: String? = System.getenv("KIZAMI_KEYSTORE_PASSWORD")
val signingAlias: String? = System.getenv("KIZAMI_KEY_ALIAS")
val signingKeyPassword: String? = System.getenv("KIZAMI_KEY_PASSWORD")
val canSign = listOf(keystorePath, keystorePassword, signingAlias, signingKeyPassword)
    .all { !it.isNullOrBlank() }

android {
    namespace = "com.kizakiworks.kizami"
    compileSdk = libs.versions.compileSdk.get().toInt()
    buildToolsVersion = libs.versions.buildTools.get()

    defaultConfig {
        // 這是 app 在系統與 Google 眼中的身分,跟 Kotlin 套件名是兩回事。
        // ⚠ 改這一行等於換一支 app:手機上要重裝、資料歸零,OAuth 用戶端也要重新註冊
        applicationId = "com.kizakiworks.kizami"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0.0"
        resourceConfigurations += listOf("en", "zh-rTW")
    }

    signingConfigs {
        if (canSign) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = signingAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":core:oauth"))
    implementation(project(":connector:api"))
    implementation(project(":connector:manual"))
    implementation(project(":connector:claude"))
    implementation(project(":connector:grok"))
    implementation(project(":connector:opencodego"))
    implementation(project(":connector:codex"))
    implementation(project(":connector:gemini"))
    implementation(project(":feature:dashboard"))
    implementation(project(":feature:cost"))
    implementation(project(":feature:detail"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:onboarding"))
    implementation(project(":sync"))
    implementation(project(":widget"))
    implementation(project(":liquidglass"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.haze)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
