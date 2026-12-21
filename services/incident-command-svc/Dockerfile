# syntax=docker/dockerfile:1.7

# glibc builder: the protoc gRPC plugin does not run on musl.
ARG BUILDER_IMAGE=eclipse-temurin:21-jdk-noble@sha256:dc333cdac241f073941f043792f2a2f9b790bfe7cd98ef2843c08880986708de
ARG RUNTIME_IMAGE=eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70

FROM ${BUILDER_IMAGE} AS builder
WORKDIR /workspace

COPY gradlew build.gradle.kts settings.gradle.kts ./
COPY gradle ./gradle
COPY build-logic ./build-logic
COPY libs ./libs
COPY services ./services
COPY platform ./platform
COPY contracts ./contracts

RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew :services:incident-command-svc:bootJar --no-daemon \
    && cp services/incident-command-svc/build/libs/incident-command-svc-*.jar /workspace/incident-command-svc.jar

FROM ${RUNTIME_IMAGE} AS runtime

# Apply every published Alpine fix on top of the digest-pinned base; the floors
# keep the earlier remediations explicit.
RUN apk upgrade --no-cache \
    && apk add --no-cache "zlib>=1.4-r0" "expat>=2.11.0-r0"

RUN addgroup -S -g 10001 sumak \
    && adduser -S -D -H -u 10001 -G sumak sumak

WORKDIR /app
COPY --from=builder --chown=10001:10001 /workspace/incident-command-svc.jar /app/incident-command-svc.jar

ENV JAVA_TOOL_OPTIONS="-XX:InitialRAMPercentage=25.0 -XX:MaxRAMPercentage=75.0 -Djava.io.tmpdir=/tmp"

USER 10001:10001
EXPOSE 8080 9090

HEALTHCHECK --interval=30s --timeout=3s --start-period=30s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/health/live \
    && wget -q -O /dev/null http://127.0.0.1:8080/health/ready \
    && wget -q -O /dev/null http://127.0.0.1:8080/health/startup

ENTRYPOINT ["java", "-jar", "/app/incident-command-svc.jar"]
