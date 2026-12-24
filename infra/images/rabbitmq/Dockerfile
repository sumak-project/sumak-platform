# syntax=docker/dockerfile:1.7
# RabbitMQ with the Alpine security updates applied (busybox CVE-2026-124747 is fixed in 1.38.0-r12 but the
# upstream tag still ships r9). Same pattern as infra/images/kafka. Runs as the upstream rabbitmq user.
ARG RABBITMQ_IMAGE=rabbitmq:4.4.2-alpine@sha256:7238c0fb55d0f18f338b675113e8d09222a2bf9749cd3bccc74e88a8fae99151

FROM ${RABBITMQ_IMAGE}
USER root
RUN apk upgrade --no-cache
USER rabbitmq
