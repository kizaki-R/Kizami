plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.kizakiworks.kizami.core.googleauth"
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
    implementation(project(":core:model"))
    api(project(":connector:api"))
    api(libs.play.services.auth)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
