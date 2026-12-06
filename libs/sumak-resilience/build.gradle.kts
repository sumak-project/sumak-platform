plugins {
    id("sumak.java-conventions")
    `java-library`
}

description = "Shared resilience policies: circuit breaker, timeout, idempotent retry (SCRUM-214)"

dependencies {
    api("org.slf4j:slf4j-api:2.0.17")
    // Telemetry goes through the shared OpenTelemetry standard only (ADR-0008).
    api(project(":libs:sumak-observability"))
    api("io.opentelemetry:opentelemetry-api")
    // Technical library exempt from the project-dependency rule; reuses the log sanitizer.
    implementation(project(":libs:sumak-logging"))

    testImplementation(platform("org.junit:junit-bom:6.0.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    testImplementation(testFixtures(project(":libs:sumak-logging")))
    testImplementation(testFixtures(project(":libs:sumak-observability")))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

spotless {
    java {
        target("src/**/*.java")
    }
}
