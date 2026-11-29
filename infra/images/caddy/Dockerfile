# syntax=docker/dockerfile:1.7
# Public QA ingress proxy. The official binary carries a file capability that
# cannot be executed with all capabilities dropped; the proxy listens on 8443.
ARG CADDY_IMAGE=caddy:2.11.9-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0
ARG BUILDER_IMAGE=caddy:2.11.9-builder-alpine@sha256:86e132d1d6db8850352b2dbc15f82a4cb25363ac305ee41e11405873e5931f37

FROM ${BUILDER_IMAGE} AS build
# Rebuilt only to pick up the golang.org/x/net fix (CVE-2026-78661).
RUN CGO_ENABLED=0 XCADDY_SETCAP=0 xcaddy build v2.11.9 --replace golang.org/x/net=golang.org/x/net@v0.62.0

FROM ${CADDY_IMAGE}
RUN apk upgrade --no-cache
# Replacing the binary also drops its file capability, which cannot be executed
# with all capabilities dropped; the proxy listens on 8443.
COPY --from=build /usr/bin/caddy /usr/bin/caddy
USER 10001:10001
