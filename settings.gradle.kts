pluginManagement {
    repositories {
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
        google()
        mavenCentral()
    }
}

rootProject.name = "zmail"

include(":app")
include(":core:model")
include(":core:designsystem")
include(":core:otp")
include(":core:network")
include(":core:security")
include(":core:protocol-imap")
include(":core:protocol-smtp")
include(":core:protocol-graph")
include(":core:backup")
include(":core:storage")
include(":core:sync")
include(":feature:inbox")
include(":feature:reader")
include(":feature:composer")
include(":feature:accounts")
include(":feature:maintenance")
include(":feature:settings")
