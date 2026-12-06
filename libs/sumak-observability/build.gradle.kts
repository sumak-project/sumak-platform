plugins {
    id("sumak.java-conventions")
    `java-library`
    `java-test-fixtures`
}

description = "Shared OpenTelemetry observability standard, OTLP to a Collector only (SCRUM-191, ADR-0008)"

dependencies {
    api("org.slf4j:slf4j-api:2.0.17")
    // Same OpenTelemetry release line as the Spring Boot dependency management used by identity-svc.
    api(platform("io.opentelemetry:opentelemetry-bom:1.68.0"))
    api("io.opentelemetry:opentelemetry-api")
    implementation("io.opentelemetry:opentelemetry-sdk")
    // OTLP only; no vendor backend SDK (X-Ray, CloudWatch, Loki, Grafana) is ever added here.
    implementation("io.opentelemetry:opentelemetry-exporter-otlp")
    // Technical library exempt from the project-dependency rule; reuses the sanitizer and MDC keys.
    implementation(project(":libs:sumak-logging"))

    // Reusable ArchUnit rules published to services as test fixtures.
    testFixturesApi("com.tngtech.archunit:archunit:1.3.0")

    testImplementation(platform("org.junit:junit-bom:6.0.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    testImplementation(testFixtures(project(":libs:sumak-logging")))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

spotless {
    java {
        target("src/**/*.java")
    }
}
