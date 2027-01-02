plugins {
    id("sumak.java-conventions")
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.6"
    id("com.google.protobuf") version "0.10.1"
}

description = "Administration GraphQL backend for frontend"

// graphql-java 26.1 shades a Guava affected by CVE-2026-102554; 26.2 shades a patched one.
extra["graphql-java.version"] = "26.2"

dependencies {
    implementation(project(":libs:sumak-logging"))
    // OpenTelemetry standard, OTLP only (SCRUM-192, ADR-0008).
    implementation(project(":libs:sumak-observability"))
    implementation(project(":libs:sumak-resilience"))
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // Metrics: Micrometer exported over OTLP to the Collector only (ADR-0008); no Prometheus or vendor registry.
    runtimeOnly("io.micrometer:micrometer-registry-otlp")
    runtimeOnly("org.springframework.boot:spring-boot-opentelemetry")
    implementation("org.springframework.boot:spring-boot-starter-graphql")
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    // gRPC and Protobuf versions come from the Spring Boot dependency management.
    implementation("io.grpc:grpc-netty-shaded")
    implementation("io.grpc:grpc-protobuf")
    implementation("io.grpc:grpc-stub")
    implementation("com.google.protobuf:protobuf-java")
    // JWT access-token validation only; the Spring Security filter chain is not used.
    implementation("org.springframework.security:spring-security-oauth2-jose")
    constraints {
        // Patched transitive gRPC Guava (CVE-2026-102554)
        implementation("com.google.guava:guava:33.7.2-jre")
    }

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
    testImplementation(testFixtures(project(":libs:sumak-logging")))
    testImplementation(testFixtures(project(":libs:sumak-observability")))
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Stubs and the GraphQL schema come from the versioned contracts at build time; no copies exist.
sourceSets {
    main {
        proto {
            setSrcDirs(
                listOf(
                    rootProject.file("contracts/protobuf/identity"),
                    rootProject.file("contracts/protobuf/config"),
                    rootProject.file("contracts/protobuf/notification"),
                    rootProject.file("contracts/protobuf/incident"),
                    rootProject.file("contracts/protobuf/geo"),
                    rootProject.file("contracts/protobuf/budget"),
                    rootProject.file("contracts/protobuf/works"),
                    rootProject.file("contracts/protobuf/media"),
                    rootProject.file("contracts/protobuf/voteeligibility"),
                    rootProject.file("contracts/protobuf/engagement"),
                ),
            )
        }
    }
}

tasks.processResources {
    // Outside the default graphql/ location: ContractSchema merges the files at startup.
    listOf("identity", "citizen-registration", "config", "notification", "incident", "geo", "budget", "works", "media", "voting", "engagement").forEach { name ->
        from(rootProject.file("contracts/graphql/$name-v1.graphqls")) {
            into("contracts/graphql")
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
