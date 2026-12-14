plugins {
    id("sumak.java-conventions")
    `java-library`
}

description = "Shared technical messaging: outbox relay, outbox table, Kafka publish and consume (SCRUM-321)"

dependencies {
    api(platform("org.springframework.boot:spring-boot-dependencies:4.2.0"))
    api("org.slf4j:slf4j-api")
    // Kafka client, JDBC template and lifecycle are part of the public signatures.
    api("org.apache.kafka:kafka-clients")
    api("org.springframework:spring-context")
    api("org.springframework:spring-jdbc")
    // Telemetry goes through the shared OpenTelemetry standard only (ADR-0008).
    api(project(":libs:sumak-observability"))
    api("io.opentelemetry:opentelemetry-api")
    implementation(project(":libs:sumak-logging"))
    implementation("tools.jackson.core:jackson-databind")
    constraints {
        // Patched transitive compression libraries of kafka-clients (HIGH CVEs)
        implementation("at.yawk.lz4:lz4-java:1.11.4")
        implementation("org.xerial.snappy:snappy-java:1.1.10.9")
    }

    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core")
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    testImplementation(testFixtures(project(":libs:sumak-logging")))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("org.postgresql:postgresql")
    testImplementation("org.testcontainers:junit-jupiter:1.21.4")
    testImplementation("org.testcontainers:postgresql:1.21.4")
}

spotless {
    java {
        target("src/**/*.java")
    }
}
