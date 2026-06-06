pluginManagement {
    repositories {
        maven("https://chaquo.com/maven")
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://chaquo.com/maven")
        google()
        mavenCentral()
    }
}

rootProject.name = "Hawkeye"
include(":app")
