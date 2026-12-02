pluginManagement {
    resolutionStrategy {
        eachPlugin {
            requested.version?.let { version ->
                when (requested.id.id) {
                    "com.android.library" -> useModule("com.android.tools.build:gradle:$version")
                    "org.jetbrains.kotlin.jvm" -> useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:$version")
                }
            }
        }
    }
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

rootProject.name = "Harbor"
include(
    ":app",
    ":core:model", ":core:design", ":core:network", ":core:storage", ":core:chart-native",
    ":feature:market", ":feature:community", ":feature:trade", ":feature:account", ":feature:devtools",
)
