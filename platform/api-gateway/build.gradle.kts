plugins {
    id("sumak.java-conventions")
    id("org.springframework.boot") version "4.1.3"
    id("io.spring.dependency-management") version "1.1.6"
}

description = "Logical Spring API gateway for SUMAK client traffic"

extra["springCloudVersion"] = "2025.1.5"

dependencyManagement {
    imports {
        mavenBom("org.springframework.cloud:spring-cloud-dependencies:${property("springCloudVersion")}")
    }
}

dependencies {
    implementation(project(":libs:sumak-logging"))
    implementation(project(":libs:sumak-observability"))
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webflux")
    // Versions come from the Spring Boot dependency management.
    implementation("org.springframework.security:spring-security-oauth2-resource-server")
    implementation("org.springframework.security:spring-security-oauth2-jose")

    testImplementation(testFixtures(project(":libs:sumak-logging")))
    testImplementation(testFixtures(project(":libs:sumak-observability")))
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
