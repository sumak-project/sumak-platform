plugins {
    id("sumak.java-conventions")
}

description = "Bounded S3 media validation adapter"

dependencies {
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testImplementation("org.assertj:assertj-core:3.27.3")
    testImplementation("org.mockito:mockito-core:5.15.2")
}
