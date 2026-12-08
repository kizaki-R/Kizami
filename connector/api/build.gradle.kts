plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.kizakiworks.kizami.connector.api"
    compileSdk =
        libs.versions.compileSdk
            .get()
            .toInt()

    defaultConfig {
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:model"))
    // StateFlow 出現在公開簽章(DiagnosticsSource),下游模組不該各自補這條
    api(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
