# syntax=docker/dockerfile:1.7
# Native single-process Kafka with the Alpine security updates applied.
ARG KAFKA_IMAGE=apache/kafka-native@sha256:2885898ba17065023f1bd605f3a81efcfa986014f062b73b91ef5462485f9060

FROM ${KAFKA_IMAGE}
USER root
RUN apk upgrade --no-cache
USER appuser
