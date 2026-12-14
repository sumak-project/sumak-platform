plugins {
    base
    id("sumak.java-conventions") apply false
    alias(libs.plugins.sonarqube)
}

allprojects {
    group = "ec.gob.sumak"
    version = "0.1.0-SNAPSHOT"
}

subprojects {
    apply(plugin = "sumak.java-conventions")

    rootProject.tasks.named("check") {
        dependsOn(tasks.named("check"))
    }
}

// SonarQube analysis. The server URL and token come from SONAR_HOST_URL and SONAR_TOKEN only.
// Java modules are picked up from their source sets; the entries below add Python and TS/JS.
val sonarScriptSources =
    listOf(
        "apps",
        "config/quality-gates",
        "contracts/catalog/api-migration",
        "contracts/executable/tools",
        "infra/accounts/sync_accounts.py",
        "integration/n8n/scripts",
        "scripts",
    )
val sonarScriptTests =
    listOf("apps", "contracts/executable/tests", "integration/n8n/tests", "tests")
val sonarTestPatterns =
    listOf(
        "**/*.test.*",
        "**/src/test/**",
        "tests/**",
        "contracts/executable/tests/**",
        "integration/n8n/tests/**",
    )

sonar {
    properties {
        property("sonar.projectKey", "sumak-project_sumak-platform_f0c35929-df72-4cbf-b4ee-60e688bf5d7b")
        property("sonar.projectName", "sumak-platform")
        property("sonar.sources", sonarScriptSources)
        property("sonar.tests", sonarScriptTests)
        property("sonar.test.inclusions", sonarTestPatterns)
        property(
            "sonar.exclusions",
            listOf(
                "**/node_modules/**",
                "**/build/**",
                "**/dist/**",
                "**/coverage/**",
                "**/.expo/**",
                "**/*.test.*",
                "apps/admin-web/src/test/**",
            ),
        )
        property("sonar.python.version", "3.13")
        property("sonar.python.coverage.reportPaths", "build/coverage/python.xml")
        property(
            "sonar.javascript.lcov.reportPaths",
            listOf("admin-web", "admin-desktop", "mobile").map { "apps/$it/coverage/lcov.info" },
        )
    }
}
