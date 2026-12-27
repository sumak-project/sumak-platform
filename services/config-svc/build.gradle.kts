plugins {
    id("sumak.java-conventions")
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.6"
    id("com.google.protobuf") version "0.10.1"
}

description = "Versioned configuration and effective policy rule service"

dependencies {
    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // Metrics: Micrometer exported over OTLP to the Collector only (ADR-0008); no Prometheus or vendor registry.
    runtimeOnly("io.micrometer:micrometer-registry-otlp")
    runtimeOnly("org.springframework.boot:spring-boot-opentelemetry")
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    // gRPC and Protobuf versions come from the Spring Boot dependency management.
    implementation("io.grpc:grpc-netty-shaded")
    implementation("io.grpc:grpc-protobuf")
    implementation("io.grpc:grpc-stub")
    implementation("io.grpc:grpc-services")
    implementation("com.google.protobuf:protobuf-java")
    implementation("org.apache.kafka:kafka-clients")
    // Structured JSON logging standard (SCRUM-184); applied to this service in SCRUM-186.
    implementation(project(":libs:sumak-logging"))
    // Shared gRPC server, credential check and TLS pinning (SCRUM-321).
    implementation(project(":libs:sumak-service-support"))
    // Shared outbox relay and Kafka plumbing (SCRUM-321).
    implementation(project(":libs:sumak-messaging"))
    // OpenTelemetry standard, OTLP only (SCRUM-192, ADR-0008).
    implementation(project(":libs:sumak-observability"))
    // Timeout, circuit breaker and idempotent-only retry for outbound calls (SCRUM-355, ADR-0003).
    implementation(project(":libs:sumak-resilience"))
    constraints {
        // Patched transitive Kafka compression libraries (CVE-2026-106451, CVE-2026-108106, CVE-2026-93451)
        implementation("at.yawk.lz4:lz4-java:1.11.4")
        implementation("org.xerial.snappy:snappy-java:1.1.10.9")
        // Patched transitive gRPC Guava (CVE-2026-102554)
        implementation("com.google.guava:guava:33.7.2-jre")
    }

    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
    testImplementation("io.grpc:grpc-inprocess")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.assertj:assertj-core")
    testImplementation(testFixtures(project(":libs:sumak-logging")))
    testImplementation(testFixtures(project(":libs:sumak-service-support")))
    testImplementation(testFixtures(project(":libs:sumak-observability")))
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")

    // Integration gate: PostgreSQL Testcontainers + Flyway migration validation (requires Docker at runtime)
    testImplementation("org.testcontainers:testcontainers:1.21.4")
    testImplementation("org.testcontainers:junit-jupiter:1.21.4")
    testImplementation("org.testcontainers:postgresql:1.21.4")
    testImplementation("org.testcontainers:kafka:1.21.4")
}

// Stubs are generated from the versioned contract at build time and never committed.
sourceSets {
    main {
        proto {
            // The Identity contract is compiled only for the authorization client.
            setSrcDirs(
                listOf(
                    rootProject.file("contracts/protobuf/config"),
                    rootProject.file("contracts/protobuf/identity"),
                )
            )
        }
    }
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:${dependencyManagement.importedProperties["protobuf-java.version"]}"
    }
    plugins {
        create("grpc") {
            artifact = "io.grpc:protoc-gen-grpc-java:${dependencyManagement.importedProperties["grpc-java.version"]}"
        }
    }
    generateProtoTasks {
        all().configureEach {
            plugins {
                maybeCreate("grpc").apply {
                    option("@generated=omit")
                }
            }
        }
    }
}

spotless {
    java {
        target("src/**/*.java")
    }
}

tasks.named<Test>("test") {
    exclude("**/*IT.class")
}

val integrationTest = tasks.register<Test>("integrationTest") {
    description = "Runs Config PostgreSQL Testcontainers integration tests"
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    include("**/*IT.class")
    useJUnitPlatform()
    shouldRunAfter(tasks.test)
}

tasks.named("check") {
    dependsOn(integrationTest)
}
