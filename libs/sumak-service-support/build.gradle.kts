plugins {
    id("sumak.java-conventions")
    `java-library`
}

description = "Shared technical server support: gRPC lifecycle, credential check, TLS pinning (SCRUM-321)"

dependencies {
    api(platform("org.springframework.boot:spring-boot-dependencies:4.2.0"))
    api("org.slf4j:slf4j-api")
    api("org.springframework:spring-context")
    api("io.grpc:grpc-api")
    api("io.grpc:grpc-services")
    api("io.projectreactor.netty:reactor-netty-http")
    implementation(project(":libs:sumak-logging"))
    constraints {
        // Patched transitive gRPC Guava (CVE-2026-102554)
        implementation("com.google.guava:guava:33.7.2-jre")
    }

    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core")
    testImplementation("io.grpc:grpc-inprocess")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("io.grpc:grpc-netty-shaded")
}

spotless {
    java {
        target("src/**/*.java")
    }
}
