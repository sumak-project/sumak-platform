plugins {
    id("sumak.java-conventions")
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.6"
    id("com.google.protobuf") version "0.10.1"
}

description = "Urna (ballot box) slice 1: InstallBallotSnapshot over internal gRPC, no OpenTelemetry (ADR-0008)"

// ADR-0008: the urna has no OpenTelemetry SDK, exporter, instrumentation or tracing bridge. The
// shared sumak-observability, sumak-service-support and sumak-messaging libraries pull
// OpenTelemetry in, so this module uses only sumak-logging and excludes every tracing artifact.
configurations.configureEach {
    exclude(group = "io.opentelemetry")
    exclude(group = "io.opentelemetry.instrumentation")
    exclude(group = "io.micrometer", module = "micrometer-tracing")
    exclude(group = "io.micrometer", module = "micrometer-tracing-bridge-otel")
    exclude(group = "io.micrometer", module = "micrometer-registry-otlp")
    exclude(group = "org.springframework.boot", module = "spring-boot-opentelemetry")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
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
    constraints {
        // Patched transitive gRPC Guava (CVE-2026-102554)
        implementation("com.google.guava:guava:33.7.2-jre")
    }
    implementation(project(":libs:sumak-logging"))

    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
    testImplementation("io.grpc:grpc-inprocess")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.assertj:assertj-core")
    testImplementation(testFixtures(project(":libs:sumak-logging")))

    // Integration gate: PostgreSQL Testcontainers + Flyway migration validation (requires Docker at runtime)
    testImplementation("org.testcontainers:testcontainers:1.21.4")
    testImplementation("org.testcontainers:junit-jupiter:1.21.4")
    testImplementation("org.testcontainers:postgresql:1.21.4")
}

// Stubs are generated from the versioned contract at build time and never committed.
sourceSets {
    main {
        proto {
            setSrcDirs(listOf(rootProject.file("contracts/protobuf/ballot")))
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
    description = "Runs ballot PostgreSQL Testcontainers integration tests"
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
