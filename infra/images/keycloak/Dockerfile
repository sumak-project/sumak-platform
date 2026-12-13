# syntax=docker/dockerfile:1.7
# Keycloak distribution on the patched Alpine JRE used by the services. The
# official image fails the HIGH/CRITICAL scan (unfixed UBI packages, old Guava).
ARG KEYCLOAK_IMAGE=quay.io/keycloak/keycloak:26.8.2@sha256:7e66a96e4739239070aeaf72e4c5decf0f7f682cfc725b9f7ea2b336eaba38b3
ARG RUNTIME_IMAGE=eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70

FROM ${KEYCLOAK_IMAGE} AS dist

FROM ${RUNTIME_IMAGE}
RUN apk upgrade --no-cache && apk add --no-cache bash
COPY --from=dist --chown=10001:0 /opt/keycloak /opt/keycloak
# Same file name keeps the Quarkus classpath index valid; content is 33.7.2
# (CVE-2026-102554).
ADD --chown=10001:0 --chmod=0644 --checksum=sha256:b530942257fb935f8b2cfaa5f8eb5bd59c555fd8e8d01b8ce98912e077ea606c \
    https://repo.maven.apache.org/maven2/com/google/guava/guava/33.7.2-jre/guava-33.7.2-jre.jar \
    /opt/keycloak/lib/lib/main/com.google.guava.guava-33.6.0-jre.jar
USER 10001:0
ARG KC_DB=dev-file
RUN /opt/keycloak/bin/kc.sh build --db="${KC_DB}" --cache=local --health-enabled=true
EXPOSE 8080 9000
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
