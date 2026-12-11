# SUMAK operator tools image (SCRUM-178, slice 1).
# Base images are pinned by tag AND digest; resolved with `docker pull`.
FROM amazon/aws-cli:2.42.7@sha256:ada60c30ec4b9883051944b5bdc75a4cf3f7efd848b5e106a70bb4bdef373aa0

# Terraform 1.17.2, copied from the official hashicorp image (pinned tag + digest).
COPY --from=hashicorp/terraform:1.17.2@sha256:6e9c1e647c31a960dc9b59e13272f9111d90010c10b717f77ffb324767660475 /bin/terraform /usr/local/bin/terraform

# SCRUM-287 (`sumak images`): docker CLI (talks to the host socket mounted only for that subcommand) and
# trivy (image scan), both pinned by tag AND digest.
COPY --from=docker:27.5.1-cli@sha256:851f91d241214e7c6db86513b270d58776379aacc5eb9c4a87e5b47115e3065c /usr/local/bin/docker /usr/local/bin/docker
COPY --from=docker:27.5.1-cli@sha256:851f91d241214e7c6db86513b270d58776379aacc5eb9c4a87e5b47115e3065c /usr/local/libexec/docker/cli-plugins/docker-buildx /usr/local/lib/docker/cli-plugins/docker-buildx
COPY --from=aquasec/trivy:0.70.0@sha256:be1190afcb28352bfddc4ddeb71470835d16462af68d310f9f4bca710961a41e /usr/local/bin/trivy /usr/local/bin/trivy

# Python 3 is provided by the base image; the CLI is stdlib-only.
# Non-root by default; ./sumak overrides this with the host uid.
USER 65532:65532
ENTRYPOINT ["python3"]
