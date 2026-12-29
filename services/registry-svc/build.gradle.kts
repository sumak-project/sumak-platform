plugins {
    id("sumak.java-conventions")
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.6"
}

description = "Registry write model: authorized voter-roll import batches and records (scaffold, no adapters yet)"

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
    implementation(project(":libs:sumak-logging"))
    implementation(project(":libs:sumak-service-support"))
    implementation(project(":libs:sumak-messaging"))
    implementation(project(":libs:sumak-observability"))
    implementation(project(":libs:sumak-resilience"))

    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.assertj:assertj-core")
    testImplementation(testFixtures(project(":libs:sumak-logging")))
    testImplementation(testFixtures(project(":libs:sumak-service-support")))
    testImplementation(testFixtures(project(":libs:sumak-observability")))

    // Integration gate: PostgreSQL Testcontainers + Flyway migration validation (requires Docker at runtime)
    testImplementation("org.testcontainers:testcontainers:1.21.4")
    testImplementation("org.testcontainers:junit-jupiter:1.21.4")
    testImplementation("org.testcontainers:postgresql:1.21.4")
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
    description = "Runs registry PostgreSQL Testcontainers integration tests"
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
