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
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webflux")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
}
