# syntax=docker/dockerfile:1.7
# Database of the n8n host: the official image with current Alpine packages, and
# su-exec in place of the bundled gosu binary (old Go standard library findings).
ARG BASE_IMAGE=postgres:16-alpine@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d

FROM ${BASE_IMAGE}
RUN apk upgrade --no-cache && apk add --no-cache su-exec
# Separate layer: the removal must be recorded on its own, or scanners keep the
# findings of the replaced binary.
RUN rm /usr/local/bin/gosu
RUN ln -s /sbin/su-exec /usr/local/bin/gosu
# The data directory already belongs to postgres, so the entrypoint needs no root.
USER postgres
