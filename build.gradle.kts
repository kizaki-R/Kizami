plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

// 靜態檢查套在每一個 module 上,包含 root——新增 module 不必記得再掛一次
subprojects {
    // 整包複製進來的函式庫不套本專案的風格規則,改了反而跟上游分岔
    if (path == ":liquidglass") return@subprojects

    apply(plugin = "io.gitlab.arturbosch.detekt")
    apply(plugin = "org.jlleitschuh.gradle.ktlint")

    detekt {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.files("config/detekt/detekt.yml"))
        baseline = file("detekt-baseline.xml")
        parallel = true
    }

    ktlint {
        version.set("1.5.0")
        android.set(true)
        // 產生的程式碼(Room / Compose)不該被風格規則管
        filter {
            exclude { it.file.path.contains("/build/") }
            // Gradle DSL 交回人手排版:ktlint 會把 `libs.versions.x.get().toInt()`
            // 拆成四行,在建置檔上是純粹的負面效果
            exclude { it.file.name.endsWith(".gradle.kts") }
        }
    }
}
