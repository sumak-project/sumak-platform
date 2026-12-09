# syntax=docker/dockerfile:1.7
# Local Keycloak with the SUMAK providers (SCRUM-261: one admin-web session per administrator).
# Base image = the one the rest of the stack uses; the provider jar is built from this repository.
ARG BUILDER_IMAGE=eclipse-temurin:21-jdk-noble@sha256:dc333cdac241f073941f043792f2a2f9b790bfe7cd98ef2843c08880986708de
ARG KEYCLOAK_IMAGE=quay.io/keycloak/keycloak:26.8.2

FROM ${BUILDER_IMAGE} AS builder
WORKDIR /workspace
COPY gradlew build.gradle.kts settings.gradle.kts ./
COPY gradle ./gradle
COPY build-logic ./build-logic
COPY infra/keycloak/session-spi ./infra/keycloak/session-spi
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew :infra:keycloak-session-spi:jar --no-daemon \
    && cp infra/keycloak/session-spi/build/libs/*.jar /workspace/sumak-keycloak-session-spi.jar

FROM ${KEYCLOAK_IMAGE}
COPY --from=builder --chown=1000:0 /workspace/sumak-keycloak-session-spi.jar /opt/keycloak/providers/sumak-keycloak-session-spi.jar
USER 1000
