pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Gauge"

include(":app")
include(":liquidglass")

include(":core:model")
include(":core:designsystem")
include(":core:network")
include(":core:security")
include(":core:datastore")
include(":core:database")
include(":core:oauth")
include(":core:webfetch")
include(":core:googleauth")
include(":core:data")

include(":connector:api")
include(":connector:manual")
include(":connector:claude")
include(":connector:grok")
include(":connector:codex")
include(":connector:gemini")

include(":feature:dashboard")
include(":feature:cost")
include(":feature:detail")
include(":feature:settings")
include(":feature:onboarding")

include(":sync")
include(":widget")
