# syntax=docker/dockerfile:1.7
# n8n of the n8n host: the official image without the parts the service does not
# run that carry HIGH findings, and with the patched libxml2 and OpenSSL.
ARG BASE_IMAGE=n8nio/n8n:2.49.9@sha256:ad0b4e4601b7bdc1bcf21aa19532001536e6db37410854a5bd8558351f08eeea
ARG TOOLS_IMAGE=alpine:3.24@sha256:f59abe656b692d901e184be3445e084786602108599d2a51d229c0f5a48c71bf

FROM ${TOOLS_IMAGE} AS tools
RUN apk add --no-cache apk-tools-static

FROM ${BASE_IMAGE}
USER root
# The hardened base ships without apk: run the static one from the tools stage.
RUN --mount=from=tools,source=/,target=/tools \
  /tools/sbin/apk.static --keys-dir /tools/etc/apk/keys --repositories-file /dev/null \
  --repository https://dl-cdn.alpinelinux.org/alpine/v3.24/main \
  --no-cache upgrade libxml2 libcrypto3 libssl3
# npm is only used to install community packages (disabled on this host).
# markdown-it 13 is a dependency of the editor's design system: the server never
# loads it. The prebuilt editor assets are not changed by this removal.
RUN rm -rf /usr/local/lib/node_modules/npm /usr/local/bin/npm /usr/local/bin/npx \
  /usr/local/lib/node_modules/n8n/node_modules/.pnpm/markdown-it@13.0.2
USER node
