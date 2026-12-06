plugins {
    id("sumak.java-conventions")
    `java-library`
    `java-test-fixtures`
}

description = "Shared structured JSON logging standard (SCRUM-184)"

dependencies {
    api("org.slf4j:slf4j-api:2.0.17")
    api("ch.qos.logback:logback-classic:1.5.38")

    // Reusable ArchUnit rules published to services as test fixtures.
    testFixturesApi("com.tngtech.archunit:archunit:1.3.0")

    testImplementation(platform("org.junit:junit-bom:6.0.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

spotless {
    java {
        target("src/**/*.java")
    }
}
