pluginManagement {
    includeBuild("build-logic")

    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}

rootProject.name = "sumak-platform"

include(
    ":libs:sumak-logging",
    ":libs:sumak-observability",
    ":libs:sumak-resilience",
    ":services:identity-svc",
    ":services:config-svc",
    ":services:citizen-profile-svc",
    ":services:notification-svc",
    ":platform:api-gateway",
    ":platform:bff-admin",
)
