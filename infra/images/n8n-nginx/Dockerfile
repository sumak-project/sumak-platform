# syntax=docker/dockerfile:1.7
# TLS entry of the n8n host: the slim nginx image plus the official ACME module.
# The full image also carries modules this host does not use, with HIGH findings
# (libxml2); the slim one lacks the module, so copy it and its only extra library.
ARG MODULES_IMAGE=nginx:alpine@sha256:7fc0fb4af7bf006aeb31aea88069976060f8f0a0a86b667126742cc17f4e31ae
ARG RUNTIME_IMAGE=nginx:alpine-slim@sha256:c293b28729906d97fa5302fce3bd79bd27a3ea9a5d9604e21c6ff0ebf14549fc

FROM ${MODULES_IMAGE} AS modules

FROM ${RUNTIME_IMAGE}
COPY --from=modules /usr/lib/nginx/modules/ngx_http_acme_module.so /usr/lib/nginx/modules/
COPY --from=modules /usr/lib/libgcc_s.so.1 /usr/lib/
# Only the affected libraries: upgrading nginx itself would break the match with
# the copied ACME module.
RUN apk upgrade --no-cache busybox ssl_client libcrypto3 libssl3
# Non-root: the rendered site and the certificate state must be writable by nginx.
RUN mkdir -p /var/cache/nginx/acme && chown -R 101:101 /var/cache/nginx /etc/nginx/conf.d
USER 101:101
